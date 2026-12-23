/*
Copyright 2006 Jerry Huxtable

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

   http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
*/

package com.jhlabs.image;

import net.jafama.FastMath;

import java.awt.image.BufferedImage;
import java.util.random.RandomGenerator;

import static com.jhlabs.image.ImageMath.clamp;

/**
 * A filter which produces a texture simulating brushed metal.
 */
public class BrushedMetalFilter extends AbstractBufferedImageOp {
    private static final double ANGLE_EPSILON = 1e-6;

    private final int radius;
    private final float noiseScale;
    private final int color;
    private final float shine;
    private final float angle;
    private final RandomGenerator rng;

    /**
     * Constructs a {@link BrushedMetalFilter}.
     *
     * @param filterName the name of the filter
     * @param color      the ARGB color of the metal
     * @param radius     the radius of the blur in the brushing direction (must be non-negative)
     * @param amount     the amount of texture/noise to add (in the range [0, 1])
     * @param shine      the amount of shine to add (in the range [0, 1])
     * @param angle      the brush direction in radians
     * @param rng        the random number generator
     */
    public BrushedMetalFilter(String filterName, int color, int radius, float amount, float shine, float angle, RandomGenerator rng) {
        super(filterName);

        assert radius >= 0 : "radius must be non-negative, got: " + radius;
        assert Float.isFinite(angle) : "angle must be finite, got: " + angle;
        assert rng != null;

        this.color = color;
        this.radius = radius;
        this.noiseScale = 255 * amount;
        this.shine = shine;
        this.angle = angle;
        this.rng = rng;
    }

    @Override
    public BufferedImage filter(BufferedImage src, BufferedImage dst) {
        int width = src.getWidth();
        int height = src.getHeight();

        pt = createProgressTracker(height);

        if (dst == null) {
            dst = createCompatibleDestImage(src, null);
        }

        int a = color & 0xFF_00_00_00;
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;
        boolean isGrayscale = (r == g && g == b);

        // horizontal brushing is statistically identical for any multiple of π
        double normalizedAngle = Math.IEEEremainder(angle, Math.PI);

        return Math.abs(normalizedAngle) < ANGLE_EPSILON
            ? horizontalBrushing(dst, width, height, r, g, b, a, isGrayscale)
            : arbitraryAngleBrushing(dst, width, height, r, g, b, a, isGrayscale);
    }

    /**
     * Fast path for horizontal brushing (angle is a multiple of PI).
     */
    private BufferedImage horizontalBrushing(BufferedImage dst, int width, int height,
                                             int r, int g, int b, int a, boolean isGrayscale) {
        int[] inRow = new int[width];
        int[] outRow = radius != 0 ? new int[width] : null;
        int[] shineOffsets = createShineOffsets(width);

        int[] row = null;
        for (int y = 0; y < height; y++) {
            if (noiseScale != 0.0f || row == null) {
                row = generateRow(inRow, outRow, width, r, g, b, a, shineOffsets, isGrayscale);
            }
            setRGB(dst, 0, y, width, 1, row);
            pt.unitDone();
        }

        finishProgressTracker();
        return dst;
    }

