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

import pixelitor.tools.selection.MagicWandSelectionTool;
import pixelitor.tools.util.Drag;
import pixelitor.tools.util.PMouseEvent;

import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;

/**
 * The different ways a selection shape can be created or updated interactively.
 * Depending on the tool's interaction model (drag-based vs. click-based),
 * each constant implements either createShapeFromDrag or createShapeFromEvent,
 * throwing an exception for the unsupported interaction type.
 */
public enum SelectionType {
    RECTANGLE("Rectangle") {
        @Override
        public Shape createShapeFromDrag(Drag drag, Shape currentShape) {
            // ignores currentShape, always creates a new rectangle from the drag
            return drag.toPosImRect();
        }
    }, ELLIPSE("Ellipse") {
        @Override
        public Shape createShapeFromDrag(Drag drag, Shape currentShape) {
            // ignores currentShape, always creates a new ellipse from the drag
            Rectangle2D r = drag.toPosImRect();
            return new Ellipse2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight());
        }
    }, FREEHAND("Freehand") {
        @Override
        public Shape createShapeFromDrag(Drag drag, Shape currentShape) {
            if (currentShape instanceof Path2D path) {
                // extend the existing path
                path.lineTo(drag.getEndX(), drag.getEndY());
                return path;
            } else {
                // start a new path
                Path2D p = new Path2D.Double();
                p.moveTo(drag.getStartX(), drag.getStartY());
                p.lineTo(drag.getEndX(), drag.getEndY());
                return p;
            }
        }

        @Override
        public void finalizeShape(Shape shape) {
            if (shape instanceof Path2D path) {
                path.closePath();
            }
        }
    }, POLYGONAL("Polygonal") {
        @Override
        public Shape createShapeFromEvent(PMouseEvent e, Shape currentShape) {
            if (currentShape instanceof Path2D path) {
                // extend the existing path
                path.lineTo(e.getImX(), e.getImY());
                return path;
            } else {
                // start a new path
                Path2D p = new Path2D.Double();
                p.moveTo(e.getImX(), e.getImY());
                // first point only defines the start, no line yet
                return p;
            }
        }

        @Override
        public void finalizeShape(Shape shape) {
            if (shape instanceof Path2D path) {
                path.closePath();
            }
        }
    }, MAGIC_WAND("Magic Wand") {
        @Override
        public Shape createShapeFromEvent(PMouseEvent e, Shape currentShape) {
            // ignores currentShape
            return MagicWandSelectionTool.createSelectionShape(e);
        }
    };

    private final String displayName;

    SelectionType(String displayName) {
        this.displayName = displayName;
    }

    /**
     * Creates or updates a selection shape based on drag input.
     * Only drag-based types (Rectangle, Ellipse, Freehand) override this.
     */
    public Shape createShapeFromDrag(Drag drag, Shape currentShape) {
        throw new UnsupportedOperationException(this + " is not created from a drag");
    }

    /**
     * Creates or updates a selection shape based on mouse event input.
     * Only event-based types (Polygonal, Magic Wand) override this.
     */
    public Shape createShapeFromEvent(PMouseEvent e, Shape currentShape) {
        throw new UnsupportedOperationException(this + " is not created from mouse events");
    }

    /**
     * Finalizes the selection shape before it is committed.
     */
    public void finalizeShape(Shape shape) {
        // most selection types do not require finalization
    }

    @Override
    public String toString() {
        return displayName;
    }
}
