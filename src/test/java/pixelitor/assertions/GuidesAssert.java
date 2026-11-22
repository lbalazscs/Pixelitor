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

package pixelitor.assertions;

import org.assertj.core.api.AbstractAssert;
import org.assertj.core.util.DoubleComparator;
import pixelitor.guides.Guides;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Custom AssertJ assertions for {@link Guides} objects.
 */
public class GuidesAssert extends AbstractAssert<GuidesAssert, Guides> {
    private static final DoubleComparator DOUBLE_COMPARATOR = new DoubleComparator(0.001);

    public GuidesAssert(Guides actual) {
        super(actual, GuidesAssert.class);
    }

    public GuidesAssert hasHorizontals(Double... expected) {
        isNotNull();
        assertThat(actual.getHorizontals())
            .usingComparatorForType(DOUBLE_COMPARATOR, Double.class)
            .containsExactly(expected);
        return this;
    }

    public GuidesAssert hasOnlyHorizontals(Double... expected) {
        return hasHorizontals(expected).hasNoVerticals();
    }

    public GuidesAssert hasNoHorizontals() {
        isNotNull();
        assertThat(actual.getHorizontals()).isEmpty();
        return this;
    }

    public GuidesAssert hasVerticals(Double... expected) {
        isNotNull();
        assertThat(actual.getVerticals())
            .usingComparatorForType(DOUBLE_COMPARATOR, Double.class)
            .containsExactly(expected);
        return this;
    }

    public GuidesAssert hasOnlyVerticals(Double... expected) {
        return hasVerticals(expected).hasNoHorizontals();
    }

    public GuidesAssert hasNoVerticals() {
        isNotNull();
        assertThat(actual.getVerticals()).isEmpty();
        return this;
    }

    public GuidesAssert isEmpty() {
        return hasNoHorizontals().hasNoVerticals();
    }
}
