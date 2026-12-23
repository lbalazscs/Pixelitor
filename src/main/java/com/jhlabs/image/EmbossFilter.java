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

import pixelitor.utils.EnumChoice;

import java.util.Objects;

/**
 * Embosses an image by treating its luminance as a height map and applying
 * Lambertian (diffuse) shading from a configurable light direction,
 * optionally with a Blinn-Phong specular highlight on top (see {@link LightingMode}).
 */
public class EmbossFilter extends WholeImageFilter {
    /**
     * The surface finish of the embossed relief. The diffuse shading is the same in
     * all modes; the modes differ only in the white Blinn-Phong highlight that is
     * added on top of it. Each mode carries its own highlight parameters.
     */
    public enum LightingMode implements EnumChoice {
        /**
         * Diffuse shading only, without any specular highlight.
         */
        MATTE("Matte", 0.0, 1.0), // the shininess is unused, because there is no highlight

        /**
         * A small, sharp and bright highlight (polished metal / chrome).
         * The intensity covers the whole 8-bit range, so the core of the highlight is pure white.
         */
        METALLIC("Metallic", 255.0, 128.0),

        /**
         * A soft, fairly wide highlight (plastic / wet paint).
         */
        GLOSSY("Glossy", 192.0, 32.0);

        private final String displayName;
        // peak brightness of the specular highlight, on the same 0..255 scale as the shade
        private final double specularIntensity;

        // Blinn-Phong exponent: higher values => smaller, sharper highlights
        // (roughly: 32 = plastic / wet paint, 128+ = chrome)
        private final double shininess;

        // below this cos(N, H) the highlight is truncated to 0, so the expensive Math.pow can be skipped;
        // for MATTE this is +infinity, so highlight() always returns 0
        private final double minCos;

        LightingMode(String displayName, double specularIntensity, double shininess) {
            this.displayName = displayName;
            this.specularIntensity = specularIntensity;
            this.shininess = shininess;
            this.minCos = specularIntensity > 0.0
                ? Math.pow(1.0 / specularIntensity, 1.0 / shininess)
                : Double.POSITIVE_INFINITY;
        }