    /**
     * Arbitrary angle brushing: generate and 1D-blur rows in rotated coordinate space,
     * then bilinearly resample back into the destination image.
     */
    private BufferedImage arbitraryAngleBrushing(BufferedImage dst, int width, int height,
                                                 int r, int g, int b, int a, boolean isGrayscale) {
        double cos = FastMath.cos(angle);
        double sin = FastMath.sin(angle);

        double absCos = Math.abs(cos);
        double absSin = Math.abs(sin);

        // dimensions of the rotated intermediate buffer covering the destination image
        int wRot = Math.max(1, (int) Math.ceil(width * absCos + height * absSin));
        int hRot = Math.max(1, (int) Math.ceil(width * absSin + height * absCos));

        int[] rotatedPixels = new int[wRot * hRot];
        int[] inRow = new int[wRot];
        int[] outRow = radius != 0 ? new int[wRot] : null;
        int[] shineOffsets = createShineOffsets(wRot);

        int[] row = null;
        for (int v = 0; v < hRot; v++) {
            if (noiseScale != 0.0f || row == null) {
                row = generateRow(inRow, outRow, wRot, r, g, b, a, shineOffsets, isGrayscale);
            }
            System.arraycopy(row, 0, rotatedPixels, v * wRot, wRot);
        }

        // resample the rotated buffer into the destination image using bilinear interpolation
        double cx = width / 2.0;
        double cy = height / 2.0;
        double cu = wRot / 2.0;
        double cv = hRot / 2.0;

        int maxU = wRot - 1;
        int maxV = hRot - 1;

        double dx0 = 0.5 - cx;
        double baseU = dx0 * cos + cu - 0.5;
        double baseV = -dx0 * sin + cv - 0.5;

        int[] dstRow = new int[width];

        for (int y = 0; y < height; y++) {
            double dy = y - cy + 0.5;
            double u = baseU + dy * sin;
            double v = baseV + dy * cos;

            for (int x = 0; x < width; x++) {
                double clampedU = clamp(u, 0, maxU);
                double clampedV = clamp(v, 0, maxV);

                int x0 = (int) clampedU;
                int y0 = (int) clampedV;
                int x1 = Math.min(x0 + 1, maxU);
                int y1 = Math.min(y0 + 1, maxV);

                float fx = (float) (clampedU - x0);
                float fy = (float) (clampedV - y0);

                int row0 = y0 * wRot;
                int row1 = y1 * wRot;

                int p00 = rotatedPixels[row0 + x0];
                int p10 = rotatedPixels[row0 + x1];
                int p01 = rotatedPixels[row1 + x0];
                int p11 = rotatedPixels[row1 + x1];

                dstRow[x] = isGrayscale
                    ? interpolateGrayscale(fx, fy, p00, p10, p01, p11, a)
                    : interpolateRgb(fx, fy, p00, p10, p01, p11, a);

                u += cos;
                v -= sin;
            }
            setRGB(dst, 0, y, width, 1, dstRow);
            pt.unitDone();
        }

        finishProgressTracker();
        return dst;
    }

    /**
     * Generates a single noisy row and applies a 1D wrap-around box blur if {@code radius != 0}.
     */
    private int[] generateRow(int[] inRow, int[] outRow, int width,
                              int r, int g, int b, int a,
                              int[] shineOffsets, boolean isGrayscale) {
        fillNoiseRow(inRow, width, r, g, b, a, shineOffsets, isGrayscale);
        if (radius != 0) {
            if (isGrayscale) {
                blurGrayscale(inRow, outRow, width, radius, a);
            } else {
                blur(inRow, outRow, width, radius, a);
            }
            return outRow;
        }
        return inRow;
    }

    private void fillNoiseRow(int[] row, int width, int r, int g, int b, int a,
                              int[] shineOffsets, boolean isGrayscale) {
        if (isGrayscale) {
            for (int x = 0; x < width; x++) {
                int s = shineOffsets != null ? shineOffsets[x] : 0;
                int n = noiseScale != 0.0f ? (int) ((2 * rng.nextFloat() - 1) * noiseScale) : 0;
                int v = clamp(r + s + n);
                row[x] = a | (v << 16) | (v << 8) | v;
            }
        } else {
            for (int x = 0; x < width; x++) {
                int s = shineOffsets != null ? shineOffsets[x] : 0;
                int n = noiseScale != 0.0f ? (int) ((2 * rng.nextFloat() - 1) * noiseScale) : 0;
                int delta = s + n;
                row[x] = a | (clamp(r + delta) << 16) | (clamp(g + delta) << 8) | clamp(b + delta);
            }
        }
    }

    /**
     * Precomputes the symmetric sinusoidal shine brightness offsets along the brushing direction.
     * Returns {@code null} when shine is zero.
     */
    private int[] createShineOffsets(int length) {
        if (shine == 0.0f) {
            return null;
        }
        int[] offsets = new int[length];
        double shineScale = 255.0 * shine;
        double piOverLength = Math.PI / length;
        int half = length / 2;
        for (int i = 1; i <= half; i++) {
            int offset = (int) (shineScale * FastMath.sin(i * piOverLength));
            offsets[i] = offset;
            offsets[length - i] = offset;
        }
        return offsets;
    }

    private static int interpolateGrayscale(float fx, float fy, int p00, int p10, int p01, int p11, int alpha) {
        int v = (int) ImageMath.bilerp(fx, fy, p00 & 0xFF, p10 & 0xFF, p01 & 0xFF, p11 & 0xFF);
        return alpha | (v << 16) | (v << 8) | v;
    }

