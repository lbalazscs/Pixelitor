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

package pixelitor.gui.utils;

import org.jdesktop.swingx.JXErrorPane;
import org.jdesktop.swingx.error.ErrorInfo;
import pixelitor.AppMode;
import pixelitor.Composition;
import pixelitor.gui.GUIText;
import pixelitor.gui.GlobalEvents;
import pixelitor.gui.PixelitorWindow;
import pixelitor.gui.View;
import pixelitor.layers.Layer;
import pixelitor.selection.ShapeCombinator;
import pixelitor.utils.Messages;
import pixelitor.utils.test.RandomGuiTest;

import javax.sound.midi.MidiChannel;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.MidiUnavailableException;
import javax.sound.midi.Synthesizer;
import javax.swing.*;
import java.awt.Component;
import java.awt.EventQueue;
import java.awt.Frame;
import java.awt.Window;
import java.io.File;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;
import java.util.logging.Level;

import static java.lang.String.format;
import static javax.swing.JOptionPane.*;
import static pixelitor.utils.Threads.calledOutsideEDT;
import static pixelitor.utils.Threads.threadName;

/**
 * Static utility methods related to dialogs.
 */
public class Dialogs {
    private static boolean mainWindowInitialized = false;

    private Dialogs() { // should not be instantiated
    }

    public static void setMainWindowInitialized(boolean mainWindowInitialized) {
        Dialogs.mainWindowInitialized = mainWindowInitialized;
    }

    private static Frame getMainWindow() {
        if (mainWindowInitialized) {
            return PixelitorWindow.get();
        }
        return null;
    }

    private static <T> T showModal(Supplier<T> dialogAction) {
        GlobalEvents.modalDialogOpened();
        try {
            return dialogAction.get();
        } finally {
            GlobalEvents.modalDialogClosed();
        }
    }

    private static void showModal(Runnable dialogAction) {
        showModal(() -> {
            dialogAction.run();
            return null;
        });
    }

    public static void showInfo(String title, String msg) {
        showInfo(getMainWindow(), title, msg);
    }

    public static void showInfo(Component parent, String title, String msg) {
        assert !(parent instanceof View);
        if (RandomGuiTest.isRunning()) { // avoid dialogs
            return;
        }

        Component dialogParent = parent != null ? parent : getMainWindow();
        showModal(() -> JOptionPane.showMessageDialog(dialogParent, msg, title, INFORMATION_MESSAGE));
    }

    public static boolean showYesNoQuestion(String title, String msg) {
        return showYesNoQuestion(getMainWindow(), title, msg);
    }

    public static boolean showYesNoQuestion(Component parent, String title,
                                            String msg) {
        return showYesNoQuestion(parent, title, msg, QUESTION_MESSAGE);
    }

    public static int showCustomOptions(String title, String question,
                                        Object[] options, int messageType) {
        return showCustomOptions(getMainWindow(), title, question, options, messageType);
    }

    public static int showCustomOptions(Component parent, String title,
                                        String question, Object[] options,
                                        int messageType) {
        assert !(parent instanceof View);
        return showModal(() -> JOptionPane.showOptionDialog(parent, new JLabel(question),
            title, YES_NO_CANCEL_OPTION,
            messageType, null, options, options[0]));
    }

    public static boolean showYesNoWarning(String title, String msg) {
        return showYesNoWarning(getMainWindow(), title, msg);
    }

    public static boolean showYesNoWarning(Component parent, String title,
                                           String msg) {
        return showYesNoQuestion(parent, title, msg, WARNING_MESSAGE);
    }

    public static boolean showYesNoQuestion(Component parent, String title,
                                            String msg, int messageType) {
        assert !(parent instanceof View);

        int choice = showModal(() ->
            JOptionPane.showConfirmDialog(parent, msg, title, YES_NO_OPTION, messageType));

        return choice == YES_OPTION;
    }

    public static boolean showOKCancelWarning(String msg, String title,
                                              Object[] options,
                                              int initialOptionIndex) {
        return showOKCancelQuestion(msg, title, options, initialOptionIndex, WARNING_MESSAGE);
    }

    public static boolean showOKCancelQuestion(Object msg, String title,
                                               Object[] options,
                                               int initialOptionIndex,
                                               int messageType) {
        return showOKCancelQuestion(getMainWindow(), msg, title, options,
            initialOptionIndex, messageType);
    }