        /**
         * Returns the brightness (0..specularIntensity) of the Blinn-Phong highlight
         * for the given cosine of the angle between the surface normal and the half-vector.
         */
        int highlight(double cosNH) {
            if (cosNH < minCos) {
                return 0; // also covers negative cosines
            }
            return (int) (specularIntensity * Math.pow(cosNH, shininess));
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    // so that normalized vectors scale to [0, 255] without rounding
    // up to 256, guaranteeing that the calculated shade fits in 8 bits
    private static final float LIGHT_SCALE = 255.9f;

    // the light vector components based on azimuth and elevation
    private final double Lx;
    private final double Ly;

    private final double Nz2;  // normal Z squared
    private final double NzLz; // normal Z * light Z

    // the half-vector H = normalize(L + V) for the fixed view vector V = (0, 0, 1).
    // Unlike L, it is a unit vector, so that N.H / |N| is the cosine needed by Blinn-Phong.
    // (V has no X/Y components, so the orientation of the Y axis doesn't matter here.)
    private final double Hx;
    private final double Hy;
    private final double NzHz; // normal Z * half-vector Z

    private final boolean texture;
    private final LightingMode lightingMode;

    // the diffuse shading and specular highlight of flat areas,
    // where the surface normal is (0, 0, 1)
    private final int flatShade;
    private final int flatHighlight;

    /**
     * Constructs an EmbossFilter.
     *
     * @param filterName   the name of this filter
     * @param azimuth      direction in which the light travels, in radians, counterclockwise
     *                     (0 lights the image from the left, π/2 from below)
     * @param elevation    angle of the light source above the image plane, in radians
     * @param bumpHeight   controls the apparent depth of the embossed relief;
     *                     larger values produce a more pronounced effect
     * @param texture      if true, blend the shading with the original colors;
     *                     if false, produce a pure grayscale relief
     * @param lightingMode the surface finish; the highlight is white even in texture mode
     */
    public EmbossFilter(String filterName,
                        float azimuth,
                        float elevation,
                        float bumpHeight,
                        boolean texture,
                        LightingMode lightingMode) {
        super(filterName);

        Objects.requireNonNull(lightingMode, "lightingMode");

        // the UI ensures that bumpHeight can only have the values
        // of the exponential growth sequence 0.02 * 2^k, k = 0..14
        assert bumpHeight > 0.019 && bumpHeight < 328;
        assert elevation >= 0 && elevation <= ImageMath.PI_F / 2;

        // rotate by π so that azimuth 0 lights from the left, matching the UI arrow direction
        azimuth += ImageMath.PI_F;

        double cosElevation = Math.cos(elevation);
        double lx = Math.cos(azimuth) * cosElevation;
        double ly = Math.sin(azimuth) * cosElevation;
        double lz = Math.sin(elevation);
        this.Lx = lx * LIGHT_SCALE;
        this.Ly = ly * LIGHT_SCALE;
        this.flatShade = (int) (lz * LIGHT_SCALE);

        // larger bumpHeight => smaller normalZ => the gradient terms (normalX, normalY)
        // dominate the surface normal more strongly => a more pronounced 3D relief
        double Nz = 510.0 / bumpHeight;
        this.Nz2 = Nz * Nz;
        this.NzLz = Nz * lz * LIGHT_SCALE;

        // H = normalize(L + V) with V = (0, 0, 1). The length is never 0, because lz >= 0.
        double hLength = Math.sqrt(lx * lx + ly * ly + (lz + 1) * (lz + 1));
        double hz = (lz + 1) / hLength;
        this.Hx = lx / hLength;
        this.Hy = ly / hLength;
        this.NzHz = Nz * hz;

        this.texture = texture;
        this.lightingMode = lightingMode;

        // a flat surface has the normal (0, 0, 1), so N.H = Hz
        this.flatHighlight = lightingMode.highlight(hz);
    }

    /**
     * Builds the alpha-weighted luma height map from non-premultiplied ARGB pixels,
     * so transparent pixels have height 0 and their hidden RGB values don't affect neighbors.
     */
    private static int[] buildHeightMap(int[] inPixels) {
        int[] heightMap = new int[inPixels.length];
        for (int i = 0; i < inPixels.length; i++) {
            int argb = inPixels[i];
            int alpha = argb >>> 24;
            if (alpha == 0) {
                continue; // transparent = height 0
            }
            int luma = ImageMath.calcLumaInt(argb);
            if (alpha != 255) {
                // exact fast equivalent of (luma * alpha + 127) / 255 for luma, alpha in [0..255]
                int t = luma * alpha + 128;
                luma = (t + (t >> 8)) >> 8;
            }
            heightMap[i] = luma;
        }
        return heightMap;
    }

    @Override
    protected int[] filterPixels(int width, int height, int[] inPixels) {
        pt = createProgressTracker(height);

        // a bump map is derived from the alpha-weighted brightness values of the
        // input image, and represents the surface's height map
        int[] heightMap = buildHeightMap(inPixels);

        int[] outPixels = new int[width * height];
        for (int y = 0; y < height; y++) {
            int row = y * width;
            int above = Math.max(y - 1, 0) * width;
            int below = Math.min(y + 1, height - 1) * width;
            boolean atYBorder = y == 0 || y == height - 1;

            for (int x = 0; x < width; x++) {
                int left = Math.max(x - 1, 0);
                int right = Math.min(x + 1, width - 1);

                // surface normal gradient kernel (neighbor coordinates are clamped at image borders)
                int nx = heightMap[above + left] + heightMap[row + left] + heightMap[below + left]
                    - heightMap[above + right] - heightMap[row + right] - heightMap[below + right];
                int ny = heightMap[below + left] + heightMap[below + x] + heightMap[below + right]
                    - heightMap[above + left] - heightMap[above + x] - heightMap[above + right];

                // compensate for the one-sided differences caused by clamping at the borders
                if (x == 0 || x == width - 1) {
                    nx *= 2;
                }
                if (atYBorder) {
                    ny *= 2;
                }

                int i = row + x;
                outPixels[i] = shadePixel(inPixels[i], nx, ny);
            }
            pt.unitDone();
        }
        finishProgressTracker();

        return outPixels;
    }

    private int shadePixel(int rgb, int nx, int ny) {
        if (nx == 0 && ny == 0) { // flat area: skip the costly sqrt and pow
            return composePixel(rgb, flatShade, flatHighlight);
        }
        double nDotL = nx * Lx + ny * Ly + NzLz;
        if (nDotL < 0) { // facing away from the light: shadow and no specular reflection
            return composePixel(rgb, 0, 0);
        }
        double normN = Math.sqrt(nx * nx + ny * ny + Nz2);
        // Blinn-Phong: cos(N, H) = (N . H) / |N|
        double cosNH = (nx * Hx + ny * Hy + NzHz) / normN;
        return composePixel(rgb, (int) (nDotL / normN), lightingMode.highlight(cosNH));
    }

    private int composePixel(int rgb, int diffuse, int highlight) {
        int alpha = rgb & 0xFF_00_00_00;
        if (!texture) {
            int gray = Math.min(255, diffuse + highlight);
            return alpha | (gray * 0x01_01_01);
        }
        // the highlight is added after modulating the color, because a specular
        // reflection has the color of the light, not the color of the surface
        int r = litChannel((rgb >> 16) & 0xFF, diffuse, highlight);
        int g = litChannel((rgb >> 8) & 0xFF, diffuse, highlight);
        int b = litChannel(rgb & 0xFF, diffuse, highlight);
        return alpha | (r << 16) | (g << 8) | b;
    }

    private static int litChannel(int channel, int diffuse, int highlight) {
        return Math.min(255, (channel * diffuse + 127) / 255 + highlight);
    }
}
