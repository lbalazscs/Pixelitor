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
import java.awt.geom.Path2D;
import java.util.Random;

/**
 * This resembles a bucket of paint being thrown at a wall. The
 * clipping of the incoming shape is this liquid-dripping outline,
 * either dripping vertically from the top or splattering radially
 * around a center point.
 */
public class GooTransition2D extends AbstractClippedTransition2D {
    /**
     * Vertical dripping mode: columns wipe downward from the top edge.
     */
    public static final int VERTICAL = 0;

    /**
     * Radial paint-splat mode: columns map to polar angles around a center point.
     */
    public static final int RADIAL = 1;

    private static final int DEFAULT_COLUMNS = 20;
    private static final float MIN_FINAL_POSITION = 1.2f;
    private static final float SLOW_COLUMN_THRESHOLD = 1.3f;
    private static final float MIN_PADDING = 4.0f;
    private static final float DEFAULT_CENTER = 0.5f;

    // Radial mode. Radii and lengths are relative to the distance
    // between the center and the farthest corner.
    // Share of the blob's growth that happens as an initial impact burst.
    private static final double RADIAL_BURST = 0.14;
    // How much a direction can run ahead or lag behind. Must stay below 1,
    // otherwise parts of the outline could move backwards.
    private static final double RADIAL_MAX_BIAS = 0.7;
    // Longest spurt, relative to the central blob's radius at the time it ends.
    private static final double RADIAL_MAX_FINGER = 0.9;
    // Limits the length of a narrow finger, so that it can't turn into a spike.
    private static final double RADIAL_MAX_SLENDERNESS = 2.8;
    // Tongues are broad, long surges, which reshape the young splat one after
    // another. Their length is relative to the blob like that of the fingers.
    private static final int RADIAL_MAX_TONGUES = 4;
    private static final double RADIAL_TONGUE_LENGTH = 1.1;
    private static final double RADIAL_TONGUE_HALF_WIDTH = 0.5; // radians
    private static final double RADIAL_TONGUE_DURATION = 0.12;
    private static final double RADIAL_TONGUE_INTERVAL = 0.085;
    private static final int RADIAL_MIN_SAMPLES = 360;
    private static final int RADIAL_SAMPLES_PER_COLUMN = 16;
    // Surface tension: the number of smoothing passes over the sampled radius.
    private static final int RADIAL_SMOOTHING = 32;
    // Only every n-th sample becomes a point of the outline. Java snaps the
    // ends of the curves to pixels by default, so many tiny curves look jagged.
    private static final int RADIAL_SAMPLES_PER_CURVE = 4;

    // Vertical mode: position = offset + speed * p + accel * p^2
    private final float[] offsets;
    private final float[] speeds;
    private final float[] accels;

    // Radial mode only: one finger per column, followed by the tongues
    private final Finger[] fingers;
    private final Wave earlyWave;
    private final Wave lateWave;

    private final int mode;
    private int strokeWidth = 1;
    private float centerX = DEFAULT_CENTER;
    private float centerY = DEFAULT_CENTER;
    private boolean inward = false;

    /**
     * Creates a new vertical goo transition with {@value #DEFAULT_COLUMNS} columns.
     */
    public GooTransition2D() {
        this(DEFAULT_COLUMNS, System.currentTimeMillis(), VERTICAL);
    }

    /**
     * Creates a new goo transition.
     *
     * @param columns the number of columns (or angular lobes in {@link #RADIAL} mode) to use (must be positive).
     * @param seed    the initial random seed for generating the column parameters.
     * @param mode    the transition mode ({@link #VERTICAL} or {@link #RADIAL}).
     * @throws IllegalArgumentException if {@code columns <= 0} or {@code mode} is invalid.
     */
    public GooTransition2D(int columns, long seed, int mode) {
        if (columns <= 0) {
            throw new IllegalArgumentException("columns must be positive: " + columns);
        }
        if (mode != VERTICAL && mode != RADIAL) {
            throw new IllegalArgumentException("mode must be VERTICAL or RADIAL: " + mode);
        }

        this.mode = mode;
        offsets = new float[columns];
        speeds = new float[columns];
        accels = new float[columns];
        if (mode == RADIAL) {
            Random random = new Random(seed);
            fingers = createFingers(columns, random);
            earlyWave = Wave.random(random);
            lateWave = Wave.random(random);
        } else {
            fingers = null;
            earlyWave = null;
            lateWave = null;
            initializeColumns(seed);
        }
    }

