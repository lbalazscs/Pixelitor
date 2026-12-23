/*
 * Copyright 2026 Laszlo Balazs-Csiki and Contributors
 *
 * This file is part of Pixelitor. Pixelitor is free software: you
 * can redistribute it and/or modify it under the terms of the GNU
 * General Public License, version 3 as published by the Free
 * Software Foundation.
 *
 * Pixelitor is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Pixelitor. If not, see <http://www.gnu.org/licenses/>.
 */

package pixelitor.filters.util;

import pixelitor.Views;
import pixelitor.filters.Filter;
import pixelitor.gui.GlobalEvents;
import pixelitor.utils.Threads;

import javax.swing.*;
import java.awt.*;
import java.awt.event.AWTEventListener;
import java.awt.event.ComponentEvent;
import java.awt.event.WindowEvent;

/**
 * Debug utility that runs all registered filters sequentially on the EDT,
 * automatically accepting each filter dialog after its initial preview.
 */
public final class AllFiltersRunner {
    private static final String FILTER_DIALOG_NAME = "filterDialog";
    private static final String OK_BUTTON_NAME = "ok";

    private static final int DEFAULT_PREVIEW_TIMEOUT_MS = 2000;
    private static final int PREVIEW_POLL_INTERVAL_MS = 50;

    private static AllFiltersRunner activeRunner;

    private final FilterAction[] actions;
    private final int previewTimeoutMs;
    private final Thread edt;
    private final Thread.UncaughtExceptionHandler previousExceptionHandler;
    private final AWTEventListener awtEventListener;
    private final long totalStartTimeNanos;

    private Timer previewPollTimer;

    private int currentIndex;
    private long currentStartTimeNanos;
    private long execCountBeforeFilter;

    private JDialog currentDialog;
    private long dialogShownTimeNanos;
    private boolean waitingForDialogClose;
    private boolean acceptingDialog;
    private boolean currentFilterFinished;
    private boolean stopped;

    private AllFiltersRunner(FilterAction[] actions, int previewTimeoutMs) {
        this.actions = actions;
        this.previewTimeoutMs = previewTimeoutMs;
        this.edt = Thread.currentThread();
        this.previousExceptionHandler = edt.getUncaughtExceptionHandler();
        this.awtEventListener = this::handleAWTEvent;
        this.totalStartTimeNanos = System.nanoTime();
    }

    /**
     * Runs all registered filters using the default preview timeout.
     */
    public static void runAll() {
        runAll(DEFAULT_PREVIEW_TIMEOUT_MS);
    }

    /**
     * Runs all registered filters on the EDT, one after another.
     * For filters with a dialog, waits until the initial preview runs
     * (detected via {@link Filter#executionCount}) or until
     * {@code previewTimeoutMs} elapses, then accepts the dialog.
     *
     * @param previewTimeoutMs maximum time in milliseconds to wait for a
     *                         filter dialog's initial preview before accepting
     */
    public static void runAll(int previewTimeoutMs) {
        assert Threads.calledOnEDT();
        if (previewTimeoutMs < 0) {
            throw new IllegalArgumentException("previewTimeoutMs must be >= 0: " + previewTimeoutMs);
        }
        if (activeRunner != null) {
            System.out.println("AllFiltersRunner: already running");
            return;
        }
        if (Views.getActiveComp() == null) {
            System.out.println("AllFiltersRunner: no active composition");
            return;
        }

        FilterAction[] actions = Filters.getAllFilters();
        if (actions.length == 0) {
            System.out.println("AllFiltersRunner: no filters registered");
            return;
        }

        activeRunner = new AllFiltersRunner(actions, previewTimeoutMs);
        activeRunner.start();
    }

    private void start() {
        System.out.printf("AllFiltersRunner: starting %d filters (preview timeout = %d ms)%n",
            actions.length, previewTimeoutMs);

        Toolkit.getDefaultToolkit().addAWTEventListener(
            awtEventListener,
            AWTEvent.WINDOW_EVENT_MASK | AWTEvent.COMPONENT_EVENT_MASK
        );

        edt.setUncaughtExceptionHandler((thread, throwable) -> {
            stop("Uncaught exception during filter '" + currentFilterName() + "': " + throwable);
            if (previousExceptionHandler != null) {
                previousExceptionHandler.uncaughtException(thread, throwable);
            } else {
                throwable.printStackTrace();
            }
        });

        runNextFilter();
    }

    private void runNextFilter() {
        if (stopped) {
            return;
        }
        if (currentIndex >= actions.length) {
            long totalMs = (System.nanoTime() - totalStartTimeNanos) / 1_000_000;
            System.out.printf("AllFiltersRunner: finished all %d filters in %d ms%n",
                actions.length, totalMs);
            cleanup();
            return;
        }

        FilterAction action = actions[currentIndex];
        currentStartTimeNanos = System.nanoTime();
        execCountBeforeFilter = Filter.executionCount;

        currentDialog = null;
        dialogShownTimeNanos = 0;
        waitingForDialogClose = false;
        acceptingDialog = false;
        currentFilterFinished = false;

        try {
            action.actionPerformed(null);
        } catch (Throwable t) {
            stop("Exception starting filter '" + action.getName() + "': " + t);
            throw t;
        }

        EventQueue.invokeLater(this::afterNonDialogFilter);
    }

    private void afterNonDialogFilter() {
        if (stopped || currentFilterFinished) {
            return;
        }
        // If a modal filter dialog is open, this runnable was pumped by the
        // dialog's secondary event loop; wait for WINDOW_CLOSED instead.
        if (waitingForDialogClose || GlobalEvents.getModalDialogNesting() > 0) {
            return;
        }
        finishCurrentFilter("no dialog");
    }

