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

import pixelitor.ThreadPool;

import java.util.concurrent.Future;

/**
 * A filter which produces an "oil-painting" effect.
 * <p>
 * Each visible pixel is replaced by the average color of the most
 * frequent intensity level within the surrounding rectangle of size
 * (2 * radiusX + 1) x (2 * radiusY + 1), clipped at the image edges.
 * Fully transparent pixels are ignored, and ties go to the darkest level.
 * <p>
 * The original JH Labs implementation had three R,G,B histograms,
 * but this led to strange artifacts. The current implementation follows
 * http://supercomputingblog.com/graphics/oil-painting-algorithm/
 * to use only one intensity-histogram.
 */
public class OilFilter extends WholeImageFilter {
    private final int radiusX;
    private final int radiusY;
    private final int numLevels;

    /**
     * Constructs an OilFilter with the specified parameters.
     *
     * @param filterName the name of the filter
     * @param radiusX    the horizontal radius of the brush in pixels
     * @param radiusY    the vertical radius of the brush in pixels
     * @param numLevels  the number of intensity levels in the histogram;
     *                   1 results in a box blur, high values group only pixels
     *                   of very similar brightness, and values above 256
     *                   make no further difference
     */
    public OilFilter(String filterName, int radiusX, int radiusY, int numLevels) {
        super(filterName);

        assert radiusX >= 0 && radiusY >= 0;
        assert numLevels > 0;

        this.radiusX = radiusX;
        this.radiusY = radiusY;
        this.numLevels = numLevels;
    }

    @Override
    protected int[] filterPixels(int width, int height, int[] inPixels) {
        int[] outPixels = new int[width * height];

        // precomputed because the sliding windows visit each pixel many times
        short[] bins = new short[inPixels.length];
        for (int i = 0; i < inPixels.length; i++) {
            bins[i] = (short) (ImageMath.calcLumaInt(inPixels[i]) * numLevels / 256);
        }

        pt = createProgressTracker(height);
        Future<?>[] rowFutures = new Future<?>[height];
        for (int y = 0; y < height; y++) {
            int row = y;
            rowFutures[y] = ThreadPool.submit(
                () -> filterRow(width, height, inPixels, outPixels, row, bins));
        }
        ThreadPool.waitFor(rowFutures, pt);
        finishProgressTracker();

        return outPixels;
    }

    // Looks at all the visible pixels in the neighborhood and finds the
    // most common brightness value. Then sets the current pixel
    // to the average color of pixels that have that brightness.
    private void filterRow(int width, int height, int[] inPixels, int[] outPixels, int y, short[] bins) {
        int yMin = Math.max(0, y - radiusY);
        int yMax = Math.min(height - 1, y + radiusY);
        var window = new BrushWindow(inPixels, bins, width, yMin, yMax, numLevels);

        // preload all but the rightmost column of the first window
        for (int x = 0; x < Math.min(radiusX, width); x++) {
            window.addColumn(x);
        }

        int rowOffset = y * width;
        for (int x = 0; x < width; x++) {
            int entering = x + radiusX;
            if (entering < width) {
                window.addColumn(entering);
            }
            int leaving = x - radiusX - 1;
            if (leaving >= 0) {
                window.removeColumn(leaving);
            }

            int pixelIndex = rowOffset + x;
            int alpha = inPixels[pixelIndex] & 0xFF_00_00_00;
            if (alpha != 0) {
                outPixels[pixelIndex] = alpha | window.dominantColor();
            }
        }
    }

    private static final class BrushWindow {
        private final int[] inPixels;
        private final short[] bins;
        private final int width;
        private final int yMin;
        private final int yMax;

        // how many pixels of each intensity level are in the window
        private final int[] counts;
        // sum of R, G, B values for each intensity bin
        private final int[] redSums;
        private final int[] greenSums;
        private final int[] blueSums;

        BrushWindow(int[] inPixels, short[] bins, int width, int yMin, int yMax, int levels) {
            this.inPixels = inPixels;
            this.bins = bins;
            this.width = width;
            this.yMin = yMin;
            this.yMax = yMax;
            this.counts = new int[levels];
            this.redSums = new int[levels];
            this.greenSums = new int[levels];
            this.blueSums = new int[levels];
        }

        void addColumn(int x) {
            updateColumn(x, 1);
        }

        void removeColumn(int x) {
            updateColumn(x, -1);
        }

        // delta is 1 to add a column, -1 to remove it
        void updateColumn(int x, int delta) {
            int index = yMin * width + x;
            for (int y = yMin; y <= yMax; y++, index += width) {
                int rgb = inPixels[index];
                if ((rgb >>> 24) == 0) {
                    continue;
                }
                int bin = bins[index];
                counts[bin] += delta;
                redSums[bin] += delta * ((rgb >> 16) & 0xFF);
                greenSums[bin] += delta * ((rgb >> 8) & 0xFF);
                blueSums[bin] += delta * (rgb & 0xFF);
            }
        }

        int dominantColor() {
            int dominantBin = 0;
            int dominantCount = 0;
            for (int i = 0; i < counts.length; i++) {
                if (counts[i] > dominantCount) {
                    dominantCount = counts[i];
                    dominantBin = i;
                }
            }

            // the window always contains at least the (visible) current pixel
            assert dominantCount > 0;

            int half = dominantCount / 2; // for rounding to the nearest value
            int r = (redSums[dominantBin] + half) / dominantCount;
            int g = (greenSums[dominantBin] + half) / dominantCount;
            int b = (blueSums[dominantBin] + half) / dominantCount;

            return (r << 16) | (g << 8) | b;
        }
    }
}