    private void initializeColumns(long seed) {
        Random random = new Random();
        int columns = offsets.length;

        // Rejection-sample until every column clears the target boundary by progress = 1,
        // while at least one column remains slow enough to span most of the transition.
        boolean valid = false;
        while (!valid) {
            seed++;
            random.setSeed(seed);
            valid = true;
            boolean hasSlowColumn = false;

            for (int i = 0; i < columns; i++) {
                offsets[i] = -random.nextFloat();
                speeds[i] = 1.0f;
                accels[i] = 4.0f * random.nextFloat() + 0.2f;

                // Fraction reached at progress = 1: offset + speed + accel
                float finalPosition = offsets[i] + speeds[i] + accels[i];
                if (finalPosition < MIN_FINAL_POSITION) {
                    valid = false;
                    break;
                }
                if (finalPosition < SLOW_COLUMN_THRESHOLD) {
                    hasSlowColumn = true;
                }
            }

            valid = valid && hasSlowColumn;
        }
    }

    @Override
    public Transition2DInstruction[] getInstructions(float progress, Dimension size) {
        if (mode == VERTICAL) {
            return super.getInstructions(progress, size);
        }

        // The radial outline doesn't cross itself, so it can be used directly. Going
        // through Area would be slower, and Area can split such detailed outlines
        // into pieces, which leaves horizontal seams in the stroke.
        Shape[] shapes = getRadialShapes(progress, size);
        Shape clip = (shapes.length == 0) ? new Path2D.Float() : shapes[0];

        if (strokeWidth <= 0) {
            return new Transition2DInstruction[]{
                new ImageInstruction(true),
                new ImageInstruction(false, null, clip)
            };
        }
        return new Transition2DInstruction[]{
            new ImageInstruction(true),
            new ImageInstruction(false, null, clip),
            new ShapeInstruction(clip, null, Color.BLACK, strokeWidth)
        };
    }

    @Override
    protected Shape[] getShapes(float progress, Dimension size) {
        if (mode == RADIAL) {
            return getRadialShapes(progress, size);
        }
        return getVerticalShapes(progress, size);
    }

    private Shape[] getVerticalShapes(float progress, Dimension size) {
        float progressSq = progress * progress;
        float columnWidth = (float) size.width / offsets.length;
        float halfWidth = columnWidth / 2.0f;
        // Keeps the outer border stroke off-screen even for larger stroke widths.
        float padding = Math.max(MIN_PADDING, strokeWidth);

        Path2D.Float path = new Path2D.Float(Path2D.WIND_NON_ZERO, offsets.length + 4);
        float prevY = columnY(0, progress, progressSq, size.height);
        path.moveTo(-padding, -padding);
        path.lineTo(-padding, prevY);
        path.lineTo(halfWidth, prevY);

        for (int i = 1; i < offsets.length; i++) {
            float boundaryX = i * columnWidth;
            float endX = boundaryX + halfWidth;
            float currY = columnY(i, progress, progressSq, size.height);
            // Both control points share boundaryX so the curve eases horizontally between columns.
            path.curveTo(boundaryX, prevY, boundaryX, currY, endX, currY);
            prevY = currY;
        }

        path.lineTo(size.width + padding, prevY);
        path.lineTo(size.width + padding, -padding);
        path.closePath();

        return new Shape[]{path};
    }

    private Shape[] getRadialShapes(float progress, Dimension size) {
        float effectiveProgress = inward ? (1.0f - progress) : progress;
        // No splat yet (outward), or no hole left (inward): nothing to reveal.
        if (inward ? effectiveProgress >= 1 : effectiveProgress <= 0) {
            return new Shape[0];
        }

        float padding = Math.max(MIN_PADDING, strokeWidth);
        float cx = size.width * centerX;
        float cy = size.height * centerY;
        float dx = Math.max(cx, size.width - cx);
        float dy = Math.max(cy, size.height - cy);
        // Extra margin ensures all four corners of the padded outer rect are covered at full radius.
        float maxRadius = (float) Math.hypot(dx, dy) + padding * 1.5f;

        int windingRule = inward ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO;
        Path2D.Float path = new Path2D.Float(windingRule, radialSamples() / RADIAL_SAMPLES_PER_CURVE + 8);

        if (inward) {
            path.moveTo(-padding, -padding);
            path.lineTo(size.width + padding, -padding);
            path.lineTo(size.width + padding, size.height + padding);
            path.lineTo(-padding, size.height + padding);
            path.closePath();
        }

        if (effectiveProgress > 0) {
            appendRadialSplat(path, cx, cy, maxRadius, effectiveProgress);
        }

        return new Shape[]{path};
    }

