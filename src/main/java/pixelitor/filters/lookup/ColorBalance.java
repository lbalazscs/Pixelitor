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
import pixelitor.filters.gui.EnumParam;
import pixelitor.filters.gui.RangeWithColorsParam;
import pixelitor.filters.util.Channel;
import pixelitor.filters.util.ColorSpace;
import pixelitor.gui.GUIText;
import pixelitor.utils.ImageUtils;

import java.awt.image.BufferedImage;
import java.io.Serial;

import static java.awt.Color.*;
import static pixelitor.utils.Texts.i18n;

/**
 * The "Color Balance" filter.
 */
public class ColorBalance extends ParametrizedFilter {
    @Serial
    private static final long serialVersionUID = 8496579363272349016L;

    public static final String NAME = i18n("color_balance");

    private static final int LUT_TABLE_SIZE = 256;
    private static final String CYAN_RED_TEXT = i18n("cyan") + "-" + i18n("red");
    private static final String MAGENTA_GREEN_TEXT = i18n("magenta") + "-" + i18n("green");
    private static final String YELLOW_BLUE_TEXT = i18n("yellow") + "-" + i18n("blue");

    private final EnumParam<ColorSpace> colorSpace = ColorSpace.asParam();

    private final EnumParam<TonalRange> affect = new EnumParam<>("Affect", TonalRange.class);

    private final RangeWithColorsParam range1 = new RangeWithColorsParam(CYAN, RED,
        CYAN_RED_TEXT, -100, 0, 100);
    private final RangeWithColorsParam range2 = new RangeWithColorsParam(MAGENTA, GREEN,
        MAGENTA_GREEN_TEXT, -100, 0, 100);
    private final RangeWithColorsParam range3 = new RangeWithColorsParam(YELLOW, BLUE,
        YELLOW_BLUE_TEXT, -100, 0, 100);

    public ColorBalance() {
        super(true);

        range1.setPresetKey("Cyan-Red");
        range2.setPresetKey("Magenta-Green");
        range3.setPresetKey("Yellow-Blue");

        initParams(
            colorSpace,
            affect,
            range1,
            range2,
            range3
        );

        colorSpace.addSelectionListener(this::updateSliders);
    }

    private void updateSliders() {
        switch (colorSpace.getSelected()) {
            case SRGB -> updateSlidersForSRGB();
            case OKLAB -> updateSlidersForOKLAB();
        }
    }

    private void updateSlidersForSRGB() {
        range1.reconfigure(CYAN_RED_TEXT, "CR", CYAN, RED);
        range2.reconfigure(MAGENTA_GREEN_TEXT, "MG", MAGENTA, GREEN);
        range3.reconfigure(YELLOW_BLUE_TEXT, "YB", YELLOW, BLUE);
    }

    private void updateSlidersForOKLAB() {
        range1.reconfigure(GUIText.RED_GREEN_A, Channel.OK_A.getPresetKey(),
            Channel.OK_A.getDarkColor(), Channel.OK_A.getLightColor());
        range2.reconfigure(GUIText.BLUE_YELLOW_B, Channel.OK_B.getPresetKey(),
            Channel.OK_B.getDarkColor(), Channel.OK_B.getLightColor());
        range3.reconfigure("Dark-Light (L)", Channel.OK_L.getPresetKey(),
            BLACK, WHITE);
    }

    @Override
    public BufferedImage transform(BufferedImage src, BufferedImage dest) {
        assert dest == null;

        float p1 = range1.getValueAsFloat();
        float p2 = range2.getValueAsFloat();
        float p3 = range3.getValueAsFloat();

        if (p1 == 0 && p2 == 0 && p3 == 0) { // no change
            return ImageUtils.copyImage(src);
        }

        TonalRange range = affect.getSelected();

        return switch (colorSpace.getSelected()) {
            case SRGB -> {
                var lookup = createLookup(p1, p2, p3, range);
                var filterOp = lookup.asFastLookupOp();
                yield filterOp.filter(src, null);
            }
            case OKLAB -> {
                var filter = new OklabColorBalanceFilter(p1, p2, p3, range);
                yield filter.filter(src, null);
            }
        };
    }

    @Override
    protected boolean createDefaultDestImg() {
        return false;
    }

    @Override
    public boolean supportsGray() {
        return false;
    }

    private static RGBLookup createLookup(float cyanRed, float magentaGreen, float yellowBlue,
                                          TonalRange range) {
        short[] redMapping = new short[LUT_TABLE_SIZE];
        short[] greenMapping = new short[LUT_TABLE_SIZE];
        short[] blueMapping = new short[LUT_TABLE_SIZE];

        setupMappings(redMapping, greenMapping, blueMapping,
            cyanRed, magentaGreen, yellowBlue, range);

        return new RGBLookup(redMapping, greenMapping, blueMapping);
    }

    private static void setupMappings(short[] redMap, short[] greenMap, short[] blueMap,
                                      float cyanRed, float magentaGreen, float yellowBlue,
                                      TonalRange range) {
        // pre-calculate the color adjustments for each channel
        float rAdj = cyanRed - magentaGreen / 2.0f - yellowBlue / 2.0f;
        float gAdj = magentaGreen - cyanRed / 2.0f - yellowBlue / 2.0f;
        float bAdj = yellowBlue - cyanRed / 2.0f - magentaGreen / 2.0f;

        for (int i = 0; i < LUT_TABLE_SIZE; i++) {
            float factor = range.weight((float) i / (LUT_TABLE_SIZE - 1));

            // calculate the new color value, clamp it to the 0-255 range, and store in the map
            redMap[i] = (short) ImageMath.clamp((int) (i + rAdj * factor));
            greenMap[i] = (short) ImageMath.clamp((int) (i + gAdj * factor));
            blueMap[i] = (short) ImageMath.clamp((int) (i + bAdj * factor));
        }
    }

    private static class OklabColorBalanceFilter extends PointFilter {
        private final float aAdj;
        private final float bAdj;
        private final float lAdj;
        private final TonalRange range;

        public OklabColorBalanceFilter(float greenRed, float blueYellow, float darkLight,
                                       TonalRange range) {
            super(NAME);
            // scale [-100, 100] to a reasonable adjustment range for Oklab channels
            this.aAdj = greenRed / 250.0f;   // maps to [-0.4, 0.4]
            this.bAdj = blueYellow / 250.0f; // maps to [-0.4, 0.4]
            this.lAdj = darkLight / 125.0f;   // maps to [-0.8, 0.8]

            this.range = range;
        }

        @Override
        public int processPixel(int x, int y, int rgb) {
            int alpha = rgb & 0xFF_00_00_00;
            float[] oklab = ColorSpaces.srgbToOklab(rgb);

            float l = oklab[0];
            float affectFactor = range.weight(l);

            // apply adjustments to L, a, b channels
            oklab[0] += lAdj * affectFactor;
            oklab[1] += aAdj * affectFactor;
            oklab[2] += bAdj * affectFactor;

            // clamp lightness to its valid [0, 1] range
            oklab[0] = ImageMath.clamp01(oklab[0]);

            int newRgb = ColorSpaces.oklabToSrgb(oklab[0], oklab[1], oklab[2]);
            return alpha | (newRgb & 0x00_FF_FF_FF);
        }
    }
}
