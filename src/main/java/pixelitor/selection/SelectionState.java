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
import pixelitor.gui.View;
import pixelitor.gui.utils.Dialogs;
import pixelitor.history.*;
import pixelitor.tools.Tools;
import pixelitor.tools.selection.SelectionChangeListener;
import pixelitor.utils.Shapes;
import pixelitor.utils.debug.DebugNode;
import pixelitor.utils.debug.Debuggable;

import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.util.Objects;

/**
 * Manages the active and draft {@link Selection} state of a {@link Composition}.
 */
public class SelectionState implements Debuggable {
    private final Composition comp;

    // the current, finalized selection
    private Selection selection;

    // a temporary selection that is currently being created
    // by dragging or clicking, but is not finalized yet
    private Selection draftSelection;

    public SelectionState(Composition comp) {
        this.comp = Objects.requireNonNull(comp);
    }

    public Selection getSelection() {
        return selection;
    }

    public boolean hasSelection() {
        return selection != null;
    }

    public Shape getSelectionShape() {
        return (selection != null) ? selection.getShape() : null;
    }

    public Selection getDraftSelection() {
        return draftSelection;
    }

    public boolean hasDraftSelection() {
        return draftSelection != null;
    }

    public void setDraftSelection(Selection draftSelection) {
        this.draftSelection = draftSelection;
    }

    /**
     * Changing the selection reference should be done only by using
     * this method (in order to make debugging easier).
     */
    public void setSelection(Selection selection) {
        this.selection = selection;
        if (comp.isActive()) {
            SelectionActions.update(comp);
        }
    }

    /**
     * A shortcut for creating a selection without history.
     * It assumes that there is no existing selection.
     */
    public void createFrom(Shape shape) {
        if (selection != null) {
            throw new IllegalStateException("There is already a selection: " + selection);
        }
        setSelection(new Selection(shape, comp.getView()));
    }

    /**
     * Promotes the draft selection into the active selection.
     */
    public void promoteDraft() {
        assert draftSelection != null;
        assert draftSelection.isValid();

        if (selection != null) {
            selection.dispose();
        }

        setSelection(draftSelection);
        setDraftSelection(null);
    }

    /**
     * Removes the current selection and cancels any draft selection,
     * optionally adding an undo/redo edit to the history.
     * The edit is returned, allowing callers to embed it into a
     * composite edit. If there was no selection, then null is returned.
     */
    public DeselectEdit deselect(boolean addToHistory) {
        return deselect(getSelectionShape(), addToHistory);
    }

    public DeselectEdit deselect(Shape undoShape, boolean addToHistory) {
        disposeDraft();

        if (selection == null) {
            return null;
        }

        disposeSelection();

        DeselectEdit edit = new DeselectEdit(comp, undoShape);
        if (addToHistory) {
            History.add(edit);
        }

        if (comp.isActive() && Tools.getActive() instanceof SelectionChangeListener listener) {
            listener.selectionDeleted();
        }
        return edit;
    }

    private void disposeSelection() {
        selection.dispose();
        setSelection(null);
    }

    public void disposeDraft() {
        if (draftSelection != null) {
            draftSelection.dispose();
            draftSelection = null;
        }
    }

    /**
     * Changes the selection based on a new shape, potentially combining
     * with the existing selection via user interaction (dialog).
     */
    public SelectionChangeResult updateInteractively(Shape newShape) {
        assert newShape != null;
        newShape = comp.clipToCanvasBounds(newShape);
        if (Shapes.isEmptyShape(newShape)) {
            // the new shape is entirely outside the canvas or has zero area
            return SelectionChangeResult.outOfBounds();
        }

        if (selection == null) { // no existing selection
            // a new selection is created successfully
            setSelection(new Selection(newShape, comp.getView()));
            return SelectionChangeResult.success(
                new NewSelectionEdit(comp, selection.getShape()));
        }

        // modify existing selection
        ShapeCombinator combinator = Dialogs.selectShapeCombinator(comp);
        if (combinator == null) {
            // the user canceled the dialog
            return SelectionChangeResult.cancelled();
        }

        Shape origShape = selection.getShape();
        Shape combinedShape = combinator.combine(origShape, newShape);

        PixelitorEdit edit = changeShape(combinedShape, origShape,
            combinator.getEditName(), false);
        if (selection != null) {
            selection.setHidden(false);
            if (comp.isActive()) {
                SelectionActions.getShowHide().updateTextFrom(selection);
            }
        }
        return SelectionChangeResult.success(edit);
    }

    /**
     * Inverts the current selection relative to the canvas bounds.
     */
    public void invert() {
        if (selection == null) {
            // alternatively we could select the whole canvas
            throw new IllegalStateException("no selection in " + comp.getName());
        }

        Shape invertedShape = comp.getCanvas().invertShape(selection.getShape());
        changeShape(invertedShape, "Invert Selection", true);
        if (selection != null) {
            Tools.notifySelectionChanged();
        }
    }

    public void paint(Graphics2D g) {
        if (draftSelection != null) {
            draftSelection.paintMarchingAnts(g);
        }
        if (selection != null) {
            selection.paintMarchingAnts(g);
        }
    }

    /**
     * Applies the current selection as a clip to the given graphics.
     * It's assumed that the graphics context is relative to the canvas:
     * if it's coming from the image of an ImageLayer, then
     * it must be translated before calling this.
     */
    public void applyClipping(Graphics2D g) {
        if (selection != null) {
            g.setClip(selection.getShape());
        }
    }

    public PixelitorEdit changeShape(Shape candidate, String editName, boolean addToHistory) {
        return changeShape(candidate, getSelectionShape(), editName, addToHistory);
    }

    public PixelitorEdit changeShape(Shape candidate, Shape undoShape, String editName, boolean addToHistory) {
        assert selection != null;
        assert undoShape != null;

        Shape clipped = comp.clipToCanvasBounds(candidate);
        if (Shapes.isEmptyShape(clipped)) {
            return deselect(undoShape, addToHistory);
        }

        selection.setShape(clipped);
        var edit = new SelectionShapeChangeEdit(editName, comp, undoShape);
        if (addToHistory) {
            History.add(edit);
        }
        return edit;
    }

    public void setView(View view) {
        if (view != null) {
            if (selection != null) {
                selection.setView(view);
            }
            if (draftSelection != null) {
                draftSelection.setView(view);
            }
        } else { // closing or reloading
            if (selection != null) {
                disposeSelection();
            }
            disposeDraft();
        }
    }

    public void copyFrom(SelectionState src) {
        if (src.selection != null) {
            setSelection(new Selection(src.selection));
        }
    }

    public void imCoordsChanged(AffineTransform at, boolean isUndoRedo) {
        // the selection is explicitly reset to a backup shape
        // when something is undone/redone
        if (selection != null && !isUndoRedo) {
            selection.transform(at);
        }

        // we don't expect a draft selection now, but for consistency:
        if (draftSelection != null && !isUndoRedo) {
            draftSelection.transform(at);
        }
    }

    @SuppressWarnings("SameReturnValue")
    public boolean checkInvariants(View view) {
        if (selection != null && selection.getView() != view) {
            throw new AssertionError("bad view in selection");
        }
        if (draftSelection != null && draftSelection.getView() != view) {
            throw new AssertionError("bad view in draft selection");
        }
        return true;
    }

    @Override
    public DebugNode createDebugNode(String key) {
        DebugNode node = new DebugNode(key, this);

        node.addNullableDebuggable("draft selection", draftSelection);
        node.addNullableDebuggable("selection", selection);

        return node;
    }
}