    /**
     * Appends the splat outline. It's defined by its radius as a function of
     * the angle, therefore it can't intersect itself. No part of this radius
     * ever decreases with the progress, so the paint never retreats.
     */
    private void appendRadialSplat(Path2D.Float path, float cx, float cy,
                                   float maxRadius, float progress) {
        int count = fingers.length;
        double[] lengths = new double[count];
        for (int i = 0; i < count; i++) {
            lengths[i] = fingers[i].length(progress);
        }

        int samples = radialSamples();
        double step = 2 * Math.PI / samples;
        double[] radii = new double[samples];
        for (int s = 0; s < samples; s++) {
            double angle = s * step;

            // Each direction has its own speed, which also changes over time.
            // This bends the time without changing its start and end.
            double bias = RADIAL_MAX_BIAS
                * ((1 - progress) * earlyWave.at(angle) + progress * lateWave.at(angle));
            double radius = coreRadius(progress + progress * (1 - progress) * bias);

            for (int i = 0; i < count; i++) {
                double distance = Math.IEEEremainder(angle - fingers[i].angle(), 2 * Math.PI)
                    / fingers[i].halfWidth();
                if (Math.abs(distance) < 1) {
                    // flat on the top, for a round fingertip
                    radius += lengths[i] * smoothStep(1 - distance * distance);
                }
            }
            radii[s] = radius;
        }

        radii = relax(radii);

        int points = samples / RADIAL_SAMPLES_PER_CURVE;
        double[] x = new double[points];
        double[] y = new double[points];
        for (int i = 0; i < points; i++) {
            int s = i * RADIAL_SAMPLES_PER_CURVE;
            double angle = s * step;
            x[i] = cx + maxRadius * radii[s] * Math.cos(angle);
            y[i] = cy + maxRadius * radii[s] * Math.sin(angle);
        }
        appendSmoothLoop(path, x, y);
    }

    private int radialSamples() {
        return Math.max(RADIAL_MIN_SAMPLES, RADIAL_SAMPLES_PER_COLUMN * fingers.length);
    }

    /**
     * The radius of the central blob: it bursts out on impact, then spreads
     * with increasing speed, and reaches the farthest corner at time = 1.
     */
    private static double coreRadius(double time) {
        return RADIAL_BURST * burst(time) + (1 - RADIAL_BURST) * Math.pow(time, 2.3);
    }

    private static double burst(double time) {
        return 1 - Math.pow(1 - time, 6);
    }

    private static double smoothStep(double t) {
        double c = Math.clamp(t, 0.0, 1.0);
        return c * c * (3 - 2 * c);
    }

    /**
     * Rounds off the creases between the fingers, like surface tension would.
     * It only averages neighbors, so it can't make the outline move backwards.
     */
    private static double[] relax(double[] radii) {
        int n = radii.length;
        double[] from = radii;
        double[] to = new double[n];
        for (int pass = 0; pass < RADIAL_SMOOTHING; pass++) {
            for (int i = 0; i < n; i++) {
                to[i] = (from[(i + n - 1) % n] + 2 * from[i] + from[(i + 1) % n]) / 4;
            }
            double[] swap = from;
            from = to;
            to = swap;
        }
        return from;
    }

    /**
     * Appends a closed Catmull-Rom spline through the given points.
     */
    private static void appendSmoothLoop(Path2D.Float path, double[] x, double[] y) {
        int n = x.length;
        path.moveTo(x[0], y[0]);
        for (int i = 0; i < n; i++) {
            int prev = (i + n - 1) % n;
            int next = (i + 1) % n;
            int afterNext = (i + 2) % n;
            path.curveTo(
                x[i] + (x[next] - x[prev]) / 6, y[i] + (y[next] - y[prev]) / 6,
                x[next] - (x[afterNext] - x[i]) / 6, y[next] - (y[afterNext] - y[i]) / 6,
                x[next], y[next]);
        }
        path.closePath();
    }

