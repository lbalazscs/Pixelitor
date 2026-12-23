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

package pixelitor.colors;

import com.bric.swing.ColorPicker;
import com.bric.swing.ColorSwatch;
import com.jhlabs.image.ImageMath;
import pixelitor.colors.palette.ColorSwatchClickHandler;
import pixelitor.colors.palette.PalettePanel;
import pixelitor.gui.GlobalEvents;
import pixelitor.gui.utils.Dialogs;
import pixelitor.gui.utils.GUIUtils;
import pixelitor.gui.utils.TaskAction;
import pixelitor.utils.Lazy;
import pixelitor.utils.Utils;
import pixelitor.utils.test.RandomGuiTest;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static java.lang.Integer.parseInt;

/**
 * Color-related static utility methods.
 */
public class Colors {
    public static final Color TRANSPARENT_BLACK = new Color(0, true);

    // "color wheel" colors
    public static final Color CW_RED = new Color(233, 28, 35);
    public static final Color CW_GREEN = new Color(58, 180, 67);
    public static final Color CW_BLUE = new Color(43, 115, 191);
    public static final Color CW_ORANGE = new Color(248, 175, 62);
    public static final Color CW_TEAL = new Color(40, 167, 158);
    public static final Color CW_VIOLET = new Color(145, 37, 144);
    public static final Color CW_YELLOW = new Color(251, 240, 2);

    // Oklab gradient colors
    public static final Color OK_GREEN = new Color(0, 157, 113);
    public static final Color OK_RED = new Color(213, 63, 63);
    public static final Color OK_BLUE = new Color(66, 0, 254);
    public static final Color OK_YELLOW = new Color(254, 157, 0);

    private static final int SWATCH_BUTTON_SIZE = 30;

    private Colors() {
    }

    /**
     * Linearly interpolates between two colors in the RGB color space.
     */
    public static Color interpolateRgb(Color startColor, Color endColor, double progress) {
        int interpolatedRGB = ImageMath.mixColors((float) progress,
            startColor.getRGB(), endColor.getRGB());
        return new Color(interpolatedRGB, true);
    }

    /**
     * Calculates the average of two colors in the RGB color space.
     */
    public static Color averageRgb(Color c1, Color c2) {
        int average = ImageMath.average(c1.getRGB(), c2.getRGB());
        return new Color(average, true);
    }

    /**
     * Linearly interpolates between two hue values, taking their circular nature into account.
     */
    public static float lerpHue(float mixFactor, float hue1, float hue2) {
        float diff = hue1 - hue2;

        // take the shortest path around the color wheel
        if (diff > 0.5f) {
            // hue1 is big, hue2 is small, so wrap hue2 up
            hue2 += 1.0f;
        } else if (diff < -0.5f) {
            // hue2 is big, hue1 is small, so wrap hue1 up
            hue1 += 1.0f;
        }

        float mix = ImageMath.lerp(mixFactor, hue1, hue2);

        // wrap around if the result is >= 1.0
        if (mix >= 1.0f) {
            mix -= 1.0f;
        }
        return mix;
    }

    public static int toPackedArgb(int a, int r, int g, int b) {
        return a << 24 | r << 16 | g << 8 | b;
    }

    public static Color toGray(Color c) {
        int gray = ImageMath.calcLumaInt(c.getRGB());
        return new Color(gray, gray, gray, c.getAlpha());
    }

    public static float[] toHsb(Color c) {
        return Color.RGBtoHSB(c.getRed(), c.getGreen(), c.getBlue(), null);
    }

    public static int hsbToArgb(float[] hsb, int alpha) {
        int col = Color.HSBtoRGB(hsb[0], hsb[1], hsb[2]);
        return setAlpha(col, alpha);
    }

    public static String toHtmlHex(Color c) {
        return toHtmlHex(c, c.getAlpha() != 255);
    }

    public static String toHtmlHex(Color c, boolean includeAlpha) {
        if (includeAlpha) {
            // rotating the packed ARGB int left by 8 bits gives RGBA
            return String.format(Locale.ROOT, "%08X", Integer.rotateLeft(c.getRGB(), 8));
        } else {
            // RGB format
            return String.format(Locale.ROOT, "%06X", 0x00_FF_FF_FF & c.getRGB());
        }
    }

    public static Color fromHtmlHexRgba(String text) {
        if (text.length() != 8) {
            throw new IllegalArgumentException("text = " + text);
        }
        int rgba = HexFormat.fromHexDigits(text);
        int argb = Integer.rotateRight(rgba, 8); // RGBA -> ARGB
        return new Color(argb, true);
    }

