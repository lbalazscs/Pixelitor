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
import pixelitor.layers.Layer;
import pixelitor.layers.LayerHolder;
import pixelitor.layers.LayerUI;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Custom AssertJ assertions for {@link LayerHolder} objects.
 */
public class LayerHolderAssert<S extends LayerHolderAssert<S, A>, A extends LayerHolder>
    extends AbstractAssert<S, A> {

    public LayerHolderAssert(A actual) {
        super(actual, LayerHolderAssert.class);
    }

    protected LayerHolderAssert(A actual, Class<?> selfType) {
        super(actual, selfType);
    }

    public S hasName(String name) {
        isNotNull();

        String actualName = actual.getName();
        if (!Objects.equals(actualName, name)) {
            failWithMessage("""
                Expecting name of:
                  <%s>
                to be:
                  <%s>
                but was:
                  <%s>""", actual, name, actualName);
        }

        return myself;
    }

    public S hasNumLayers(int expected) {
        isNotNull();
        assertThat(actual.getNumLayers())
            .withFailMessage("Expected '%s' to have %d layers, but found %d.",
                actual.getName(), expected, actual.getNumLayers())
            .isEqualTo(expected);
        return myself;
    }

    public S isEmpty() {
        isNotNull();
        hasNumLayers(0);
        return myself;
    }

    public S isNotEmpty() {
        isNotNull();
        assertThat(actual.getNumLayers())
            .withFailMessage("Expected '%s' to be non-empty, but it was empty.", actual.getName())
            .isPositive();
        return myself;
    }

    public S listContainsLayer(Layer layer) {
        isNotNull();
        assertThat(actual.hasDirectChild(layer))
            .withFailMessage("Expected '%s' to contain layer '%s', but it did not.",
                actual.getName(), layer.getName())
            .isTrue();
        // check specifically if it's a direct child
        assertThat(actual.indexOf(layer))
            .withFailMessage("Expected layer '%s' to be a direct child of '%s', but it was not found (indexOf returned -1).",
                layer.getName(), actual.getName())
            .isNotEqualTo(-1);
        return myself;
    }

    public S layerNamesAre(String... expected) {
        isNotNull();

        assertThat(actual.directChildrenStream())
            .extracting(Layer::getName)
            .containsExactly(expected);

        return myself;
    }

    /**
     * Verifies that the layer holder contains exactly the given direct child layers, in the specified order.
     */
    public S layersAre(Layer... expectedLayers) {
        isNotNull();
        List<Layer> actualLayers = actual.directChildrenStream().collect(Collectors.toList());
        assertThat(actualLayers)
            .withFailMessage("Expected '%s' to contain exactly layers %s in order, but found %s.",
                actual.getName(), Arrays.toString(expectedLayers), actualLayers)
            .containsExactly(expectedLayers);
        return myself;
    }

    public S layerNHasMask(int n) {
        isNotNull();

        assertThat(actual.getLayer(n)
            .hasMask())
            .isTrue();

        return myself;
    }

    public S firstLayerHasMask() {
        return layerNHasMask(0);
    }

    public S secondLayerHasMask() {
        return layerNHasMask(1);
    }

    public S activeLayerIsAtIndex(int expected) {
        isNotNull();

        int actualIndex = actual.indexOf(actual.getComp().getActiveLayer());
        if (actualIndex != expected) {
            failWithMessage("""
                Expecting active layer index of:
                  <%s>
                to be:
                  <%s>
                but was:
                  <%s>""", actual, expected, actualIndex);
        }

        return myself;
    }

    public S firstLayerIsActive() {
        return activeLayerIsAtIndex(0);
    }

    public S secondLayerIsActive() {
        return activeLayerIsAtIndex(1);
    }

    public S thirdLayerIsActive() {
        return activeLayerIsAtIndex(2);
    }

    public S typeOfLayerNIs(int index, Class<? extends Layer> type) {
        isNotNull();

        Layer layer = actual.getLayer(index);
        assertThat(layer).isInstanceOf(type);

        return myself;
    }

    public S allLayerUIsAreOK() {
        isNotNull();

        for (int i = 0; i < actual.getNumLayers(); i++) {
            checkLayerUI(i);
        }

        return myself;
    }

    private void checkLayerUI(int i) {
        Layer layer = actual.getLayer(i);
        String layerClassName = layer.getClass().getSimpleName();
        LayerUI layerUI = layer.getUI();
        if (layerUI == null) {
            failWithMessage("%s #%d ('%s') has no UI",
                layerClassName, i, layer.getName());
        }
        if (layer.hasMask()) {
            LayerUI maskUI = layer.getMask().getUI();
            if (maskUI == null) {
                failWithMessage("The mask of %s #%d ('%s') has no UI",
                    layerClassName, i, layer.getName());
            }
            if (maskUI != layerUI) {
                failWithMessage("The mask of the %s #%d ('%s') has a different UI than the layer",
                    layerClassName, i, layer.getName());
            }
            if (!maskUI.hasMaskIcon()) {
                failWithMessage("The mask UI of the %s #%d ('%s') has no mask icon",
                    layerClassName, i, layer.getName());
            }
        } else { // the layer has no mask
            if (layerUI.hasMaskIcon()) {
                failWithMessage("The UI of the %s #%d ('%s') has an unexpected mask icon",
                    layerClassName, i, layer.getName());
            }
        }
    }

    public S hasDirectChild(Layer layer) {
        isNotNull();
        assertThat(actual.hasDirectChild(layer))
            .withFailMessage("Expected '%s' to have layer '%s' as a direct child, but it did not.",
                actual.getName(), layer.getName())
            .isTrue();
        return myself;
    }
}