    private void finishCurrentFilter(String note) {
        if (stopped || currentFilterFinished) {
            return;
        }
        currentFilterFinished = true;
        stopPreviewPollTimer();

        long elapsedMs = (System.nanoTime() - currentStartTimeNanos) / 1_000_000;
        String suffix = (note == null || note.isEmpty()) ? "" : " [" + note + "]";
        System.out.printf("[%d/%d] %s: %d ms%s%n",
            currentIndex + 1, actions.length, currentFilterName(), elapsedMs, suffix);

        currentDialog = null;
        waitingForDialogClose = false;
        acceptingDialog = false;
        currentIndex++;

        EventQueue.invokeLater(this::runNextFilter);
    }

    private void handleAWTEvent(AWTEvent event) {
        if (stopped) {
            return;
        }

        int id = event.getID();
        if (event instanceof WindowEvent we) {
            Window window = we.getWindow();
            if (!(window instanceof JDialog dialog)) {
                return;
            }
            if (id == WindowEvent.WINDOW_OPENED) {
                onDialogOpened(dialog);
            } else if (id == WindowEvent.WINDOW_CLOSED) {
                onDialogClosed(dialog);
            }
        } else if (id == ComponentEvent.COMPONENT_SHOWN) {
            if (currentDialog != null && event.getSource() == currentDialog) {
                JDialog dialog = currentDialog;
                EventQueue.invokeLater(() -> tryAcceptDialog(dialog));
            }
        }
    }

    private void onDialogOpened(JDialog dialog) {
        String name = dialog.getName();
        if (!FILTER_DIALOG_NAME.equals(name)) {
            stop("Unexpected dialog opened during filter '" + currentFilterName()
                + "' (name='" + name + "', title='" + dialog.getTitle() + "')");
            return;
        }

        if (currentDialog != null && currentDialog != dialog) {
            stop("Second filter dialog opened unexpectedly during filter '"
                + currentFilterName() + "' (title='" + dialog.getTitle() + "')");
            return;
        }

        currentDialog = dialog;
        waitingForDialogClose = true;
        dialogShownTimeNanos = System.nanoTime();

        // Check on the next EDT turn (after componentShown / initial preview),
        // and start a fallback poll timer if the preview hasn't finished yet.
        EventQueue.invokeLater(() -> tryAcceptDialog(dialog));
    }

    private void onDialogClosed(JDialog dialog) {
        if (dialog == currentDialog && waitingForDialogClose) {
            stopPreviewPollTimer();
            EventQueue.invokeLater(() -> finishCurrentFilter("dialog"));
        }
    }

    private void tryAcceptDialog(JDialog dialog) {
        if (stopped || dialog != currentDialog || acceptingDialog
            || !dialog.isDisplayable() || !dialog.isVisible()) {
            return;
        }

        if (Filter.executionCount > execCountBeforeFilter) {
            acceptDialog(dialog, null);
            return;
        }

        long waitedMs = (System.nanoTime() - dialogShownTimeNanos) / 1_000_000;
        if (waitedMs >= previewTimeoutMs) {
            acceptDialog(dialog, "preview timeout");
            return;
        }

        startPreviewPollTimer(dialog);
    }

    private void startPreviewPollTimer(JDialog dialog) {
        if (previewPollTimer != null) {
            return;
        }
        previewPollTimer = new Timer(PREVIEW_POLL_INTERVAL_MS, _ -> tryAcceptDialog(dialog));
        previewPollTimer.setRepeats(true);
        previewPollTimer.start();
    }

    private void stopPreviewPollTimer() {
        if (previewPollTimer != null) {
            previewPollTimer.stop();
            previewPollTimer = null;
        }
    }

    private void acceptDialog(JDialog dialog, String reasonNote) {
        if (stopped || acceptingDialog || dialog != currentDialog) {
            return;
        }
        stopPreviewPollTimer();

        JButton okButton = findOkButton(dialog);
        if (okButton == null) {
            stop("Could not find OK button in filter dialog for '" + currentFilterName() + "'");
            return;
        }
        if (!okButton.isEnabled()) {
            stop("OK button is disabled in filter dialog for '" + currentFilterName() + "'");
            return;
        }

        if (reasonNote != null) {
            System.out.printf("  (%s: %s after %d ms, accepting)%n",
                currentFilterName(), reasonNote, previewTimeoutMs);
        }

        acceptingDialog = true;
        okButton.doClick();
    }

    private static JButton findOkButton(JDialog dialog) {
        JButton defaultButton = dialog.getRootPane().getDefaultButton();
        if (defaultButton != null && OK_BUTTON_NAME.equals(defaultButton.getName())) {
            return defaultButton;
        }
        return findButtonByName(dialog.getContentPane(), OK_BUTTON_NAME);
    }

    private static JButton findButtonByName(Container container, String name) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton button && name.equals(button.getName())) {
                return button;
            }
            if (component instanceof Container child) {
                JButton found = findButtonByName(child, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private String currentFilterName() {
        return (currentIndex >= 0 && currentIndex < actions.length)
            ? actions[currentIndex].getName()
            : "<none>";
    }

    private void stop(String reason) {
        if (stopped) {
            return;
        }
        stopped = true;
        System.out.println("AllFiltersRunner STOPPED: " + reason);
        cleanup();
    }

    private void cleanup() {
        stopPreviewPollTimer();
        Toolkit.getDefaultToolkit().removeAWTEventListener(awtEventListener);
        edt.setUncaughtExceptionHandler(previousExceptionHandler);
        if (activeRunner == this) {
            activeRunner = null;
        }
    }
}
