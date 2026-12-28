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

import net.jafama.FastMath;

import java.awt.Dimension;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;

/**
 * This creates a pattern of growing shapes.  (The new frame is clipped
 * to these shapes.)
 */
public class DiamondsTransition2D extends Transition2D {
    public static final int TYPE_DIAMOND = 0;
    public static final int TYPE_CIRCLE = 1;
    public static final int TYPE_SQUARE = 2;
    public static final int TYPE_TRIANGLE = 3;
    public static final int TYPE_HEXAGON = 4;
    public static final int TYPE_STAR = 5;
    public static final int TYPE_CROSS = 6;
    public static final int TYPE_SPARKLE = 7;
    public static final int TYPE_HEART = 8;
    public static final int TYPE_CLOVER = 9;
    public static final int TYPE_FLOWER = 10;
    public static final int TYPE_GEAR = 11;

    // Precomputed unit-normalized (relative to currentHalfSize) vertices and curves,
    // all wound clockwise in screen coordinates to match WIND_NON_ZERO.
    // Sized so the staggered lattice fully covers the canvas at progress == 1.0f.
    private static final float[] HEXAGON_VERTS = createPolygon(6, 1.05157f, -Math.PI / 2.0);
    private static final float[] STAR_5_VERTS = createStar(5, 1.70785f, 0.70066f, -Math.PI / 2.0);
    private static final float[] GEAR_VERTS = createGear(8, 1.25803f, 0.82494f, 14.0, 9.0);
    private static final float[] FLOWER_CURVES = createFlower(6, 0.66679f, 1.52805f, 24.0);

    private final int shapeSize;
    private final int type;
    private final double angle;

    /**
     * Creates a new DiamondsTransition2D.
     *
     * @param size the width of the diamonds.
     *             It is not recommended that this value is less than 40, as that
     *             can really hurt performance in some situations.
     */
    public DiamondsTransition2D(int size, int type, double angle) {
        if (size <= 0) {
            throw new IllegalArgumentException("size (" + size + ") must be positive");
        }
        if (type < TYPE_DIAMOND || type > TYPE_GEAR) {
            throw new IllegalArgumentException("Invalid type: " + type);
        }
        this.shapeSize = size;
        this.type = type;
        this.angle = angle;
    }

    @Override
    public Transition2DInstruction[] getInstructions(float progress, Dimension size) {
        float dx = wrapOffset(size.width / 2.0f, shapeSize);
        float dy = wrapOffset(size.height / 2.0f, shapeSize);

        // if the angle is not 0, then extra shapes have to be generated
        float extraX = 0.0f;
        float extraY = 0.0f;
        if (angle != 0) {
            double sin = Math.abs(FastMath.sin(angle));
            double cos = Math.abs(FastMath.cos(angle));

            double rotatedWidth = size.width * cos + size.height * sin;
            double rotatedHeight = size.height * cos + size.width * sin;

            // Keep padding as multiples of shapeSize so the grid phase (and row stagger)
            // stays centered when the angle changes.
            extraX = roundUpToMultiple((rotatedWidth - size.width) / 2.0, shapeSize);
            extraY = roundUpToMultiple((rotatedHeight - size.height) / 2.0, shapeSize);
        }

        float halfShapeSize = shapeSize / 2.0f;
        int rows = (int) Math.ceil((size.height + 2 * shapeSize + dy + 2 * extraY) / halfShapeSize);
        int cols = (int) Math.ceil((size.width + shapeSize + dx + 2 * extraX) / shapeSize);
        int capacityPerShape = switch (type) {
            case TYPE_TRIANGLE -> 4;
            case TYPE_DIAMOND, TYPE_SQUARE -> 5;
            case TYPE_HEXAGON -> 7;
            case TYPE_SPARKLE -> 9;
            case TYPE_STAR -> 11;
            case TYPE_CIRCLE, TYPE_CROSS, TYPE_CLOVER -> 13;
            case TYPE_HEART, TYPE_FLOWER -> 19;
            case TYPE_GEAR -> 33;
            default -> throw new IllegalStateException("type = " + type);
        };
        Path2D.Float path = new Path2D.Float(Path2D.WIND_NON_ZERO, rows * cols * capacityPerShape);

        float currentSize = shapeSize * progress;
        float currentHalfSize = currentSize / 2.0f;
        boolean evenRow = true;
        for (float y = -dy - shapeSize - extraY; y < size.height + shapeSize + extraY; y += halfShapeSize) {
            float polkaX = evenRow ? halfShapeSize : 0;
            for (float x = -dx - extraX; x < size.width + shapeSize + extraX; x += shapeSize) {
                addShape(path, x + polkaX, y, currentSize, currentHalfSize);
            }
            evenRow = !evenRow;
        }

        Shape clipShape = path;
        if (angle != 0) {
            double cx = size.width / 2.0;
            double cy = size.height / 2.0;
            AffineTransform rotation = AffineTransform.getRotateInstance(angle, cx, cy);
            clipShape = rotation.createTransformedShape(path);
        }

        return new Transition2DInstruction[]{
            new ImageInstruction(true),
            new ImageInstruction(false, null, clipShape)
        };
    }