    private static Finger[] createFingers(int count, Random random) {
        double[] spans = new double[count];
        double totalSpan = 0;
        for (int i = 0; i < count; i++) {
            spans[i] = random.nextDouble(0.5, 1.5);
            totalSpan += spans[i];
        }

        double angle = random.nextDouble(2 * Math.PI);
        int tongues = Math.min(count, RADIAL_MAX_TONGUES);
        Finger[] result = new Finger[count + tongues];
        for (int i = 0; i < count; i++) {
            double span = 2 * Math.PI * spans[i] / totalSpan;
            double halfWidth = Math.min(0.5, span * random.nextDouble(0.6, 0.85));
            double maxLength = Math.min(RADIAL_MAX_FINGER, RADIAL_MAX_SLENDERNESS * halfWidth);

            // Every column spurts twice. A column that shoots far ahead first
            // is weak later, so that the leading fingers keep changing.
            double strength = random.nextDouble();
            double impact = 0.12 * maxLength * strength;
            Spurt first = createSpurt(random, maxLength * strength * strength, 0.05, 0.3);
            Spurt second = createSpurt(random, maxLength * (1 - strength) * (1 - strength), 0.4, 0.65);

            result[i] = new Finger(angle + span / 2, halfWidth, impact, first, second);
            angle += span;
        }

        Spurt none = new Spurt(0, 1, 0);
        for (int i = 0; i < tongues; i++) {
            // the golden angle (2.4 radians) keeps successive tongues far apart
            double direction = angle + 2.4 * i + random.nextDouble(-0.3, 0.3);
            double start = 0.02 + RADIAL_TONGUE_INTERVAL * i;
            double length = RADIAL_TONGUE_LENGTH * coreRadius(start + RADIAL_TONGUE_DURATION);
            Spurt tongue = new Spurt(start, RADIAL_TONGUE_DURATION, length);
            result[count + i] = new Finger(direction, RADIAL_TONGUE_HALF_WIDTH, 0, tongue, none);
        }
        return result;
    }

    private static Spurt createSpurt(Random random, double relativeLength,
                                     double minStart, double maxStart) {
        double start = random.nextDouble(minStart, maxStart);
        double duration = random.nextDouble(0.2, 0.3);
        return new Spurt(start, duration, relativeLength * coreRadius(start + duration));
    }

    private float columnFraction(int index, float progress, float progressSq) {
        return offsets[index] + progress * speeds[index] + progressSq * accels[index];
    }

    private float columnY(int index, float progress, float progressSq, int height) {
        return height * columnFraction(index, progress, progressSq);
    }

    @Override
    public float getStrokeWidth(float progress, Dimension size) {
        return strokeWidth;
    }

    /**
     * Sets the outline stroke width. Values {@code <= 0} disable the outline.
     */
    public void setStrokeWidth(int strokeWidth) {
        this.strokeWidth = strokeWidth;
    }

    /**
     * Returns the transition mode ({@link #VERTICAL} or {@link #RADIAL}).
     */
    public int getMode() {
        return mode;
    }

    /**
     * Sets the center point for {@link #RADIAL} mode in normalized coordinates
     * relative to the frame size (default is {@code (0.5, 0.5)}).
     */
    public void setCenter(float relX, float relY) {
        this.centerX = relX;
        this.centerY = relY;
    }

    /**
     * Sets whether {@link #RADIAL} mode shrinks inward ({@code true}) instead of
     * expanding outward ({@code false}, the default).
     */
    public void setInward(boolean inward) {
        this.inward = inward;
    }

    /**
     * Returns {@code true} if {@link #RADIAL} mode shrinks inward.
     */
    public boolean isInward() {
        return inward;
    }

    @Override
    public String toString() {
        return (mode == RADIAL)
            ? "Goo Radial (" + offsets.length + ")"
            : "Goo (" + offsets.length + ")";
    }

    /**
     * The motion of one finger or tongue of the radial splat.
     *
     * @param impact the length of the finger created by the impact
     */
    private record Finger(double angle, double halfWidth,
                          double impact, Spurt first, Spurt second) {
        double length(double progress) {
            return impact * burst(progress) + first.length(progress) + second.length(progress);
        }
    }

    /**
     * A sudden but smooth extension of a finger.
     */
    private record Spurt(double start, double duration, double fullLength) {
        double length(double progress) {
            return fullLength * smoothStep((progress - start) / duration);
        }
    }

    /**
     * A smooth random function of the angle, with values between -1 and 1.
     */
    private record Wave(double phase2, double phase3, double phase5) {
        static Wave random(Random random) {
            return new Wave(random.nextDouble(2 * Math.PI),
                random.nextDouble(2 * Math.PI),
                random.nextDouble(2 * Math.PI));
        }

        double at(double angle) {
            return 0.4 * Math.sin(2 * angle + phase2)
                + 0.35 * Math.sin(3 * angle + phase3)
                + 0.25 * Math.sin(5 * angle + phase5);
        }
    }
}
