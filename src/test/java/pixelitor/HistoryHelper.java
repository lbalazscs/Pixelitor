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

package pixelitor;

import pixelitor.history.History;
import pixelitor.history.HistoryChecker;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Static utility methods related to history checking in unit tests.
 */
public class HistoryHelper {
    static HistoryChecker historyChecker;

    public static void initHistoryChecker(boolean checkHistory) {
        if (checkHistory) {
            historyChecker = new HistoryChecker();
        } else {
            historyChecker = null; // clear previous checker
        }
        History.setChecker(historyChecker);
    }

    public static void verifyAndClearHistory() {
        historyChecker.verifyAndClear();
        History.clear();
    }

    public static void setMaxUntestedEdits(int max) {
        historyChecker.setMaxUntestedEdits(max);
    }

    /**
     * Asserts that the history contains exactly the given edit names.
     */
    public static void assertHistoryEditsAre(String... values) {
        List<String> edits = History.getEditNames();
        assertThat(edits).containsExactly(values);
    }

    public static void assertNoEditWasAdded() {
        assertThat(History.getEditNames()).isEmpty();
    }

    /**
     * Undoes the edits with the given names, in the given order
     * (so the first name must be the most recent edit).
     */
    public static void undoAll(String... editNames) {
        for (String editName : editNames) {
            History.undo(editName);
        }
    }

    /**
     * Redoes the edits with the given names, in the given order
     * (so the first name must be the oldest undone edit).
     */
    public static void redoAll(String... editNames) {
        for (String editName : editNames) {
            History.redo(editName);
        }
    }

    /**
     * Verifies the state and history after an undoable operation, and then
     * that undo and redo restore the "before" and "after" states.
     * Must be called right after the operation.
     */
    public static void verifyUndoRedo(String editName,
                                      Runnable assertBefore,
                                      Runnable assertAfter) {
        verifyUndoRedo(new String[]{editName}, assertBefore, assertAfter);
    }

    /**
     * Overload for operations where previous edits already exist in history;
     * the last entry in {@code expectedHistory} is the edit to undo and redo.
     */
    public static void verifyUndoRedo(String[] expectedHistory,
                                      Runnable assertBefore,
                                      Runnable assertAfter) {
        String editName = expectedHistory[expectedHistory.length - 1];

        assertAfter.run();
        assertHistoryEditsAre(expectedHistory);

        History.undo(editName);
        assertBefore.run();

        History.redo(editName);
        assertAfter.run();
    }
}
