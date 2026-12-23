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

/**
 * Detects edges using a pair of 3x3 gradient kernels, either per RGB
 * channel or on luma only. Alpha is preserved, and pixels beyond the
 * border repeat the nearest edge pixel.
 */
public class EdgeFilter extends WholeImageFilter {
    private static final float SQRT_2 = (float) ImageMath.SQRT_2;

    // "H" kernels detect horizontal edges (they measure the vertical gradient),
    // "V" kernels detect vertical edges. Roberts is the exception: its
    // kernels measure the two diagonal gradients.

    // Roberts cross edge detection matrices
    // https://en.wikipedia.org/wiki/Roberts_cross
    public static final float[] ROBERTS_V = {
        0, -1, 0,
        1, 0, 0,
        0, 0, 0,
    };
    public static final float[] ROBERTS_H = {
        -1, 0, 0,
        0, 1, 0,
        0, 0, 0,
    };

    // Prewitt vertical and horizontal edge detection matrices
    // https://en.wikipedia.org/wiki/Prewitt_operator
    public static final float[] PREWITT_V = {
        -1, 0, 1,
        -1, 0, 1,
        -1, 0, 1,
    };
    public static final float[] PREWITT_H = {
        -1, -1, -1,
        0, 0, 0,
        1, 1, 1,
    };

    // Sobel vertical and horizontal edge detection matrices
    // https://en.wikipedia.org/wiki/Sobel_operator
    public static final float[] SOBEL_V = {
        -1, 0, 1,
        -2, 0, 2,
        -1, 0, 1,
    };
    public static final float[] SOBEL_H = {
        -1, -2, -1,
        0, 0, 0,
        1, 2, 1,
    };

    // Frei-Chen vertical and horizontal edge detection matrices
    public static final float[] FREI_CHEN_V = {
        -1, 0, 1,
        -SQRT_2, 0, SQRT_2,
        -1, 0, 1,
    };
    public static final float[] FREI_CHEN_H = {
        -1, -SQRT_2, -1,
        0, 0, 0,
        1, SQRT_2, 1,
    };

    /**
     * Empirical divisor applied to the raw gradient magnitude before
     * it's clamped to 0..255. Increasing it darkens/thins detected
     * edges; decreasing it brightens them and causes more clipping at 255.
     */
    private static final double MAGNITUDE_DIVISOR = 1.8;

    public static final int CHANNEL_RGB = 0;
    public static final int CHANNEL_LUMINANCE = 1;

    private final int channel;
    private final float[] hEdgeMatrix;
    private final float[] vEdgeMatrix;

    /**
     * Constructs a new EdgeFilter.
     *
     * @param filterName  the name of the filter
     * @param channel     the color channel(s) to process
     * @param hEdgeMatrix the 3x3 convolution matrix for horizontal edge detection
     * @param vEdgeMatrix the 3x3 convolution matrix for vertical edge detection
     */
    public EdgeFilter(String filterName, int channel, float[] hEdgeMatrix, float[] vEdgeMatrix) {
        super(filterName);

        assert channel == CHANNEL_RGB || channel == CHANNEL_LUMINANCE;
        assert hEdgeMatrix.length == 9 && vEdgeMatrix.length == 9;

        this.channel = channel;
        this.hEdgeMatrix = hEdgeMatrix;
        this.vEdgeMatrix = vEdgeMatrix;
    }

    @Override
    protected int[] filterPixels(int width, int height, int[] inPixels) {
        pt = createProgressTracker(height);

        int[] outPixels = switch (channel) {
            case CHANNEL_LUMINANCE -> findEdgesLuma(width, height, inPixels);
            case CHANNEL_RGB -> findEdgesRGB(width, height, inPixels);
            default -> throw new IllegalStateException("channel = " + channel);
        };

        finishProgressTracker();
        return outPixels;
    }

    private int[] findEdgesLuma(int width, int height, int[] inPixels) {
        int[] outPixels = new int[width * height];
        int index = 0;

        // pre-process to get luma values
        float[] luma = ImageMath.calcLuma(inPixels);
        int[] neighborIndices = new int[9];

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                findClampedNeighborIndices(x, y, width, height, neighborIndices);

                float sumH = 0, sumV = 0;
                for (int m = 0; m < 9; m++) {
                    float pixelLuma = luma[neighborIndices[m]];
                    sumH += hEdgeMatrix[m] * pixelLuma;
                    sumV += vEdgeMatrix[m] * pixelLuma;
                }

                int gray = edgeIntensity(sumH, sumV);
                int a = inPixels[index] & 0xFF_00_00_00;
                outPixels[index++] = a | (gray << 16) | (gray << 8) | gray;
            }
            pt.unitDone();
        }
        return outPixels;
    }

    private int[] findEdgesRGB(int width, int height, int[] inPixels) {
        int[] outPixels = new int[width * height];
        int index = 0;
        int[] neighborIndices = new int[9];

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                findClampedNeighborIndices(x, y, width, height, neighborIndices);

                float rh = 0, gh = 0, bh = 0;
                float rv = 0, gv = 0, bv = 0;
                int a = inPixels[index] & 0xFF_00_00_00;

                for (int m = 0; m < 9; m++) {
                    float h = hEdgeMatrix[m];
                    float v = vEdgeMatrix[m];

                    int rgb = inPixels[neighborIndices[m]];

                    int r = (rgb & 0xFF_00_00) >> 16;
                    int g = (rgb & 0x00_FF_00) >> 8;
                    int b = rgb & 0x00_00_FF;

                    rh += h * r;
                    gh += h * g;
                    bh += h * b;
                    rv += v * r;
                    gv += v * g;
                    bv += v * b;
                }

                int r = edgeIntensity(rh, rv);
                int g = edgeIntensity(gh, gv);
                int b = edgeIntensity(bh, bv);

                outPixels[index++] = a | (r << 16) | (g << 8) | b;
            }
            pt.unitDone();
        }
        return outPixels;
    }

    private static int edgeIntensity(float h, float v) {
        return ImageMath.clamp((int) (ImageMath.hypot(h, v) / MAGNITUDE_DIVISOR));
    }

    /**
     * Fills {@code neighborIndices} (length 9) with the flat pixel
     * indices of the 3x3 neighborhood centered on (x, y), row-major,
     * clamping out-of-bounds coordinates to the nearest edge pixel.
     */
    private static void findClampedNeighborIndices(int x, int y, int width, int height, int[] neighborIndices) {
        int matrixIndex = 0;
        for (int dy = -1; dy <= 1; dy++) {
            int iy = Math.clamp(y + dy, 0, height - 1);
            int rowOffset = iy * width;
            for (int dx = -1; dx <= 1; dx++) {
                int ix = Math.clamp(x + dx, 0, width - 1);
                neighborIndices[matrixIndex++] = rowOffset + ix;
            }
        }
    }
}