    public static Color fromHtmlHexRgb(String text) {
        if (text.length() != 6) {
            throw new IllegalArgumentException("text = " + text);
        }
        return new Color(HexFormat.fromHexDigits(text));
    }

    /**
     * Formats an array of colors as a comma-separated list of 8-character hex strings (RRGGBBAA).
     */
    public static String toHtmlHexList(Color[] colors) {
        return Arrays.stream(colors)
            .map(c -> toHtmlHex(c, true))
            .collect(Collectors.joining(","));
    }

    /**
     * Parses a comma-separated list of 8-character hex strings (RRGGBBAA) into an array of colors.
     */
    public static Color[] parseHtmlHexList(String text) {
        if (text.isEmpty()) {
            return new Color[0];
        }
        String[] parts = text.split(",", -1);
        Color[] colors = new Color[parts.length];
        for (int i = 0; i < parts.length; i++) {
            colors[i] = fromHtmlHexRgba(parts[i]);
        }
        return colors;
    }

    public static void selectColorWithDialog(JComponent component, String title,
                                             Color defaultColor, boolean allowTransparency,
                                             Consumer<Color> colorSetter) {
        Window owner = SwingUtilities.getWindowAncestor(component);
        selectColorWithDialog(owner, title, defaultColor, allowTransparency, colorSetter);
    }

    // returns true if the dialog was accepted
    public static boolean selectColorWithDialog(Window owner, String title,
                                                Color initialColor, boolean allowTransparency,
                                                Consumer<Color> colorSetter) {
        if (RandomGuiTest.isRunning()) {
            return false;
        }
        assert colorSetter != null;

        GlobalEvents.modalDialogOpened();
        Color color;
        try {
            color = ColorPicker.showDialog(owner, title, initialColor,
                allowTransparency, colorSetter);
        } finally {
            GlobalEvents.modalDialogClosed();
        }

        if (color == null) {
            // cancel was pressed, reset the previous color
            colorSetter.accept(initialColor);
            return false;
        } else {
            // it's the color selector's responsibility to ensure that any
            // valid color selection is already passed to the color setter
            return true;
        }
    }

    private static void copyColorToClipboard(Color c) {
        Utils.copyStringToClipboard(toHtmlHex(c));
    }