    public static boolean showOKCancelQuestion(Component parent,
                                               Object msg, String title,
                                               Object[] options,
                                               int initialOptionIndex,
                                               int messageType) {
        assert !(parent instanceof View);

        int choice = showModal(() -> JOptionPane.showOptionDialog(parent, msg, title,
            OK_CANCEL_OPTION, messageType, null,
            options, options[initialOptionIndex]));

        return choice == OK_OPTION;
    }

    public static void showError(String title, String msg) {
        showError(getMainWindow(), title, msg);
    }

    public static void showError(Component parent, String title, String msg) {
        assert !(parent instanceof View);

        if (RandomGuiTest.isRunning()) { // avoid dialogs
            System.err.println("\nError: " + msg);
            Thread.dumpStack();
            return;
        }

        Component dialogParent = parent != null ? parent : getMainWindow();
        showModal(() -> JOptionPane.showMessageDialog(dialogParent, msg, title, ERROR_MESSAGE));
    }

    public static String showInputQuestion(Component parent, String title, String msg) {
        assert !(parent instanceof View);

        return showModal(() ->
            JOptionPane.showInputDialog(parent, msg, title, QUESTION_MESSAGE));
    }

    public static void showFileNotWritableError(File file) {
        showFileNotWritableError(getMainWindow(), file);
    }

    public static void showFileNotWritableError(Component parent, File file) {
        String msg = format("<html>The file <b>%s</b> is not writable." +
            "<br>To keep your changes, save the image " +
            "with a new name or in another folder.", file.getAbsolutePath());
        showError(parent, "File Not Writable", msg);
    }

    public static void showDirectoryNotFoundError(Component parent, File dir) {
        String msg = format("<html>The folder <b>%s</b> was not found.", dir.getAbsolutePath());
        showError(parent, "Folder Not Found", msg);
    }

    public static void showWarning(String title, String msg) {
        showWarning(getMainWindow(), title, msg);
    }

    public static void showClipboardNotColorWarning(Window owner) {
        showWarning(owner, "Not a Color",
            "The clipboard contents could not be interpreted as a color");
    }

    public static void showWarning(Component parent, String title, String msg) {
        assert !(parent instanceof View);

        showModal(() -> JOptionPane.showMessageDialog(parent, msg, title, WARNING_MESSAGE));
    }

    public static void showException(Throwable e) {
        showException(e, Thread.currentThread());
    }

    public static void showException(Throwable e, Thread srcThread) {
        if (calledOutsideEDT()) {
            System.err.printf("ERROR: Dialogs.showException called on %s%n", threadName());

            // call this method on the EDT
            EventQueue.invokeLater(() -> showException(e, srcThread));
            return;
        }

        System.err.printf("%nDialogs.showException: Exception in the thread '%s'%n",
            srcThread.getName());
        //noinspection CallToPrintStackTrace
        e.printStackTrace();

        RandomGuiTest.stop();

        Throwable cause = unwrap(e);
        if (cause instanceof OutOfMemoryError oom) {
            showOutOfMemoryError(oom);
            return;
        }

        notifyIfGuiTest(e);

        Frame parent = getMainWindow();
        String errorReportMessage = """
            A program error occurred.
            
            Please consider reporting this error to the developers by creating a new issue on github.com (see "Help/Report an Issue..." in the menus).
            If you do, then open "Details", click "Copy to Clipboard", and paste the details into the issue.""";
        var errorInfo = new ErrorInfo("Program Error",
            errorReportMessage, null, null, cause,
            Level.SEVERE, null);
        JXErrorPane.showDialog(parent, errorInfo);
    }

