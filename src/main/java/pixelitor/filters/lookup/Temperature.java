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

package pixelitor.filters.lookup;

import com.jhlabs.image.ImageMath;
import com.jhlabs.image.PointFilter;
import pixelitor.colors.ColorSpaces;
import pixelitor.filters.ParametrizedFilter;
import pixelitor.filters.gui.BooleanParam;
import pixelitor.filters.gui.EnumParam;
import pixelitor.filters.gui.RangeWithColorsParam;
import pixelitor.filters.util.ColorSpace;
import pixelitor.utils.ImageUtils;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.Serial;

import static java.awt.Color.GREEN;
import static java.awt.Color.MAGENTA;

/**
 * The "Temperature" filter.
 * <p>
 * The temperature is the assumed color temperature of the light in the
 * original image, which gets corrected to the neutral 6500 K. Therefore,
 * higher values make the image warmer, and lower values make it cooler.
 * Positive tint values shift towards magenta, negative ones towards green.
 */
public class Temperature extends ParametrizedFilter {
    @Serial
    private static final long serialVersionUID = 1L;

    public static final String NAME = "Temperature";

    private static final Color COOL_COLOR = new Color(64, 128, 240);
    private static final Color WARM_COLOR = new Color(255, 160, 0);

    // blue would be negative at about 1900 K and below
    private static final int MIN_KELVIN = 2000;
    private static final int NEUTRAL_KELVIN = 6500;
    private static final int MAX_KELVIN = 12000;

    // the change of the green channel (in stops) at the maximal tint
    private static final double MAX_TINT_STOPS = 1.5;

    private final EnumParam<ColorSpace> colorSpace = ColorSpace.asParam();
    private final EnumParam<TonalRange> affect = new EnumParam<>("Affect", TonalRange.class);
    private final RangeWithColorsParam temperature = new RangeWithColorsParam(COOL_COLOR, WARM_COLOR,
        "Temperature (K)", MIN_KELVIN, NEUTRAL_KELVIN, MAX_KELVIN);
    private final RangeWithColorsParam tint = new RangeWithColorsParam(GREEN, MAGENTA,
        "Tint", -100, 0, 100);
    private final BooleanParam preserveLuminosity = new BooleanParam("Preserve Luminosity", true);

    public Temperature() {
        super(true);

        temperature.setPresetKey("Temperature");
        temperature.withTicks(4000, 1000);

        initParams(
            colorSpace,
            affect,
            temperature,
            tint,
            preserveLuminosity
        );
    }

    @Override
    public BufferedImage transform(BufferedImage src, BufferedImage dest) {
        assert dest == null;

        double kelvin = temperature.getValueAsDouble();
        double tintValue = tint.getValueAsDouble();

        if (kelvin == NEUTRAL_KELVIN && tintValue == 0) { // no change
            return ImageUtils.copyImage(src);
        }

        Gains gains = calcGains(kelvin, tintValue / 100.0);
        boolean preserve = preserveLuminosity.isChecked();
        TonalRange tonalRange = affect.getValue();
        boolean premultiplied = src.isAlphaPremultiplied();

        PointFilter filter = switch (colorSpace.getSelected()) {
            case SRGB -> new SrgbFilter(
                preserve ? gains.withUnitLuminance() : gains, tonalRange, premultiplied);
            case OKLAB -> new OklabFilter(gains, tonalRange, preserve, premultiplied);
        };
        return filter.filter(src, null);
    }

    @Override
    protected boolean createDefaultDestImg() {
        return false;
    }

    @Override
    public boolean supportsGray() {
        return false;
    }

    /**
     * Linear RGB channel multipliers.
     */
    private record Gains(double r, double g, double b) {
        /**
         * Normalizes the gains so that grays keep their luminance (unless a channel clips).
         */
        Gains withUnitLuminance() {
            double y = ImageMath.calcLuminance(r, g, b);
            return new Gains(r / y, g / y, b / y);
        }
    }

    /**
     * Calculates the linear RGB multipliers corresponding to the given settings.
     */
    private static Gains calcGains(double kelvin, double tint) {
        double[] neutral = blackbodyToLinearRgb(NEUTRAL_KELVIN);
        double[] light = blackbodyToLinearRgb(kelvin);

        double greenRatio = neutral[1] / light[1]; // temperature leaves green unchanged

        return new Gains(
            neutral[0] / light[0] / greenRatio,
            Math.pow(2.0, -MAX_TINT_STOPS * tint),
            neutral[2] / light[2] / greenRatio);
    }