    private void addShape(Path2D.Float path, float adjX, float y, float currentSize, float currentHalfSize) {
        switch (type) {
            case TYPE_DIAMOND -> {
                path.moveTo(adjX, y - currentHalfSize);
                path.lineTo(adjX + currentHalfSize, y);
                path.lineTo(adjX, y + currentHalfSize);
                path.lineTo(adjX - currentHalfSize, y);
                path.closePath();
            }
            case TYPE_CIRCLE -> path.append(new Ellipse2D.Float(
                adjX - currentHalfSize, y - currentHalfSize, currentSize, currentSize), false);
            case TYPE_SQUARE -> {
                float left = adjX - currentHalfSize;
                float top = y - currentHalfSize;
                float right = left + currentSize;
                float bottom = top + currentSize;
                path.moveTo(left, top);
                path.lineTo(right, top);
                path.lineTo(right, bottom);
                path.lineTo(left, bottom);
                path.closePath();
            }
            case TYPE_TRIANGLE -> {
                path.moveTo(adjX, y - currentHalfSize);
                path.lineTo(adjX + currentSize, y + currentHalfSize);
                path.lineTo(adjX - currentSize, y + currentHalfSize);
                path.closePath();
            }
            case TYPE_HEXAGON -> addPolygon(path, adjX, y, currentHalfSize, HEXAGON_VERTS);
            case TYPE_STAR -> addPolygon(path, adjX, y, currentHalfSize, STAR_5_VERTS);
            case TYPE_CROSS -> {
                float w = 0.50f * currentHalfSize;
                float l = 1.50f * currentHalfSize;
                path.moveTo(adjX - w, y - l);
                path.lineTo(adjX + w, y - l);
                path.lineTo(adjX + w, y - w);
                path.lineTo(adjX + l, y - w);
                path.lineTo(adjX + l, y + w);
                path.lineTo(adjX + w, y + w);
                path.lineTo(adjX + w, y + l);
                path.lineTo(adjX - w, y + l);
                path.lineTo(adjX - w, y + w);
                path.lineTo(adjX - l, y + w);
                path.lineTo(adjX - l, y - w);
                path.lineTo(adjX - w, y - w);
                path.closePath();
            }
            case TYPE_SPARKLE -> {
                float r = (38.0f / 21.0f) * currentHalfSize;
                float c = (2.0f / 21.0f) * currentHalfSize;
                path.moveTo(adjX, y - r);
                path.quadTo(adjX + c, y - c, adjX + r, y);
                path.quadTo(adjX + c, y + c, adjX, y + r);
                path.quadTo(adjX - c, y + c, adjX - r, y);
                path.quadTo(adjX - c, y - c, adjX, y - r);
                path.closePath();
            }
            case TYPE_HEART -> {
                float size = 2.46801f * currentHalfSize;
                float half = size / 2.0f;
                float x = adjX - half;
                float topY = y - half;
                float maxX = x + size;
                float bottomY = topY + size;

                float cp1XLeft = x + 0.42f * size;
                float cp1XRight = x + 0.58f * size;
                float cp1Y = topY + 0.78f * size;
                float cp2Y = topY + 0.60f * size;
                float sideY = topY + 0.30f * size;
                float cp3Y = topY + 0.18f * size;
                float cp4XLeft = x + 0.10f * size;
                float cp4XRight = x + 0.90f * size;
                float cp5XLeft = x + 0.40f * size;
                float cp5XRight = x + 0.60f * size;
                float topCenterY = topY + 0.18f * size;
                float topXLeft = x + 0.25f * size;
                float topXRight = x + 0.75f * size;

                // same geometry as CustomShapes.createHeart, wound clockwise to match WIND_NON_ZERO
                path.moveTo(adjX, bottomY);
                // left side
                path.curveTo(cp1XLeft, cp1Y, x, cp2Y, x, sideY);
                path.curveTo(x, cp3Y, cp4XLeft, topY, topXLeft, topY);
                path.curveTo(cp5XLeft, topY, adjX, topCenterY, adjX, topCenterY);
                // right side
                path.curveTo(adjX, topCenterY, cp5XRight, topY, topXRight, topY);
                path.curveTo(cp4XRight, topY, maxX, cp3Y, maxX, sideY);
                path.curveTo(maxX, cp2Y, cp1XRight, cp1Y, adjX, bottomY);
                path.closePath();
            }
            case TYPE_CLOVER -> {
                float d = 0.50f * currentHalfSize;
                float k = 1.55f * currentHalfSize;
                float a = 1.25f * currentHalfSize;
                path.moveTo(adjX + d, y - d);
                path.curveTo(adjX + k, y - a, adjX + k, y + a, adjX + d, y + d);
                path.curveTo(adjX + a, y + k, adjX - a, y + k, adjX - d, y + d);
                path.curveTo(adjX - k, y + a, adjX - k, y - a, adjX - d, y - d);
                path.curveTo(adjX - a, y - k, adjX + a, y - k, adjX + d, y - d);
                path.closePath();
            }
            case TYPE_FLOWER -> addCubicLoop(path, adjX, y, currentHalfSize, FLOWER_CURVES);
            case TYPE_GEAR -> addPolygon(path, adjX, y, currentHalfSize, GEAR_VERTS);
            default -> throw new IllegalStateException("type = " + type);
        }
    }

