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

import pixelitor.filters.gui.UserPreset;

import java.awt.Color;

/**
 * This class is used for global access to foreground
 * and background colors, and also for separating the
 * GUI code from the testing code.
 */
public class FgBgColors {
    public static final String FG_KEY = "FG";
    public static final String BG_KEY = "BG";

    private static FgBgColorSelector selector;

    private FgBgColors() {
    }

    // during unit testing this is set to a mocked value
    public static void setSelector(FgBgColorSelector selector) {
        FgBgColors.selector = selector;
    }

    public static FgBgColorSelector getSelector() {
        return selector;
    }

    public static Color getFgColor() {
        return selector.getFgColor();
    }

    public static Color getBgColor() {
        return selector.getBgColor();
    }

    public static Color getActualFgColor() {
        return selector.getActualFgColor();
    }

    public static Color getActualBgColor() {
        return selector.getActualBgColor();
    }

    public static void setFgColor(Color c) {
        selector.setFgColor(c, true);
    }

    public static void setFgColor(Color c, boolean notifyListeners) {
        selector.setFgColor(c, notifyListeners);
    }

    public static void setFgColorNoHistory(Color color) {
        selector.setFgColor(color, true, false);
    }

    public static void setBgColor(Color c) {
        selector.setBgColor(c, true);
    }

    public static void setBgColor(Color c, boolean notifyListeners) {
        selector.setBgColor(c, notifyListeners);
    }

    public static void randomizeColors() {
        selector.randomizeColors();
    }

    public static void setDefaultColors() {
        selector.setDefaultColors();
    }

    public static void editingMaskChanged(boolean editing) {
        selector.editingMaskChanged(editing);
    }

    public static void saveStateTo(UserPreset preset) {
        preset.putColor(FG_KEY, getFgColor());
        preset.putColor(BG_KEY, getBgColor());
    }

    public static void loadStateFrom(UserPreset preset, boolean notifyListeners) {
        setFgColor(preset.getColor(FG_KEY, Color.BLACK), false);
        setBgColor(preset.getColor(BG_KEY, Color.WHITE), notifyListeners);
    }
}
