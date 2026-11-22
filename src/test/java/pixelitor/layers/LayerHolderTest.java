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

package pixelitor.layers;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import pixelitor.Composition;
import pixelitor.HistoryHelper;
import pixelitor.TestComps;
import pixelitor.UnitTestEnv;
import pixelitor.gui.GUIText;
import pixelitor.history.History;
import pixelitor.history.LayerOrderChangeEdit;

import java.util.List;

import static pixelitor.HistoryHelper.assertHistoryEditsAre;
import static pixelitor.HistoryHelper.verifyUndoRedo;
import static pixelitor.assertions.PixelitorAssertions.assertThat;
import static pixelitor.layers.LayerAdder.Position;
import static pixelitor.layers.MaskInitMethod.REVEAL_ALL;
import static pixelitor.layers.TestLayers.createEmptyImageLayer;

@ParameterizedClass
@ValueSource(classes = {Composition.class, LayerGroup.class})
@DisplayName("LayerHolder tests")
@TestMethodOrder(MethodOrderer.Random.class)
class LayerHolderTest {
    private enum Extreme {TOP, BOTTOM}

    private final Class<? extends LayerHolder> holderClass;
    private Composition comp;
    private LayerHolder holder;

    LayerHolderTest(Class<? extends LayerHolder> holderClass) {
        this.holderClass = holderClass;
    }

    @BeforeAll
    static void beforeAllTests() {
        UnitTestEnv.init(true);
    }

    @BeforeEach
    void beforeEachTest() {
        if (holderClass == Composition.class) {
            comp = TestComps.createComp("LayerHolderTest", 2, true);
            holder = comp;
        } else if (holderClass == LayerGroup.class) {
            comp = TestComps.createEmptyComp("LayerHolderTest");
            Layer bg = createEmptyImageLayer(comp, "bg");
            comp.addLayerWithoutUI(bg);

            Layer layer1 = createEmptyImageLayer(comp, "layer 1");
            layer1.addMask(REVEAL_ALL, false);
            Layer layer2 = createEmptyImageLayer(comp, "layer 2");
            layer2.addMask(REVEAL_ALL, false);

            LayerGroup group = new LayerGroup(comp, "Test Group", List.of(layer1, layer2));
            group.createUI();
            comp.addLayerWithoutUI(group);
            layer2.activate();
            comp.setDirty(false);
            holder = group;
        } else {
            throw new IllegalStateException("Unexpected holderClass: " + holderClass);
        }

        assertThat(comp)
            .isNotDirty()
            .activeLayerNameIs("layer 2")
            .doesNotHaveSelection()
            .invariantsAreOK();

        assertThat(holder)
            .hasNumLayers(2)
            .layerNamesAre("layer 1", "layer 2")
            .secondLayerIsActive()
            .firstLayerHasMask()
            .secondLayerHasMask()
            .allLayerUIsAreOK();

        History.clear();
    }

    @AfterEach
    void afterEachTest() {
        assertThat(comp).invariantsAreOK();
        HistoryHelper.verifyAndClearHistory();
    }

    @Test
    @DisplayName("add layer without UI or history")
    void addLayerWithoutUI() {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);
        Layer layer3 = createEmptyImageLayer(comp, "layer 3");

        holder.addLayerWithoutUI(layer3);

