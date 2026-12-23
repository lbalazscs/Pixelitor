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

import pixelitor.utils.EnumChoice;

/**
 * The tonal range affected by a filter.
 */
enum TonalRange implements EnumChoice {
    EVERYTHING("Everything"), // the same strength everywhere
    SHADOWS("Shadows"),       // linear ramp from 1 (black) to 0 (white)
    MIDTONES("Midtones"),     // triangle that peaks at mid-gray
    HIGHLIGHTS("Highlights"); // linear ramp from 0 (black) to 1 (white)

    private final String displayName;

    TonalRange(String displayName) {
        this.displayName = displayName;
    }

    /**
     * Returns the effect strength (0..1) for the given lightness (0..1).
     */
    float weight(float lightness) {
        return switch (this) {
            case EVERYTHING -> 1.0f;
            case SHADOWS -> 1.0f - lightness;
            case MIDTONES -> 1.0f - 2.0f * Math.abs(lightness - 0.5f);
            case HIGHLIGHTS -> lightness;
        };
    }

    @Override
    public String toString() {
        return displayName;
    }
}