    private static void addPolygon(Path2D.Float path, float cx, float cy, float scale, float[] verts) {
        path.moveTo(cx + verts[0] * scale, cy + verts[1] * scale);
        for (int i = 2; i < verts.length; i += 2) {
            path.lineTo(cx + verts[i] * scale, cy + verts[i + 1] * scale);
        }
        path.closePath();
    }

    private static void addCubicLoop(Path2D.Float path, float cx, float cy, float scale, float[] data) {
        path.moveTo(cx + data[0] * scale, cy + data[1] * scale);
        for (int i = 2; i < data.length; i += 6) {
            path.curveTo(
                cx + data[i] * scale, cy + data[i + 1] * scale,
                cx + data[i + 2] * scale, cy + data[i + 3] * scale,
                cx + data[i + 4] * scale, cy + data[i + 5] * scale
            );
        }
        path.closePath();
    }

    private static float[] createPolygon(int sides, float radius, double startAngle) {
        float[] verts = new float[sides * 2];
        double step = 2.0 * Math.PI / sides;
        for (int i = 0; i < sides; i++) {
            double a = startAngle + i * step;
            verts[i * 2] = (float) (Math.cos(a) * radius);
            verts[i * 2 + 1] = (float) (Math.sin(a) * radius);
        }
        return verts;
    }

    private static float[] createStar(int points, float outerRadius, float innerRadius, double startAngle) {
        int totalVerts = points * 2;
        float[] verts = new float[totalVerts * 2];
        double step = Math.PI / points;
        for (int i = 0; i < totalVerts; i++) {
            double a = startAngle + i * step;
            float r = (i % 2 == 0) ? outerRadius : innerRadius;
            verts[i * 2] = (float) (Math.cos(a) * r);
            verts[i * 2 + 1] = (float) (Math.sin(a) * r);
        }
        return verts;
    }

    private static float[] createGear(int teeth, float outerRadius, float innerRadius,
                                      double baseHalfDeg, double tipHalfDeg) {
        float[] verts = new float[teeth * 8];
        double step = 2.0 * Math.PI / teeth;
        double baseHalf = Math.toRadians(baseHalfDeg);
        double tipHalf = Math.toRadians(tipHalfDeg);
        int idx = 0;
        for (int i = 0; i < teeth; i++) {
            double a = i * step;
            verts[idx++] = (float) (Math.cos(a - baseHalf) * innerRadius);
            verts[idx++] = (float) (Math.sin(a - baseHalf) * innerRadius);
            verts[idx++] = (float) (Math.cos(a - tipHalf) * outerRadius);
            verts[idx++] = (float) (Math.sin(a - tipHalf) * outerRadius);
            verts[idx++] = (float) (Math.cos(a + tipHalf) * outerRadius);
            verts[idx++] = (float) (Math.sin(a + tipHalf) * outerRadius);
            verts[idx++] = (float) (Math.cos(a + baseHalf) * innerRadius);
            verts[idx++] = (float) (Math.sin(a + baseHalf) * innerRadius);
        }
        return verts;
    }

    private static float[] createFlower(int petals, float valleyRadius, float controlRadius,
                                        double controlHalfDeg) {
        float[] data = new float[2 + petals * 6];
        double step = 2.0 * Math.PI / petals;
        double halfStep = step / 2.0;
        double ctrlHalf = Math.toRadians(controlHalfDeg);

        data[0] = (float) (Math.cos(-halfStep) * valleyRadius);
        data[1] = (float) (Math.sin(-halfStep) * valleyRadius);

        int idx = 2;
        for (int i = 0; i < petals; i++) {
            double center = i * step;
            data[idx++] = (float) (Math.cos(center - ctrlHalf) * controlRadius);
            data[idx++] = (float) (Math.sin(center - ctrlHalf) * controlRadius);
            data[idx++] = (float) (Math.cos(center + ctrlHalf) * controlRadius);
            data[idx++] = (float) (Math.sin(center + ctrlHalf) * controlRadius);
            data[idx++] = (float) (Math.cos(center + halfStep) * valleyRadius);
            data[idx++] = (float) (Math.sin(center + halfStep) * valleyRadius);
        }
        return data;
    }

    private static float wrapOffset(float value, int step) {
        float mod = value % step;
        return mod == 0 ? step : mod;
    }

    private static float roundUpToMultiple(double value, int step) {
        return (float) (Math.floor(value / step) + 1) * step;
    }

    @Override
    public String toString() {
        return "Diamonds (" + shapeSize + ")";
    }
}
