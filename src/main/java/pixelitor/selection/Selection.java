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

import pixelitor.AppMode;
import pixelitor.gui.View;
import pixelitor.history.PixelitorEdit;
import pixelitor.tools.move.MoveMode;
import pixelitor.tools.transform.Transformable;
import pixelitor.tools.util.ArrowKey;
import pixelitor.utils.Shapes;
import pixelitor.utils.Threads;
import pixelitor.utils.debug.DebugNode;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;

import static java.awt.BasicStroke.CAP_BUTT;
import static java.awt.BasicStroke.JOIN_ROUND;
import static java.awt.Color.BLACK;
import static java.awt.Color.WHITE;

/**
 * Represents a selection area on an image with an animated "marching ants" border.
 */
public class Selection implements Transformable {
    private static final double LINE_WIDTH = 1.0;
    private static final float DASH_LENGTH = 4.0f;

    // phase of the marching ants dash pattern in screen pixels, in [0, 2 * DASH_LENGTH)
    private float dashPhase;

    private Timer marchingAntsTimer;

    // the shape of the selection, in image-space coordinates relative to the canvas
    private Shape shape;

    // backup of the shape before a drag/transform started
    private Shape shapeBeforeTransform;

    // the view displaying this selection
    private View view;

    // if true, the marching ants animation is paused
    private boolean frozen = false;

    // if true, the "marching ants" are not painted at all
    private boolean hidden = false;

    // if true, this object should not be used anymore
    private boolean disposed = false;

    public Selection(Shape shape, View view) {
        assert view != null;

        this.shape = shape;
        this.view = view;

        // prevent marching in unit tests
        if (AppMode.isUnitTesting()) {
            frozen = true;
        }

        startMarching();

        assert checkInvariants();
    }

    public Selection(Selection orig) {
        assert orig.checkInvariants();

        // the shape can be shared because all changes
        // to committed selections create new instances
        this.shape = orig.shape;
        this.shapeBeforeTransform = orig.shapeBeforeTransform;

        this.frozen = orig.frozen;
        this.hidden = orig.hidden;
        this.disposed = orig.disposed;

        // the view is not copied directly; it will be set later
        this.view = null;

        // the animation timer is not copied; it will be started by setView if needed
        this.dashPhase = 0;
        this.marchingAntsTimer = null;

        assert checkInvariants();
    }

    /**
     * Starts the marching ants animation.
     */
    public void startMarching() {
        assert checkInvariants();
        assert view != null : "no view in selection";
        assert !isMarching();

        if (frozen || hidden) {
            return;
        }

        marchingAntsTimer = new Timer(100, _ -> {
            dashPhase = (dashPhase + 1.0f) % (2 * DASH_LENGTH);
            view.repaint();
        });
        marchingAntsTimer.start();
    }

    private void stopMarching() {
        if (marchingAntsTimer != null) {
            marchingAntsTimer.stop();
            marchingAntsTimer = null;
        }
    }

    public boolean isMarching() {
        return marchingAntsTimer != null;
    }

    /**
     * Paints the marching ants border onto the given Graphics2D,
     * which is assumed to be in image space.
     */
    public void paintMarchingAnts(Graphics2D g) {
        assert Threads.calledOnEDT() : Threads.callInfo();
        assert checkInvariants();

        if (hidden) {
            return;
        }

        Stroke origStroke = g.getStroke();

        // ensure that the border width doesn't depend on the zoom level,
        // considering that the graphics coordinates are in image space
        double viewScale = view.getZoomScale();
        float lineWidth = (float) (LINE_WIDTH / viewScale);

        float scaledDash = (float) (DASH_LENGTH / viewScale);
        float[] dash = {scaledDash, scaledDash};
        float scaledPhase = (float) (dashPhase / viewScale);

        // draw white dashes
        drawDashes(g, WHITE, lineWidth, dash, scaledPhase);

        // draw black dashes offset by one dash (half of the pattern period)
        float blackPhase = scaledPhase + scaledDash;
        drawDashes(g, BLACK, lineWidth, dash, blackPhase);

        // restore original stroke
        g.setStroke(origStroke);
    }

    private void drawDashes(Graphics2D g, Color color, float lineWidth, float[] dash, float phase) {
        g.setColor(color);
        g.setStroke(new BasicStroke(lineWidth,
            CAP_BUTT, JOIN_ROUND, 0.0f, dash, phase));
        g.draw(shape);
    }

    /**
     * Releases resources and marks this selection as unusable.
     */
    public void dispose() {
        assert AppMode.isUnitTesting() || Threads.calledOnEDT() : Threads.callInfo();
        assert checkInvariants();

        stopMarching();
        if (view != null) {
            view.repaint();
            view = null;
        }
        disposed = true;
    }

    public void setShape(Shape newShape) {
        shape = newShape;
        if (view != null) {
            view.repaint(); // don't wait for the marching-ants timer
        }
        assert checkInvariants();
    }

    public Shape getShape() {
        assert checkInvariants();
        return shape;
    }

    public boolean isRectangular() {
        assert checkInvariants();
        return shape instanceof Rectangle2D;
    }

    /**
     * Returns the bounds of the selection shape in image-space coordinates.
     */
    public Rectangle getShapeBounds() {
        assert checkInvariants();
        return shape.getBounds();
    }

    public Rectangle2D getShapeBounds2D() {
        assert checkInvariants();
        return shape.getBounds2D();
    }