        assertThat(comp).isNotDirty(); // still not dirty!
        assertLayersAndActive(layer3, layer1, layer2, layer3);
        History.assertNumEditsIs(0);
    }

    @Test
    @DisplayName("add layer with history")
    void addWithHistory() {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);
        Layer layer3 = createEmptyImageLayer(comp, "layer 3");

        holder.addWithHistory(layer3, "Add Layer");

        verifyUndoRedo("Add Layer",
            () -> assertLayersAndActive(layer2, layer1, layer2),
            () -> {
                assertLayersAndActive(layer3, layer1, layer2, layer3);
                assertThat(holder).listContainsLayer(layer3);
                assertThat(layer3).hasHolder(holder);
            });
    }

    @ParameterizedTest
    @EnumSource(Position.class)
    @DisplayName("add layer relative to active layer")
    void addLayerRelative(Position position) {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);
        Layer newLayer = createEmptyImageLayer(comp, "new layer");
        String historyName = "add relative " + position;

        holder.adder()
            .withHistory(historyName)
            .atPosition(position)
            .add(newLayer);

        // initial state: [layer 1, layer 2], active is layer 2
        Layer[] expectedLayers = switch (position) {
            case BELOW_ACTIVE -> new Layer[]{layer1, newLayer, layer2};
            case ABOVE_ACTIVE -> new Layer[]{layer1, layer2, newLayer};
        };

        verifyUndoRedo(historyName,
            () -> assertLayersAndActive(layer2, layer1, layer2),
            () -> assertLayersAndActive(newLayer, expectedLayers));
    }

    @ParameterizedTest
    @CsvSource({
        "0, 'new layer, layer 1, layer 2'",
        "1, 'layer 1, new layer, layer 2'",
        "2, 'layer 1, layer 2, new layer'"
    })
    @DisplayName("add layer at specific index")
    void addLayerAtIndex(int index, String expectedNamesStr) {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);
        String historyName = "add at index " + index;
        String[] expectedLayerNames = expectedNamesStr.split(", ");

        // initial state: ["layer 1", "layer 2"]
        holder.adder()
            .withHistory(historyName)
            .atIndex(index)
            .add(createEmptyImageLayer(comp, "new layer"));

        verifyUndoRedo(historyName,
            () -> assertLayersAndActive(layer2, layer1, layer2),
            () -> {
                assertLayersAndActive("new layer", expectedLayerNames);
                assertThat(holder).activeLayerIsAtIndex(index);
            });
    }

    @Test
    @DisplayName("add empty layer group")
    void addEmptyGroup() {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);

        holder.addEmptyGroup();

        assertThat(holder).typeOfLayerNIs(2, LayerGroup.class);
        LayerGroup newGroup = (LayerGroup) holder.getLayer(2);

        verifyUndoRedo("New Layer Group",
            () -> assertLayersAndActive(layer2, layer1, layer2),
            () -> {
                assertLayersAndActive(newGroup, layer1, layer2, newGroup);
                assertThat(newGroup)
                    .isEmpty()
                    .hasHolder(holder);
            });
    }

    @Test
    @DisplayName("replace layer preserving mask, UI, and edit mode")
    void replaceLayer() {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);

        // replace an inactive layer
        Layer replacement1 = ImageLayer.createEmpty(comp, "replacement 1");
        holder.replaceLayer(layer1, replacement1);

        assertLayersAndActive(layer2, replacement1, layer2);
        assertThat(replacement1)
            .hasHolder(holder)
            .hasMask()
            .hasUI();
        assertThat(comp).isNotDirty();
        History.assertNumEditsIs(0);

        // replace the active layer while in mask editing mode
        comp.setMaskViewMode(MaskViewMode.EDIT_MASK, layer2);
        assertThat(layer2).isEditingMask();

        Layer replacement2 = ImageLayer.createEmpty(comp, "replacement 2");
        holder.replaceLayer(layer2, replacement2);

        assertLayersAndActive(replacement2, replacement1, replacement2);
        assertThat(replacement2)
            .hasHolder(holder)
            .hasMask()
            .hasUI()
            .isEditingMask();
        History.assertNumEditsIs(0);
    }

    @ParameterizedTest(name = "delete index {0} while index {1} is active -> index {2} is active")
    @CsvSource({
        "0, 0, 1", // delete the active bottom layer: the one above takes over
        "1, 1, 0", // delete the active top layer: the one below takes over
        "0, 1, 1", // delete an inactive layer: the active layer stays active
        "1, 0, 0"  // same, for the other layer
    })
    @DisplayName("delete layer updates the active layer")
    void deleteLayerUpdatesActiveLayer(int deletedIndex,
                                       int activeIndexBefore,
                                       int expectedActiveIndex) {
        List<Layer> original = List.of(holder.getLayer(0), holder.getLayer(1));
        Layer deleted = original.get(deletedIndex);
        Layer survivor = original.get(1 - deletedIndex);
        Layer activeBefore = original.get(activeIndexBefore);
        Layer activeAfter = original.get(expectedActiveIndex);
        String editName = "Delete " + deleted.getName();
        activeBefore.activate();

        holder.deleteLayer(deleted, true);

        assertThat(comp).isDirty();
        assertHistoryEditsAre(editName);
        verifyUndoRedo(editName,
            () -> assertLayersAndActive(activeBefore, original.toArray(Layer[]::new)),
            () -> assertLayersAndActive(activeAfter, survivor));
    }

    @Test
    @DisplayName("delete last remaining layer (group vs. composition)")
    void deleteLastRemainingLayer() {
        if (holder instanceof LayerGroup group) {
            assertThat(group.canBeEmpty()).isTrue();
            Layer layer1 = group.getLayer(0);
            Layer layer2 = group.getLayer(1);

            group.deleteLayer(layer1, false);
            assertThat(group).layersAre(layer2);
            comp.setDirty(false);

            group.deleteLayer(layer2, true);

            verifyUndoRedo("Delete layer 2",
                () -> assertLayersAndActive(layer2, layer2),
                () -> assertLayersAndActive(group));
        } else {
            assertThat(holder.canBeEmpty()).isFalse();
        }
    }

    @Test
    @DisplayName("lower/raise layer selection")
    void navigateLayerSelection() {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);

        assertThat(comp).isNotDirty();
        assertLayersAndActive(layer2, layer1, layer2);

        holder.activateLayerBelow(); // make the first layer active
        verifyUndoRedo(LayerMoveAction.LOWER_LAYER_SELECTION,
            () -> assertLayersAndActive(layer2, layer1, layer2),
            () -> assertLayersAndActive(layer1, layer1, layer2));

        holder.activateLayerAbove(); // make the second layer active
        verifyUndoRedo(
            new String[]{
                LayerMoveAction.LOWER_LAYER_SELECTION,
                LayerMoveAction.RAISE_LAYER_SELECTION
            },
            () -> assertLayersAndActive(layer1, layer1, layer2),
            () -> assertLayersAndActive(layer2, layer1, layer2));
    }

    @Test
    @DisplayName("lower/raise layer selection at holder edges")
    void activateLayerSelectionAtEdges() {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);

        // at top edge (layer 2 is active)
        holder.activateLayerAbove();
        if (holder instanceof LayerGroup group) {
            verifyUndoRedo(LayerMoveAction.RAISE_LAYER_SELECTION,
                () -> assertLayersAndActive(layer2, layer1, layer2),
                () -> assertLayersAndActive(group, layer1, layer2));
        } else {
            assertNothingChanged(layer2);
        }

        // at bottom edge (layer 1 is active)
        layer1.activate();
        comp.setDirty(false);
        int editsBefore = History.getNumEdits();

        holder.activateLayerBelow();
        assertNothingChanged(layer1, editsBefore);
    }

    @ParameterizedTest
    @CsvSource({
        "0, 2, 'layer 2, layer 3, layer 1'", // move bottom (L1) to top
        "2, 0, 'layer 3, layer 1, layer 2'", // move top (L3) to bottom
        "1, 0, 'layer 2, layer 1, layer 3'", // move middle (L2) to bottom
        "1, 2, 'layer 1, layer 3, layer 2'"  // move middle (L2) to top
    })
    @DisplayName("reorder layer by index")
    void reorderLayerByIndex(int fromIndex, int toIndex, String expectedNamesStr) {
        Layer layer3 = addThirdLayer();
        // state: layer 1, layer 2, layer 3. Active: layer 3.

        holder.reorderLayer(fromIndex, toIndex, true, null);

        String[] expectedNames = expectedNamesStr.split(", ");
        verifyUndoRedo(LayerOrderChangeEdit.DEFAULT_NAME,
            () -> assertLayersAndActive(layer3.getName(), "layer 1", "layer 2", "layer 3"),
            () -> assertLayersAndActive(layer3.getName(), expectedNames));
    }

    @ParameterizedTest
    @EnumSource(LayerMoveDirection.class)
    @DisplayName("move active layer relative")
    void moveActiveLayerRelative(LayerMoveDirection direction) {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);
        // add a 3rd layer to allow movement in both directions from the middle
        Layer layer3 = addThirdLayer();
        // state: layer 1, layer 2, layer 3. Active: layer 3.

        layer2.activate(); // activate the middle layer

        String historyName = direction.getName();
        holder.reorderActiveLayer(direction);

        Layer[] expectedLayers = switch (direction) {
            case UP -> new Layer[]{layer1, layer3, layer2};
            case DOWN -> new Layer[]{layer2, layer1, layer3};
        };

        verifyUndoRedo(historyName,
            () -> assertLayersAndActive(layer2, layer1, layer2, layer3),
            () -> assertLayersAndActive(layer2, expectedLayers));
    }

    @ParameterizedTest
    @EnumSource(LayerMoveDirection.class)
    @DisplayName("reorder active layer at holder edges")
    void reorderActiveLayerAtEdges(LayerMoveDirection direction) {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);
        Layer edgeLayer = switch (direction) {
            case UP -> layer2;   // top layer
            case DOWN -> layer1; // bottom layer
        };
        edgeLayer.activate();
        String editName = direction.getName();

        holder.reorderActiveLayer(direction);

        if (holder instanceof LayerGroup group) {
            // moved out of the group into the parent composition
            int expectedIndex = direction == LayerMoveDirection.UP
                ? comp.indexOf(group) + 1
                : comp.indexOf(group) - 1;
            Layer remainingLayer = (direction == LayerMoveDirection.UP) ? layer1 : layer2;

            verifyUndoRedo(editName,
                () -> {
                    assertLayersAndActive(edgeLayer, layer1, layer2);
                    assertThat(comp.hasDirectChild(edgeLayer)).isFalse();
                    assertThat(edgeLayer).hasHolder(group);
                },
                () -> {
                    assertLayersAndActive(edgeLayer, remainingLayer);
                    assertThat(comp.getLayer(expectedIndex)).isSameAs(edgeLayer);
                    assertThat(edgeLayer).hasHolder(comp);
                });
        } else {
            // at the edge of the root composition: no-op
            assertNothingChanged(edgeLayer);
        }
    }

    @ParameterizedTest
    @EnumSource(LayerMoveDirection.class)
    @DisplayName("reorder active layer into adjacent group")
    void reorderActiveLayerIntoGroup(LayerMoveDirection direction) {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);

        Layer innerLayer = createEmptyImageLayer(comp, "inner layer");
        LayerGroup innerGroup = new LayerGroup(comp, "Inner Group", List.of(innerLayer));
        innerGroup.createUI();
        holder.adder()
            .atIndex(1)
            .skipActivation()
            .add(innerGroup);
        comp.setDirty(false);
        // state: [layer 1, innerGroup(innerLayer), layer 2]

        Layer movedLayer = switch (direction) {
            case UP -> layer1;   // below innerGroup -> moves UP into its bottom
            case DOWN -> layer2; // above innerGroup -> moves DOWN into its top
        };
        movedLayer.activate();
        String editName = direction.getName();

        holder.reorderActiveLayer(direction);

        Layer[] expectedGroupLayers = switch (direction) {
            case UP -> new Layer[]{movedLayer, innerLayer};
            case DOWN -> new Layer[]{innerLayer, movedLayer};
        };
        Layer[] expectedHolderLayers = switch (direction) {
            case UP -> new Layer[]{innerGroup, layer2};
            case DOWN -> new Layer[]{layer1, innerGroup};
        };

        verifyUndoRedo(editName,
            () -> {
                assertLayersAndActive(movedLayer, layer1, innerGroup, layer2);
                assertThat(innerGroup).layersAre(innerLayer);
                assertThat(movedLayer).hasHolder(holder);
            },
            () -> {
                assertLayersAndActive(movedLayer, expectedHolderLayers);
                assertThat(innerGroup).layersAre(expectedGroupLayers);
                assertThat(movedLayer).hasHolder(innerGroup);
            });
    }

    @ParameterizedTest
    @EnumSource(Extreme.class)
    @DisplayName("move active layer to extreme")
    void moveActiveLayerToExtreme(Extreme dest) {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);
        Layer layer3 = addThirdLayer();
        // state: layer 1, layer 2, layer 3. Active: layer 3.
        layer2.activate(); // activate middle

        String historyName;
        Layer[] expectedLayers;

        switch (dest) {
            case TOP -> {
                holder.moveActiveLayerToTop();
                historyName = LayerMoveAction.LAYER_TO_TOP;
                expectedLayers = new Layer[]{layer1, layer3, layer2};
            }
            case BOTTOM -> {
                holder.moveActiveLayerToBottom();
                historyName = LayerMoveAction.LAYER_TO_BOTTOM;
                expectedLayers = new Layer[]{layer2, layer1, layer3};
            }
            default -> throw new IllegalStateException("Unexpected dest: " + dest);
        }

        verifyUndoRedo(historyName,
            () -> assertLayersAndActive(layer2, layer1, layer2, layer3),
            () -> assertLayersAndActive(layer2, expectedLayers));
    }

    @ParameterizedTest
    @EnumSource(Extreme.class)
    @DisplayName("move active layer to extreme is no-op at edge")
    void moveActiveLayerToExtremeNoOp(Extreme dest) {
        Layer edgeLayer = switch (dest) {
            case TOP -> {
                Layer top = holder.getLayer(1);
                top.activate(); // already at top
                holder.moveActiveLayerToTop();
                yield top;
            }
            case BOTTOM -> {
                Layer bottom = holder.getLayer(0);
                bottom.activate(); // already at bottom
                comp.setDirty(false);
                holder.moveActiveLayerToBottom();
                yield bottom;
            }
        };

        assertNothingChanged(edgeLayer);
    }

    @Test
    @DisplayName("convert visible layers to group")
    void convertVisibleLayersToGroup() {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);
        layer1.setVisible(false);

        holder.convertVisibleLayersToGroup();

        assertThat(holder)
            .hasNumLayers(2)
            .typeOfLayerNIs(1, LayerGroup.class);
        LayerGroup newGroup = (LayerGroup) holder.getLayer(1);
        String editName = History.getLastEditName();

        verifyUndoRedo(editName,
            () -> {
                assertLayersAndActive(layer2, layer1, layer2);
                assertThat(layer2).hasHolder(holder);
            },
            () -> {
                assertLayersAndActive(newGroup, layer1, newGroup);
                assertThat(newGroup)
                    .layersAre(layer2)
                    .hasHolder(holder);
                assertThat(layer2).hasHolder(newGroup);
            });
    }

    @Test
    @DisplayName("convert visible layers to group: none visible and non-contiguous")
    void convertVisibleLayersToGroupEdgeCases() {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);

        // no visible layers: no-op
        layer1.setVisible(false);
        layer2.setVisible(false);
        holder.convertVisibleLayersToGroup();
        assertNothingChanged(layer2);

        // non-contiguous visible layers: [layer 1 (visible), layer 2 (hidden), layer 3 (visible)]
        Layer layer3 = addThirdLayer();
        layer1.setVisible(true);
        layer3.setVisible(true);
        comp.setDirty(false);

        holder.convertVisibleLayersToGroup();

        assertThat(holder)
            .hasNumLayers(2)
            .typeOfLayerNIs(1, LayerGroup.class);
        LayerGroup newGroup = (LayerGroup) holder.getLayer(1);
        String editName = History.getLastEditName();

        verifyUndoRedo(editName,
            () -> assertLayersAndActive(layer3, layer1, layer2, layer3),
            () -> {
                assertLayersAndActive(newGroup, layer2, newGroup);
                assertThat(newGroup).layersAre(layer1, layer3);
            });
    }

    @Test
    @DisplayName("merge down preconditions and execution")
    void mergeDown() {
        Layer bottomLayer = holder.getLayer(0);
        Layer topLayer = holder.getLayer(1);

        // in the standard setup, only the top layer can be merged down
        assertThat(holder.canMergeDown(topLayer)).isTrue();
        assertThat(holder.canMergeDown(bottomLayer)).isFalse();

        // a hidden layer can't be merged down
        topLayer.setVisible(false);
        assertThat(holder.canMergeDown(topLayer)).isFalse();
        topLayer.setVisible(true);

        // the bottom layer must also be visible
        bottomLayer.setVisible(false);
        assertThat(holder.canMergeDown(topLayer)).isFalse();
        bottomLayer.setVisible(true);

        // insert a non-image layer between the two image layers
        Layer textLayer = TestLayers.createTextLayer(comp, "Text Layer");
        holder.adder()
            .atIndex(1)
            .add(textLayer);
        comp.setDirty(false);
        assertLayersAndActive(textLayer, bottomLayer, textLayer, topLayer);

        // can't merge down onto the text layer
        assertThat(holder.canMergeDown(topLayer)).isFalse();
        // the text layer can be merged down onto the bottom image layer
        assertThat(holder.canMergeDown(textLayer)).isTrue();

        // actually merge down
        holder.mergeDown(textLayer);

        verifyUndoRedo(GUIText.MERGE_DOWN,
            () -> assertLayersAndActive(textLayer, bottomLayer, textLayer, topLayer),
            () -> assertLayersAndActive(bottomLayer, bottomLayer, topLayer));
    }

    @Test
    @DisplayName("containment and active-layer holder queries")
    void containmentQueries() {
        Layer layer1 = holder.getLayer(0);
        Layer layer2 = holder.getLayer(1);

        assertThat(holder.hasDirectChild(layer1)).isTrue();
        assertThat(holder.contains(layer1)).isTrue();
        assertThat(holder.containsActiveLayer()).isTrue();
        assertThat(holder.isHolderOfActiveLayer()).isTrue();

        if (holder instanceof LayerGroup) {
            Layer bg = comp.getLayer(0);
            assertThat(holder.hasDirectChild(bg)).isFalse();
            assertThat(holder.contains(bg)).isFalse();

            // composition contains nested layers recursively, even though they aren't direct children
            assertThat(comp.hasDirectChild(layer2)).isFalse();
            assertThat(comp.contains(layer2)).isTrue();
            assertThat(comp.containsActiveLayer()).isTrue();
            assertThat(comp.isHolderOfActiveLayer()).isFalse();
        }
    }

    private Layer addThirdLayer() {
        Layer layer3 = createEmptyImageLayer(comp, "layer 3");
        holder.addLayerWithoutUI(layer3); // no history, and it becomes the active layer
        return layer3;
    }

    private void assertLayersAndActive(Layer activeLayer, Layer... layers) {
        assertThat(holder)
            .hasNumLayers(layers.length)
            .layersAre(layers);
        assertThat(comp).activeLayerIs(activeLayer);
    }

    private void assertLayersAndActive(String activeLayerName, String... layerNames) {
        assertThat(holder)
            .hasNumLayers(layerNames.length)
            .layerNamesAre(layerNames);
        assertThat(comp).activeLayerNameIs(activeLayerName);
    }

    // asserts that a no-op left the initial fixture state untouched
    private void assertNothingChanged(Layer expectedActiveLayer) {
        assertNothingChanged(expectedActiveLayer, 0);
    }

    private void assertNothingChanged(Layer expectedActiveLayer, int expectedEdits) {
        assertThat(comp)
            .isNotDirty()
            .activeLayerIs(expectedActiveLayer);
        assertThat(holder).layerNamesAre("layer 1", "layer 2");
        History.assertNumEditsIs(expectedEdits);
    }
}
