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

package pixelitor.testutils;

import pixelitor.Composition;

import java.awt.Rectangle;

import static pixelitor.assertions.PixelitorAssertions.assertThat;

/**
 * Whether there is a selection present during tests.
 */
public enum WithSelection {
    YES {
        @Override
        public void configure(Composition comp) {
            comp.createSelectionFrom(SELECTION_SHAPE);
            assertThat(comp).selectionBoundsIs(SELECTION_SHAPE);
        }
    }, NO {
        @Override
        public void configure(Composition comp) {
            // do nothing
        }
    };

    public static final Rectangle SELECTION_SHAPE = new Rectangle(4, 4, 8, 4);

    public abstract void configure(Composition comp);

    public boolean isTrue() {
        return this == YES;
    }

    public boolean isFalse() {
        return this == NO;
    }
}