    public void nudge(ArrowKey key) {
        transformAndAddHistory("Nudge Selection", key.toTransform());
    }

    private void transformAndAddHistory(String editName, AffineTransform at) {
        assert checkInvariants();

        Shape newShape = transformShape(shape, at);
        view.getComp().getSelectionState().changeShape(newShape, editName, true);
    }

    /**
     * Transforms the selection shape without history or canvas clipping.
     */
    public void transform(AffineTransform at) {
        assert checkInvariants();
        shape = transformShape(shape, at);
    }

    private static Shape transformShape(Shape s, AffineTransform at) {
        if (at.isIdentity()) {
            return s;
        }
        // preserve Rectangle2D type if possible
        if (s instanceof Rectangle2D rect && (at.getType() & ~AffineTransform.TYPE_TRANSLATION) == 0) {
            return new Rectangle2D.Double(
                rect.getX() + at.getTranslateX(),
                rect.getY() + at.getTranslateY(),
                rect.getWidth(),
                rect.getHeight());
        }
        return at.createTransformedShape(s);
    }

    public boolean isHidden() {
        return hidden;
    }

    /**
     * Hides or shows the selection border.
     */
    public void setHidden(boolean hide) {
        assert checkInvariants();
        assert view != null;

        if (hidden == hide) {
            return; // no change
        }
        hidden = hide;

        if (hidden) {
            stopMarching();
        } else {
            startMarching();
        }

        view.repaint();
    }

    public boolean isFrozen() {
        return frozen;
    }

    /**
     * Freezes or unfreezes the marching ants animation.
     */
    public void setFrozen(boolean frozen) {
        assert checkInvariants();
        if (this.frozen == frozen) {
            return; // no change
        }

        this.frozen = frozen;
        if (this.frozen) {
            stopMarching();
        } else {
            startMarching();
        }
    }

    public void setView(View view) {
        assert checkInvariants();

        assert view != null;
        assert !isMarching();

        this.view = view;
        startMarching();
    }

    public View getView() {
        return view;
    }

    /**
     * Returns true if this selection is still valid and usable.
     */
    public boolean isValid() {
        return !disposed;
    }

    /**
     * Prepares for a transformation session by backing up the current shape.
     */
    @Override
    public void prepareForTransform() {
        assert checkInvariants();

        shapeBeforeTransform = shape;
    }

    /**
     * Applies a transformation relative to the backup shape.
     */
    private void transformFromBackup(AffineTransform at) {
        assert checkInvariants();
        assert shapeBeforeTransform != null;

        shape = at.createTransformedShape(shapeBeforeTransform);
    }

    /**
     * Moves the selection shape during a drag operation.
     */
    public void moveWhileDragging(double imDx, double imDy) {
        assert checkInvariants();
        assert shapeBeforeTransform != null;

        if (shapeBeforeTransform instanceof Rectangle2D origRect) {
            // translate manually to preserve the type information
            shape = new Rectangle2D.Double(
                origRect.getX() + imDx, origRect.getY() + imDy,
                origRect.getWidth(), origRect.getHeight());
        } else {
            shape = Shapes.translate(shapeBeforeTransform, imDx, imDy);
        }
    }

    /**
     * Finalizes the transformation of the selection shape
     * and returns an edit for undo/redo.
     */
    @Override
    public PixelitorEdit finalizeTransform() {
        assert checkInvariants();
        assert shapeBeforeTransform != null;

        Shape origShape = shapeBeforeTransform;
        shapeBeforeTransform = null;

        return view.getComp().getSelectionState().changeShape(
            shape, origShape, MoveMode.MOVE_SELECTION_ONLY.getEditName(), false);
    }

    @Override
    public void cancelTransform() {
        if (shapeBeforeTransform != null) {
            shape = shapeBeforeTransform;
            shapeBeforeTransform = null;

            // the view can be null if we are canceling because a deselect happened
            if (view != null) {
                view.repaint();
            }
        }
    }

    @Override
    public void imTransform(AffineTransform transform) {
        transformFromBackup(transform);
    }

    @Override
    public void updateUI(View view) {
        view.repaint();
    }

    /**
     * Checks the invariants of an alive (non-disposed) selection.
     */
    public boolean checkInvariants() {
        if (disposed) {
            throw new AssertionError("disposed");
        }
        if (shape == null) {
            throw new AssertionError("no shape");
        }
        if (hidden && isMarching()) {
            throw new AssertionError("marching while hidden");
        }
        if (frozen && isMarching()) {
            throw new AssertionError("marching while frozen");
        }
        if (view == null && isMarching()) {
            throw new AssertionError("marching without view");
        }
        return true;
    }

    @Override
    public DebugNode createDebugNode(String name) {
        var node = new DebugNode(name, this);

        node.addBoolean("hidden", hidden);
        node.addBoolean("disposed", disposed);
        node.addBoolean("frozen", frozen);
        node.addBoolean("marching", isMarching());
        node.addBoolean("rectangular", isRectangular());

        node.addString("shape class", shape.getClass().getName());
        node.addAsString("bounds", getShapeBounds());
        node.addAsString("bounds 2D", getShapeBounds2D());

        return node;
    }

    @Override
    public String toString() {
        String compStr = view != null ? view.getComp().getName() : "no view";
        String shapeStr = shape != null ? shape.getClass().getName() + " " + shape.getBounds() : "null";
        return "Selection{compName=" + compStr
            + ", disposed=" + disposed
            + ", shape=" + shapeStr
            + '}';
    }
}
