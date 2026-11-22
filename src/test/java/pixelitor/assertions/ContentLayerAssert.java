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

import pixelitor.layers.ContentLayer;

import java.awt.Point;
import java.awt.Rectangle;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Custom AssertJ assertions for {@link ContentLayer} objects.
 */
public class ContentLayerAssert<S extends ContentLayerAssert<S, T>, T extends ContentLayer> extends LayerAssert<S, T> {
    public ContentLayerAssert(T actual) {
        super(actual, ContentLayerAssert.class);
    }

    protected ContentLayerAssert(T actual, Class<?> selfType) {
        super(actual, selfType);
    }

    public S hasNoTranslation() {
        return translationIs(0, 0);
    }

    public S translationIs(Point p) {
        return translationIs(p.x, p.y);
    }

    public S translationIs(int expectedTx, int expectedTy) {
        isNotNull();
        assertThat(actual)
            .extracting(ContentLayer::getTx, ContentLayer::getTy)
            .as("layer translation (x, y)")
            .containsExactly(expectedTx, expectedTy);
        return myself;
    }

    public S contentBoundsIs(int x, int y, int width, int height) {
        return contentBoundsIsEqualTo(new Rectangle(x, y, width, height));
    }

    public S contentBoundsIsEqualTo(Rectangle bounds) {
        isNotNull();
        assertThat(actual.getContentBounds()).isEqualTo(bounds);
        return myself;
    }
}
