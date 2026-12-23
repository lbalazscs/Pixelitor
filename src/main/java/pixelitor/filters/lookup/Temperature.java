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
    private static final long serialVersionUID = -6150384471029568213L;

    public static final String NAME = "Temperature";

    private static final Color COOL_COLOR = new Color(64, 128, 240);
    private static final Color WARM_COLOR = new Color(255, 160, 0);

    private static final int MIN_KELVIN = 2000;
    private static final int NEUTRAL_KELVIN = 6500;
    private static final int MAX_KELVIN = 12000;

    // the change of the green channel (in stops) at the maximal tint
    private static final double MAX_TINT_STOPS = 0.5;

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

        boolean preserve = preserveLuminosity.isChecked();
        double[] gains = calcGains(kelvin, tintValue / 100.0, preserve);
        boolean premultiplied = src.isAlphaPremultiplied();

        PointFilter filter = switch (colorSpace.getSelected()) {
            case SRGB -> new SrgbFilter(gains, affect.getValue(), premultiplied);
            case OKLAB -> new OklabFilter(gains, affect.getValue(), preserve, premultiplied);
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
     * Calculates the linear RGB multipliers corresponding to the given settings.
     */
    private static double[] calcGains(double kelvin, double tint, boolean preserveLuminosity) {
        double[] neutral = blackbodyToLinearRgb(NEUTRAL_KELVIN);
        double[] light = blackbodyToLinearRgb(kelvin);

        double r = neutral[0] / light[0];
        double g = neutral[1] / light[1];
        double b = neutral[2] / light[2];

        // the temperature shouldn't change the green channel
        r /= g;
        b /= g;
        g = Math.pow(2.0, -MAX_TINT_STOPS * tint);

        if (preserveLuminosity) {
            // normalize so that the luminance of grays doesn't change
            double luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b;
            r /= luminance;
            g /= luminance;
            b /= luminance;
        }

        return new double[]{r, g, b};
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

            int halfA = a >> 1;
            int r = Math.min(255, (((rgb >> 16) & 0xFF) * 255 + halfA) / a);
            int g = Math.min(255, (((rgb >> 8) & 0xFF) * 255 + halfA) / a);
            int b = Math.min(255, ((rgb & 0xFF) * 255 + halfA) / a);

            int result = adjust((r << 16) | (g << 8) | b);

            r = (((result >> 16) & 0xFF) * a + 127) / 255;
            g = (((result >> 8) & 0xFF) * a + 127) / 255;
            b = ((result & 0xFF) * a + 127) / 255;

            return (a << 24) | (r << 16) | (g << 8) | b;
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

        SrgbFilter(double[] gains, TonalRange tonalRange, boolean premultiplied) {
            super(premultiplied);

            for (int luminance = 0; luminance < 256; luminance++) {
                float weight = tonalRange.weight(luminance / 255.0f);

                double rGain = 1.0 + weight * (gains[0] - 1.0);
                double gGain = 1.0 + weight * (gains[1] - 1.0);
                double bGain = 1.0 + weight * (gains[2] - 1.0);

                for (int value = 0; value < 256; value++) {
                    int index = (luminance << 8) | value;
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
            int row = ((77 * r + 150 * g + 29 * b) >> 8) << 8;

            return ((redLut[row | r] & 0xFF) << 16)
                | ((greenLut[row | g] & 0xFF) << 8)
                | (blueLut[row | b] & 0xFF);
        }
    }

    /**
     * The better mode: shifts the a and b channels of Oklab, and keeps the
     * perceived lightness exactly if luminosity preservation is requested.
     */
    private static class OklabFilter extends AlphaPreservingFilter {
        private final float lScale;
        private final float aShift;
        private final float bShift;
        private final TonalRange tonalRange;

        OklabFilter(double[] gains, TonalRange tonalRange,
                    boolean preserveLuminosity, boolean premultiplied) {
            super(premultiplied);

            // where the gains would move the white point
            float[] white = ColorSpaces.linearRgbToOklab(gains[0], gains[1], gains[2]);

            lScale = preserveLuminosity ? 1.0f : white[0];
            aShift = white[1];
            bShift = white[2];
            this.tonalRange = tonalRange;
        }

        @Override
        protected int adjust(int rgb) {
            float[] oklab = ColorSpaces.srgbToOklab(rgb);
            float l = oklab[0];
            float weight = tonalRange.weight(l);

            // the shifts are proportional to the lightness, so black stays black
            return ColorSpaces.oklabToSrgb(
                l * (1.0f + weight * (lScale - 1.0f)),
                oklab[1] + weight * l * aShift,
                oklab[2] + weight * l * bShift);
        }
    }
}