    /**
     * Returns the color of a black body radiator in linear sRGB (with Y = 1),
     * using the cubic spline approximation of the Planckian locus by
     * Kim et al. (valid between 1667 K and 25000 K).
     */
    private static double[] blackbodyToLinearRgb(double t) {
        double t2 = t * t;
        double t3 = t2 * t;

        // CIE 1931 chromaticity coordinates
        double x = (t <= 4000)
            ? -0.2661239e9 / t3 - 0.2343589e6 / t2 + 0.8776956e3 / t + 0.179910
            : -3.0258469e9 / t3 + 2.1070379e6 / t2 + 0.2226347e3 / t + 0.240390;

        double x2 = x * x;
        double x3 = x2 * x;

        double y;
        if (t <= 2222) {
            y = -1.1063814 * x3 - 1.34811020 * x2 + 2.18555832 * x - 0.20219683;
        } else if (t <= 4000) {
            y = -0.9549476 * x3 - 1.37418593 * x2 + 2.09137015 * x - 0.16748867;
        } else {
            y = 3.0817580 * x3 - 5.87338670 * x2 + 3.75112997 * x - 0.37001483;
        }

        double bigX = x / y;
        double bigZ = (1.0 - x - y) / y;

        return new double[]{
            3.2404542 * bigX - 1.5371385 - 0.4985314 * bigZ,
            -0.9692660 * bigX + 1.8760108 + 0.0415560 * bigZ,
            0.0556434 * bigX - 0.2040259 + 1.0572252 * bigZ
        };
    }

    /**
     * Base class that takes care of the alpha channel: the subclasses
     * only have to adjust unpremultiplied colors.
     */
    private abstract static class AlphaPreservingFilter extends PointFilter {
        private final boolean premultiplied;

        AlphaPreservingFilter(boolean premultiplied) {
            super(NAME);
            this.premultiplied = premultiplied;
        }

        @Override
        public int processPixel(int x, int y, int rgb) {
            int a = rgb >>> 24;

            if (!premultiplied || a == 255) {
                return (rgb & 0xFF_00_00_00) | (adjust(rgb) & 0x00_FF_FF_FF);
            }
            if (a == 0) {
                return 0;
            }

            int adjusted = adjust(ImageMath.unpremultiply(rgb));
            return ImageMath.premultiply((rgb & 0xFF_00_00_00) | (adjusted & 0x00_FF_FF_FF));
        }

        /**
         * Returns the adjusted color. The alpha bits are ignored.
         */
        protected abstract int adjust(int rgb);
    }

    /**
     * The faster mode: everything is precalculated into lookup tables, which
     * are indexed by the pixel's luminance and by the channel value.
     */
    private static class SrgbFilter extends AlphaPreservingFilter {
        private final byte[] redLut = new byte[256 * 256];
        private final byte[] greenLut = new byte[256 * 256];
        private final byte[] blueLut = new byte[256 * 256];

        SrgbFilter(Gains gains, TonalRange tonalRange, boolean premultiplied) {
            super(premultiplied);

            for (int luma = 0; luma < 256; luma++) {
                float weight = tonalRange.weight(luma / 255.0f);

                double rGain = 1.0 + weight * (gains.r() - 1.0);
                double gGain = 1.0 + weight * (gains.g() - 1.0);
                double bGain = 1.0 + weight * (gains.b() - 1.0);

                for (int value = 0; value < 256; value++) {
                    int index = (luma << 8) | value;
                    double linear = ColorSpaces.SRGB_TO_LINEAR_LUT[value];

                    redLut[index] = (byte) ColorSpaces.linearToSrgbInt(linear * rGain);
                    greenLut[index] = (byte) ColorSpaces.linearToSrgbInt(linear * gGain);
                    blueLut[index] = (byte) ColorSpaces.linearToSrgbInt(linear * bGain);
                }
            }
        }

        @Override
        protected int adjust(int rgb) {
            int r = (rgb >> 16) & 0xFF;
            int g = (rgb >> 8) & 0xFF;
            int b = rgb & 0xFF;

            // the offset of the table row belonging to this luminance
            int offset = ImageMath.calcLumaInt(r, g, b) << 8;

            return ((redLut[offset | r] & 0xFF) << 16)
                | ((greenLut[offset | g] & 0xFF) << 8)
                | (blueLut[offset | b] & 0xFF);
        }
    }

    /**
     * The better mode: shifts the a and b channels of Oklab. If luminosity
     * preservation is requested, it keeps the perceived lightness, except where
     * the result falls outside the sRGB gamut and gets clipped.
     */
    private static class OklabFilter extends AlphaPreservingFilter {
        private final float lScale;
        private final float aShift;
        private final float bShift;
        private final TonalRange tonalRange;

        OklabFilter(Gains gains, TonalRange tonalRange,
                    boolean preserveLuminosity, boolean premultiplied) {
            super(premultiplied);

            // where the gains would move the white point
            float[] white = ColorSpaces.linearRgbToOklab(gains.r(), gains.g(), gains.b());

            // if luminosity is preserved, rescale the whole white point to L = 1
            float norm = preserveLuminosity ? white[0] : 1.0f;
            lScale = white[0] / norm;
            aShift = white[1] / norm;
            bShift = white[2] / norm;
            this.tonalRange = tonalRange;
        }

        @Override
        protected int adjust(int rgb) {
            float[] oklab = ColorSpaces.srgbToOklab(rgb);
            float l = oklab[0];
            float weight = tonalRange.weight(ImageMath.calcLumaInt(rgb) / 255.0f); // the shifts below still use l

            // the shifts are proportional to the lightness, so black stays black
            return ColorSpaces.oklabToSrgb(
                l * (1.0f + weight * (lScale - 1.0f)),
                oklab[1] + weight * l * aShift,
                oklab[2] + weight * l * bShift);
        }
    }
}
