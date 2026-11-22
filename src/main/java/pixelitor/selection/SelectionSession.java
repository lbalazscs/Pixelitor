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

package pixelitor.selection;

import pixelitor.Composition;
import pixelitor.history.DeselectEdit;
import pixelitor.history.History;
import pixelitor.history.NewSelectionEdit;
import pixelitor.history.PixelitorEdit;
import pixelitor.tools.util.Drag;
import pixelitor.tools.util.PMouseEvent;
import pixelitor.utils.Messages;
import pixelitor.utils.Shapes;

import java.awt.Shape;
import java.util.Locale;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * A short-lived, single-use helper for building one selection shape
 * interactively. It maintains a draft selection while the user is
 * interacting, then either combines the draft with the existing
 * selection (commit) or restores the previous state (cancel).
 * <p>
 * The selection construction session may span a single continuous drag
 * gesture (Marquee/Freehand), a single click operation (Magic Wand),
 * or a multi-gesture interaction spanning multiple clicks (Polygonal).
 */
public class SelectionSession {
    private final SelectionType selectionType;
    private final ShapeCombinator combinator;
    private final Composition comp;

    private boolean committed = false;

    // preserved state of the existing selection to restore if drafting is aborted
    private boolean wasHidden = false;
    private boolean wasFrozen = false;

    public SelectionSession(SelectionType selectionType, ShapeCombinator combinator, Composition comp) {
        this.combinator = combinator;
        this.selectionType = selectionType;
        this.comp = Objects.requireNonNull(comp);

        Selection origSelection = comp.getSelection();
        if (origSelection == null) {
            // nothing to hide or freeze if there's no existing selection to combine with
            return;
        }

        assert origSelection.isValid() : "disposed selection";

        // remember the original display state so it can be restored on cancellation
        wasHidden = origSelection.isHidden();
        wasFrozen = origSelection.isFrozen();

        if (combinator == ShapeCombinator.REPLACE) {
            // At this point the mouse was pressed, and it's clear that the
            // existing selection should go away, but we don't know yet whether the
            // mouse will be released at the same point (Deselect) or another
            // point (Replace Selection).
            // Therefore, we don't deselect yet (the selection information
            // will be needed when the mouse is released), only hide.
            origSelection.setHidden(true);
        } else {
            // for ADD, SUBTRACT, or INTERSECT, freeze the marching
            // ants animation to avoid distracting visual noise
            origSelection.setFrozen(true);
        }
    }

    /**
     * Updates the draft selection shape based on drag information.
     * Used by drag-based tools (marquee, freehand).
     */
    public void updateFromDrag(Drag drag) {
        updateDraft(currentShape -> selectionType.createShapeFromDrag(drag, currentShape));
    }

    /**
     * Updates the draft selection shape based on a mouse event.
     * Used by event-based tools (polygonal, magic wand).
     */
    public void updateFromEvent(PMouseEvent e) {
        updateDraft(currentShape -> selectionType.createShapeFromEvent(e, currentShape));
    }

    private void updateDraft(UnaryOperator<Shape> shapeFactory) {
        SelectionState selectionState = comp.getSelectionState();
        Selection draft = selectionState.getDraftSelection();
        Shape newShape = shapeFactory.apply(draft != null ? draft.getShape() : null);

        if (draft == null) {
            selectionState.setDraftSelection(new Selection(newShape, comp.getView()));
        } else {
            assert draft.isValid() : "disposed draft selection";
            draft.setShape(newShape);
        }
    }

    /**
     * Finalizes the selection by combining the draft shape with
     * any existing selection according to the combination mode.
     */
    public void commit() {
        assert !committed;
        SelectionState selectionState = comp.getSelectionState();
        Selection draftSelection = selectionState.getDraftSelection();
        assert draftSelection != null;

        Shape draftShape = draftSelection.getShape();
        selectionType.finalizeShape(draftShape);

        Shape newShape = comp.clipToCanvasBounds(draftShape);
        if (Shapes.isEmptyShape(newShape)) {
            // leave committed false so cancelIfNotCommitted()
            // cleans up and restores the prior selection state
            return;
        }

        if (selectionState.hasSelection()) {
            commitWithExistingSelection(selectionState, newShape);
        } else {
            commitAsFirstSelection(selectionState, draftSelection, newShape);
        }

        committed = true;
    }

    private void commitWithExistingSelection(SelectionState selectionState,
                                             Shape newShape) {
        Selection origSelection = selectionState.getSelection();
        Shape origShape = origSelection.getShape();
        Shape combinedShape = combinator.combine(origShape, newShape);

        selectionState.disposeDraft();
        PixelitorEdit edit = selectionState.changeShape(
            combinedShape, origShape, combinator.getEditName(), true);

        if (edit instanceof DeselectEdit) {
            Messages.showInfo("Nothing Selected",
                "As a result of the "
                    + combinator.toString().toLowerCase(Locale.ENGLISH)
                    + " operation, nothing is selected now.",
                comp.getDialogParent());
        } else {
            origSelection.setFrozen(wasFrozen);
            origSelection.setHidden(false);
            if (comp.isActive()) {
                SelectionActions.getShowHide().updateTextFrom(origSelection);
            }
        }
    }

    private void commitAsFirstSelection(SelectionState selectionState,
                                        Selection draftSelection,
                                        Shape newShape) {
        draftSelection.setShape(newShape);
        selectionState.promoteDraft();

        History.add(new NewSelectionEdit(comp, newShape));
    }

    /**
     * The rollback step; safe to call unconditionally as cleanup.
     */
    public void cancelIfNotCommitted() {
        if (committed) {
            // after a commit the draft has become the real selection,
            // so there is nothing to discard or restore
            return;
        }

        // clean up the temporary draft selection
        comp.getSelectionState().disposeDraft();

        // restore original selection display state
        var selection = comp.getSelection();
        if (selection != null) {
            selection.setFrozen(wasFrozen);
            selection.setHidden(wasHidden);
        }
    }

    public Composition getComp() {
        return comp;
    }
}