    private static Throwable unwrap(Throwable e) {
        Throwable t = e;
        while ((t instanceof CompletionException
            || t instanceof UncheckedIOException
            || t instanceof InvocationTargetException) && t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    private static void notifyIfGuiTest(Throwable e) {
        if (!AppMode.isDevelopment()) {
            return;
        }

        boolean guiTest = false;
        StackTraceElement[] stackTraceElements = e.getStackTrace();
        for (StackTraceElement ste : stackTraceElements) {
            String className = ste.getClassName();
            if (className.contains("RandomGuiTest")) {
                guiTest = true;
                break;
            } else if (className.contains("MainGuiTest")) {
                guiTest = true;
                break;
            } else if (className.contains("WorkflowTest")) {
                guiTest = true;
                break;
            }
        }

        // the sound notification should happen only for
        // the GUI tests, which take a long time to run
        if (!guiTest) {
            return;
        }

//        Toolkit.getDefaultToolkit().beep();
//        playWarningSound();
    }

    private static void playWarningSound() {
        int maxVolume = 90;
        int midiNote = 65;

        try (Synthesizer synthesizer = MidiSystem.getSynthesizer()) {
            synthesizer.open();
            MidiChannel channel = synthesizer.getChannels()[9]; // drums channel

            for (int i = 0; i < 10; i++) {
                Thread.sleep(100);
                channel.noteOn(midiNote + i, maxVolume);
                Thread.sleep(100);
                channel.noteOff(midiNote + i);
            }
        } catch (MidiUnavailableException e) {
            Messages.showException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            Messages.showException(e);
        }
    }

    public static void showOutOfMemoryError(OutOfMemoryError e) {
        if (AppMode.isDevelopment()) {
            //noinspection CallToPrintStackTrace
            e.printStackTrace();
        }
        String msg = "<html><b>Out of memory error.</b> You can try <ul>" +
            "<li>decreasing the undo levels" +
            "<li>decreasing the number of layers" +
            "<li>working with smaller images" +
            "<li>putting more RAM into your computer";
        String title = "Out of Memory Error";
        showError(title, msg);
    }

    public static int showUnsavedChangesWarning(String compName) {
        Object[] options = {"Save", "Don't Save", GUIText.CANCEL};
        String question = format(
            "<html><b>Do you want to save the changes made to %s?</b>" +
                "<br>Your changes will be lost if you don't save them.</html>",
            compName);

        return showCustomOptions("Unsaved Changes",
            question, options, WARNING_MESSAGE);
    }

    public static void showFileNotReadableError(Component parent, File f) {
        showError(parent, "File Not Readable",
            "<html>The file <b>" + f.getAbsolutePath()
                + "</b> isn't readable. " +
                "<br>Change the file's permissions and try again."
        );
    }

    public static void showNoExtensionError(Component parent) {
        showError(parent, "No File Extension", """
            The file name has no extension.
            An extension (such as ".png") must be added at the end,
            because the file format depends on it.""");
    }

    public static boolean showRasterizeQuestion(Layer layer, String actionName) {
        if (RandomGuiTest.isRunning()) {
            return true;
        }

        boolean isNoun = actionName.contains("Tool");
        String capitalizedAction = isNoun ? "The " + actionName : actionName;
        String lowercaseAction = isNoun ? "the " + actionName : actionName;

        String typeStringLC = layer.getTypeStringLC();
        String msg = format("<html>The active layer <i>\"%s\"</i> is a %s.<br><br>" +
                "%s cannot be used on %ss.<br>" +
                "If you rasterize this %s, you can use %s,<br>" +
                "but the layer will become a regular image layer.",
            layer.getName(), typeStringLC, capitalizedAction,
            typeStringLC, typeStringLC, lowercaseAction);

        String[] options = {"Rasterize", GUIText.CANCEL};

        return showOKCancelWarning(msg,
            layer.getTypeString(), options, 1);
    }

    public static ShapeCombinator selectShapeCombinator(Composition comp) {
        String[] options = {"Replace", "Add", "Subtract", "Intersect", GUIText.CANCEL};
        String msg = "<html>There is already a selection on " + comp.getName() +
            ".<br>How do you want to combine the new selection with the existing one?";

        int choice = showCustomOptions(
            comp.getDialogParent(),
            "Existing Selection",
            msg,
            options,
            QUESTION_MESSAGE);

        return switch (choice) {
            case 0 -> ShapeCombinator.REPLACE;
            case 1 -> ShapeCombinator.ADD;
            case 2 -> ShapeCombinator.SUBTRACT;
            case 3 -> ShapeCombinator.INTERSECT;
            case JOptionPane.CLOSED_OPTION, 4 -> null; // canceled
            default -> throw new IllegalStateException("choice = " + choice);
        };
    }
}
