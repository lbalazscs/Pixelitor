/*
 * Copyright (c) 2011 by Jeremy Wood.
 * All rights reserved.
 *
 * The copyright of this software is owned by Jeremy Wood. 
 * You may not use, copy or modify this software, except in  
 * accordance with the license agreement you entered into with  
 * Jeremy Wood. For details see accompanying license terms.
 * 
 * This software is probably, but not necessarily, discussed here:
 * https://javagraphics.java.net/
 * 
 * That site should also contain the most recent official version
 * of this software.  (See the SVN repository for more details.)
 */

package com.bric.image.transition;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Shape;
import java.awt.geom.Area;

/**
 * This transition merges several shapes and shows the incoming image
 * clipped to that combined area, optionally outlined with a black stroke.
 */
public abstract class AbstractClippedTransition2D extends Transition2D {
    /**
     * Returns the shapes used to form the clipped area.
     *
     * @param progress the progress (from 0 to 1) of this transition
     * @param size     the dimensions of the frame
     * @return the shapes that make up the clipped area
     */
    protected abstract Shape[] getShapes(float progress, Dimension size);

    /**
     * Returns the stroke width for outlining the clipped area, or a value
     * {@code <= 0} if no outline should be drawn.
     *
     * @param progress the progress (from 0 to 1) of this transition
     * @param size     the dimensions of the frame
     * @return the width of the stroke
     */
    public abstract float getStrokeWidth(float progress, Dimension size);

    @Override
    public Transition2DInstruction[] getInstructions(float progress,
                                                     Dimension size) {
        Shape[] shapes = getShapes(progress, size);
        Area area = (shapes.length == 0) ? new Area() : new Area(shapes[0]);
        for (int i = 1; i < shapes.length; i++) {
            Shape shape = shapes[i];
            area.add(shape instanceof Area a ? a : new Area(shape));
        }

        float strokeWidth = getStrokeWidth(progress, size);
        if (strokeWidth <= 0) {
            return new Transition2DInstruction[]{
                new ImageInstruction(true),
                new ImageInstruction(false, null, area)
            };
        }

        return new Transition2DInstruction[]{
            new ImageInstruction(true),
            new ImageInstruction(false, null, area),
            new ShapeInstruction(area, null, Color.BLACK, strokeWidth)
        };
    }
}
