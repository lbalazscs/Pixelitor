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

import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Rectangle2D;

/**
 * Defines the available operations for combining
 * a new selection shape with an existing one.
 */
public enum ShapeCombinator {
    REPLACE("Replace") { // discards the previously selected area
        @Override
        public Shape combine(Shape existingShape, Shape newShape) {
            return newShape;
        }
    }, ADD("Add") { // adds the new selection area to the existing one
        @Override
        public Shape combine(Shape existingShape, Shape newShape) {
            if (existingShape instanceof Rectangle2D existingRect
                && newShape instanceof Rectangle2D newRect) {
                if (existingRect.contains(newRect)) {
                    return existingRect;
                }
                if (newRect.contains(existingRect)) {
                    return newRect;
                }
            }

            Area combinedArea = new Area(existingShape);
            combinedArea.add(new Area(newShape));
            return combinedArea;
        }
    }, SUBTRACT("Subtract") { // removes the new selection area from the existing one
        @Override
        public Shape combine(Shape existingShape, Shape newShape) {
            if (!existingShape.getBounds2D().intersects(newShape.getBounds2D())) {
                return existingShape;
            }
            if (existingShape instanceof Rectangle2D existingRect
                && newShape instanceof Rectangle2D newRect
                && newRect.contains(existingRect)) {
                return new Rectangle2D.Double();
            }

            Area remainingArea = new Area(existingShape);
            remainingArea.subtract(new Area(newShape));
            return remainingArea;
        }
    }, INTERSECT("Intersect") { // keeps only the areas common to both selections
        @Override
        public Shape combine(Shape existingShape, Shape newShape) {
            if (existingShape instanceof Rectangle2D existingRect
                && newShape instanceof Rectangle2D newRect) {
                return existingRect.intersects(newRect)
                    ? existingRect.createIntersection(newRect)
                    : new Rectangle2D.Double();
            }
            if (!existingShape.getBounds2D().intersects(newShape.getBounds2D())) {
                return new Rectangle2D.Double();
            }

            Area commonArea = new Area(existingShape);
            commonArea.intersect(new Area(newShape));
            return commonArea;
        }
    };

    private final String displayName;

    ShapeCombinator(String displayName) {
        this.displayName = displayName;
    }

    /**
     * Combines two shapes according to this combination mode.
     */
    public abstract Shape combine(Shape existingShape, Shape newShape);

    @Override
    public String toString() {
        return displayName;
    }

    public String getEditName() {
        return displayName + " Selection";
    }
}