    // returns null if the clipboard doesn’t contain a valid color
    private static Color getColorFromClipboard() {
        String text;
        try {
            var clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            text = (String) clipboard.getData(DataFlavor.stringFlavor);
        } catch (UnsupportedFlavorException | IOException | IllegalStateException e) {
            return null;
        }

        try {
            return parseColor(text.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // Returns null if the format isn't recognized, and throws
    // IllegalArgumentException (including NumberFormatException)
    // if the format is recognized but the values are invalid.
    private static Color parseColor(String text) {
        if (text.startsWith("#")) {
            text = text.substring(1);
        }

        // try HTML hex format (RRGGBB or RRGGBBAA)
        if (text.length() == 6) {
            return fromHtmlHexRgb(text);
        } else if (text.length() == 8) {
            return fromHtmlHexRgba(text);
        }

        // try rgb(163, 69, 151) format
        if (text.regionMatches(true, 0, "rgb(", 0, 4) && text.endsWith(")")) {
            String[] components = text.substring(4, text.length() - 1).split(",", -1);
            if (components.length == 3) {
                return new Color(
                    parseInt(components[0].trim()),
                    parseInt(components[1].trim()),
                    parseInt(components[2].trim()));
            }
        }
        return null;
    }

    /**
     * Attaches a right-click popup menu to a color swatch.
     *
     * @param parent      the parent component, used to determine the owner window for dialogs
     * @param swatch      the color swatch to attach the menu to
     * @param colorSource a supplier for the current color (used for 'Copy Color')
     * @param colorSetter a consumer for the newly selected color
     */
    public static void setupFilterColorPopupMenu(JComponent parent, ColorSwatch swatch,
                                                 Supplier<Color> colorSource,
                                                 Consumer<Color> colorSetter) {
        Lazy<JPopupMenu> popupHolder = Lazy.of(() ->
            createFilterColorPopup(parent, colorSource, colorSetter));

        // swatch.setComponentPopupMenu doesn't consider the disabled state
        swatch.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showPopup(e);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showPopup(e);
                }
            }

            private void showPopup(MouseEvent e) {
                if (swatch.isEnabled()) {
                    popupHolder.get().show(swatch, e.getX(), e.getY());
                }
            }
        });
    }

    private static JPopupMenu createFilterColorPopup(JComponent parent,
                                                     Supplier<Color> colorSource,
                                                     Consumer<Color> colorSetter) {
        JPopupMenu popup = new JPopupMenu();

        ColorSwatchClickHandler clickHandler = ColorSwatchClickHandler.forFilter(colorSetter);
        Window owner = SwingUtilities.getWindowAncestor(parent);

        popup.add(new TaskAction("Color Variations...", () ->
            PalettePanel.showFilterVariationsDialog(owner, colorSource.get(), clickHandler)));
        popup.add(new TaskAction("Color History...", () ->
            ColorHistory.INSTANCE.showDialog(owner, clickHandler)));

        popup.addSeparator();
        popup.add(createCopyColorAction(colorSource));
        popup.add(createPasteColorAction(owner, colorSetter));

        popup.addSeparator();
        popup.add(new TaskAction("Set to Foreground Color", () ->
            colorSetter.accept(FgBgColors.getFgColor())));
        popup.add(new TaskAction("Set to Background Color", () ->
            colorSetter.accept(FgBgColors.getBgColor())));

        return popup;
    }

    public static Action createCopyColorAction(Supplier<Color> colorSource) {
        return new TaskAction("Copy Color", () ->
            copyColorToClipboard(colorSource.get()));
    }

    public static Action createPasteColorAction(Window owner, Consumer<Color> colorSetter) {
        return new TaskAction("Paste Color", () -> {
            Color color = getColorFromClipboard();
            if (color == null) {
                Dialogs.showClipboardNotColorWarning(owner);
            } else {
                colorSetter.accept(color);
            }
        });
    }

    public static void fillWith(Color color, BufferedImage img) {
        Graphics2D g = img.createGraphics();
        fillWith(color, g, img.getWidth(), img.getHeight());
        g.dispose();
    }

    public static void fillWith(Color color, Graphics2D g, int width, int height) {
        g.setColor(color);
        g.fillRect(0, 0, width, height);
    }

    // this version ensures that transparent colors overwrite the original content
    public static void fillWithSrc(Color color, Graphics2D g, int width, int height) {
        Composite origComposite = g.getComposite();
        g.setComposite(AlphaComposite.Src);
        g.setColor(color);
        g.fillRect(0, 0, width, height);
        g.setComposite(origComposite);
    }

    public static void fillWithTransparent(Graphics2D g, int size) {
        Composite origComposite = g.getComposite();
        g.setComposite(AlphaComposite.Clear);
        g.fillRect(0, 0, size, size);
        g.setComposite(origComposite);
    }

    /**
     * Sets the alpha channel of the given ARGB packed int to the given 0-255 value.
     */
    public static int setAlpha(int argb, int newAlpha) {
        // discard the original alpha and set it to the new value
        return (newAlpha << 24) | (argb & 0x00_FF_FF_FF);
    }

    /**
     * Sets the alpha channel of a packed ARGB int, ensuring the
     * new alpha does not exceed the original alpha value.
     */
    public static int capAlpha(int argb, int newAlpha) {
        int origAlpha = argb >>> 24;
        return setAlpha(argb, Math.min(origAlpha, newAlpha));
    }

    /**
     * Returns an opaque version of the given color.
     */
    public static Color toOpaque(Color c) {
        return c.getAlpha() == 255 ? c : new Color(c.getRGB());
    }

    /**
     * Formats a color's value in the format expected by G'MIC.
     */
    public static String formatGmic(Color c) {
        return c.getRed() + "," + c.getGreen() + "," + c.getBlue() + "," + c.getAlpha();
    }

    public static String formatForDebugging(Color color) {
        return "(r=%d, g=%d, b=%d, a=%d)".formatted(
            color.getRed(), color.getGreen(), color.getBlue(), color.getAlpha());
    }

    public static String formatForDebugging(Color[] colors) {
        return Arrays.stream(colors)
            .map(Colors::formatForDebugging)
            .collect(Collectors.joining(", ", "[", "]"));
    }

    public static ColorSwatch createFilterSwatch(JComponent parent, Color initial, String title,
                                                 Supplier<Color> colorSource, boolean allowAlpha,
                                                 Consumer<Color> colorSetter) {
        ColorSwatch swatch = new ColorSwatch(initial, SWATCH_BUTTON_SIZE);
        swatch.setName(title);
        Consumer<Color> apply = c -> {
            // not every color source respects the dialog's alpha restriction
            Color newColor = allowAlpha ? c : toOpaque(c);
            swatch.setForeground(newColor);
            // show the new color before the potentially slow setter runs
            GUIUtils.paintImmediately(swatch);
            colorSetter.accept(newColor);
        };
        GUIUtils.addClickAction(swatch, () ->
            selectColorWithDialog(parent, title, colorSource.get(), allowAlpha, apply));
        setupFilterColorPopupMenu(parent, swatch, colorSource, apply);
        return swatch;
    }
}