    private static int interpolateRgb(float fx, float fy, int p00, int p10, int p01, int p11, int alpha) {
        int r = (int) ImageMath.bilerp(fx, fy, (p00 >> 16) & 0xFF, (p10 >> 16) & 0xFF, (p01 >> 16) & 0xFF, (p11 >> 16) & 0xFF);
        int g = (int) ImageMath.bilerp(fx, fy, (p00 >> 8) & 0xFF, (p10 >> 8) & 0xFF, (p01 >> 8) & 0xFF, (p11 >> 8) & 0xFF);
        int b = (int) ImageMath.bilerp(fx, fy, p00 & 0xFF, p10 & 0xFF, p01 & 0xFF, p11 & 0xFF);
        return alpha | (r << 16) | (g << 8) | b;
    }

    /**
     * Applies a 1D horizontal wrap-around box blur to a row of opaque ARGB pixels.
     */
    public static void blur(int[] in, int[] out, int width, int radius) {
        blur(in, out, width, radius, 0xFF_00_00_00);
    }

    private static void blur(int[] in, int[] out, int width, int radius, int alpha) {
        assert radius >= 0 : "radius must be non-negative, got: " + radius;
        if (radius == 0 || width <= 1) {
            System.arraycopy(in, 0, out, 0, width);
            return;
        }

        int windowSize = 2 * radius + 1;
        int fullCycles = windowSize / width;
        int remainder = windowSize % width;

        int sumR = 0;
        int sumG = 0;
        int sumB = 0;

        if (fullCycles > 0) {
            for (int i = 0; i < width; i++) {
                int rgb = in[i];
                sumR += (rgb >> 16) & 0xFF;
                sumG += (rgb >> 8) & 0xFF;
                sumB += rgb & 0xFF;
            }
            sumR *= fullCycles;
            sumG *= fullCycles;
            sumB *= fullCycles;
        }

        int idx = Math.floorMod(-radius, width);
        for (int i = 0; i < remainder; i++) {
            int rgb = in[idx];
            sumR += (rgb >> 16) & 0xFF;
            sumG += (rgb >> 8) & 0xFF;
            sumB += rgb & 0xFF;
            if (++idx == width) {
                idx = 0;
            }
        }

        int addIdx = Math.floorMod(radius + 1, width);
        int removeIdx = Math.floorMod(-radius, width);

        for (int x = 0; x < width; x++) {
            out[x] = alpha | ((sumR / windowSize) << 16) | ((sumG / windowSize) << 8) | (sumB / windowSize);

            int rgbAdd = in[addIdx];
            int rgbRemove = in[removeIdx];

            sumR += ((rgbAdd & 0xFF_00_00) - (rgbRemove & 0xFF_00_00)) >> 16;
            sumG += ((rgbAdd & 0xFF_00) - (rgbRemove & 0xFF_00)) >> 8;
            sumB += (rgbAdd & 0xFF) - (rgbRemove & 0xFF);

            if (++addIdx == width) {
                addIdx = 0;
            }
            if (++removeIdx == width) {
                removeIdx = 0;
            }
        }
    }

    private static void blurGrayscale(int[] in, int[] out, int width, int radius, int alpha) {
        assert radius >= 0 : "radius must be non-negative, got: " + radius;
        if (radius == 0 || width <= 1) {
            System.arraycopy(in, 0, out, 0, width);
            return;
        }

        int windowSize = 2 * radius + 1;
        int fullCycles = windowSize / width;
        int remainder = windowSize % width;

        int sum = 0;

        if (fullCycles > 0) {
            for (int i = 0; i < width; i++) {
                sum += in[i] & 0xFF;
            }
            sum *= fullCycles;
        }

        int idx = Math.floorMod(-radius, width);
        for (int i = 0; i < remainder; i++) {
            sum += in[idx] & 0xFF;
            if (++idx == width) {
                idx = 0;
            }
        }

        int addIdx = Math.floorMod(radius + 1, width);
        int removeIdx = Math.floorMod(-radius, width);

        for (int x = 0; x < width; x++) {
            int avg = sum / windowSize;
            out[x] = alpha | (avg << 16) | (avg << 8) | avg;

            sum += (in[addIdx] & 0xFF) - (in[removeIdx] & 0xFF);

            if (++addIdx == width) {
                addIdx = 0;
            }
            if (++removeIdx == width) {
                removeIdx = 0;
            }
        }
    }
}
