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
import pixelitor.Composition;
import pixelitor.HistoryHelper;
import pixelitor.TestComps;
import pixelitor.UnitTestEnv;
import pixelitor.history.History;

import java.util.ArrayList;
import java.util.List;

import static pixelitor.assertions.PixelitorAssertions.assertThat;

@DisplayName("layer group tests")
@TestMethodOrder(MethodOrderer.Random.class)
class LayerGroupTest {
    private Composition comp;
    private LayerGroup group;
    private Layer layer1, layer2, layer3, layer4;

    @BeforeAll
    static void beforeAllTests() {
        UnitTestEnv.init();
    }

    @BeforeEach
    void beforeEachTest() {
        // create a composition with two layers and no masks
        comp = TestComps.createComp("LayerGroupTest", 2, false);
        layer1 = comp.getLayer(0); // "layer 1"
        layer2 = comp.getLayer(1); // "layer 2", the active layer by default

        assertThat(comp)
            .hasNumLayers(2)
            .layerNamesAre("layer 1", "layer 2")
            .activeLayerIs(layer2)
            .invariantsAreOK();

        // create a group with two layers
        layer3 = TestLayers.createEmptyImageLayer(comp, "layer 3");
        layer4 = TestLayers.createEmptyImageLayer(comp, "layer 4");

        String groupName = "Test Group";
        group = new LayerGroup(comp, groupName, List.of(layer3, layer4));
        assertThat(layer3).hasHolder(group);
        assertThat(layer4).hasHolder(group);

        assertThat(group)
            .hasName(groupName)
            .isOpaque()
            .isVisible()
            .hasBlendingMode(BlendingMode.PASS_THROUGH)
            .isPassThrough()
            .hasNumLayers(2)
            .layersAre(layer3, layer4)
            .isNotRasterizable()
            .isNotConvertibleToSmartObject();

        comp.addLayerWithoutUI(group);
        group.activate();

        assertThat(comp)
            .hasNumLayers(3)
            .layerNamesAre("layer 1", "layer 2", groupName)
            .activeLayerIs(group)
            .invariantsAreOK();

        assertThat(group).hasHolder(comp);

        History.clear();
    }

    @AfterEach
    void afterEachTest() {
        assertThat(comp).invariantsAreOK();
    }

    @Test
    @DisplayName("Set blending mode changes pass-through status")
    void testSetBlendingMode() {
        // change to Normal (non-pass-through)
        group.setBlendingMode(BlendingMode.NORMAL, true, true);
        HistoryHelper.assertHistoryEditsAre("Blending Mode Change");
        assertThat(group)
            .hasBlendingMode(BlendingMode.NORMAL)
            .isNotPassThrough()
            .isRasterizable() // should now be rasterizable
            .isConvertibleToSmartObject(); // should now be convertible

        // change back to Pass Through
        History.undo("Blending Mode Change");
        assertThat(group)
            .hasBlendingMode(BlendingMode.PASS_THROUGH)
            .isPassThrough()
            .isNotRasterizable()
            .isNotConvertibleToSmartObject();

        History.redo("Blending Mode Change");
        assertThat(group)
            .hasBlendingMode(BlendingMode.NORMAL)
            .isNotPassThrough()
            .isRasterizable()
            .isConvertibleToSmartObject();
    }

    @Test
    @DisplayName("Delete only layer in group makes group active")
    void testDeleteOnlyLayer() {
        // modify setup: create group with only one layer
        comp = TestComps.createComp("SingleLayerGroupTest", 1, false); // Comp with layer1
        layer1 = comp.getLayer(0);
        layer3 = TestLayers.createEmptyImageLayer(comp, "layer 3");
        group = new LayerGroup(comp, "Single Layer Group", new ArrayList<>(List.of(layer3)));
        comp.addLayerWithoutUI(group);
        group.activate(); // activate group first
        layer3.activate(); // then activate the layer inside

        assertThat(comp).hasNumLayers(2).layerNamesAre("layer 1", "Single Layer Group").activeLayerIs(layer3);
        assertThat(group).hasNumLayers(1).layersAre(layer3);
        History.clear();

        // Delete the only layer (layer3)
        group.deleteLayer(layer3, true);
        HistoryHelper.assertHistoryEditsAre("Delete " + layer3.getName());
        assertThat(group).isEmpty();
        assertThat(comp)
            .activeLayerIs(group) // active layer should become the group itself
            .invariantsAreOK();

        History.undo("Delete " + layer3.getName());
        assertThat(group)
            .hasNumLayers(1)
            .layersAre(layer3);
        assertThat(comp)
            .activeLayerIs(layer3) // active layer restored
            .invariantsAreOK();

        History.redo("Delete " + layer3.getName());
        assertThat(group).isEmpty();
        assertThat(comp)
            .activeLayerIs(group)
            .invariantsAreOK();
    }

    @Test
    @DisplayName("Ungroup moves layers to parent holder and preserves active layer")
    void testUngroup() {
        // precondition: comp has layer1, layer2, group(layer3, layer4). Group is active.
        int groupIndex = comp.indexOf(group);
        assertThat(groupIndex).isEqualTo(2);
        assertThat(comp)
            .hasNumLayers(3)
            .layerNamesAre("layer 1", "layer 2", "Test Group");
        assertThat(group)
            .layersAre(layer3, layer4);

        // activate a layer inside the group
        layer4.activate();
        assertThat(comp).activeLayerIs(layer4);

        // ungroup
        group.ungroup();
        HistoryHelper.assertHistoryEditsAre("Ungrouping");
        assertThat(comp)
            .hasNumLayers(4)
            .layerNamesAre("layer 1", "layer 2", "layer 3", "layer 4")
            .activeLayerIs(layer4) // active layer preserved
            .invariantsAreOK();
        assertThat(layer3).hasHolder(comp);
        assertThat(layer4).hasHolder(comp);

        History.undo("Ungrouping");
        assertThat(comp)
            .hasNumLayers(3)
            .layerNamesAre("layer 1", "layer 2", "Test Group")
            .layersAre(layer1, layer2, group) // group is back at index 2
            .activeLayerIs(layer4) // still active (inside group)
            .invariantsAreOK();
        assertThat(group).layersAre(layer3, layer4);
        assertThat(layer3).hasHolder(group);
        assertThat(layer4).hasHolder(group);

        History.redo("Ungrouping");
        assertThat(comp)
            .hasNumLayers(4)
            .layerNamesAre("layer 1", "layer 2", "layer 3", "layer 4")
            .activeLayerIs(layer4) // active layer preserved
            .invariantsAreOK();
        assertThat(layer3).hasHolder(comp);
        assertThat(layer4).hasHolder(comp);
    }

    @Test
    @DisplayName("Duplicate layer group copies the group and its contents")
    void testDuplicateLayerGroup() {
        // precondition: comp has layer1, layer2, group(layer3, layer4). Group is active.
        assertThat(comp).hasNumLayers(3).activeLayerIs(group);

        // duplicate the active layer (which is the group)
        comp.duplicateActiveLayer();
        HistoryHelper.assertHistoryEditsAre("Duplicate Layer");

        // assertions after duplicate
        assertThat(comp).hasNumLayers(4);
        LayerGroup groupCopy = (LayerGroup) comp.getLayer(3); // added on top

        assertThat(groupCopy)
            .hasName("Test Group copy")
            .hasNumLayers(2)
            .hasHolder(comp)
            .hasOpacity(group.getOpacity()) // properties copied
            .isVisible(group.isVisible())
            .hasBlendingMode(group.getBlendingMode())
            .isActive(); // duplicate becomes active

        Layer layer3Copy = groupCopy.getLayer(0);
        Layer layer4Copy = groupCopy.getLayer(1);

        // check copied layers properties using custom assertions
        assertThat(layer3Copy)
            .isInstanceOf(ImageLayer.class)
            .hasName("layer 3 copy")
            .hasHolder(groupCopy);
        assertThat(layer4Copy)
            .isInstanceOf(ImageLayer.class)
            .hasName("layer 4 copy")
            .hasHolder(groupCopy);

        // overall composition state
        assertThat(comp)
            .layersAre(layer1, layer2, group, groupCopy)
            .activeLayerIs(groupCopy)
            .invariantsAreOK();

        History.undo("Duplicate Layer");
        assertThat(comp)
            .hasNumLayers(3)
            .layerNamesAre("layer 1", "layer 2", "Test Group")
            .activeLayerIs(group) // original group active again
            .invariantsAreOK();

        History.redo("Duplicate Layer");
        assertThat(comp)
            .hasNumLayers(4)
            .layerNamesAre("layer 1", "layer 2", "Test Group", "Test Group copy");

        // verify the duplicated group again after redo
        groupCopy = (LayerGroup) comp.getLayer(3);
        assertThat(comp)
            .activeLayerIs(groupCopy) // active again
            .invariantsAreOK();

        assertThat(groupCopy)
            .hasNumLayers(2)
            .hasName("Test Group copy")
            .hasHolder(comp);
        assertThat(groupCopy.getLayer(0))
            .hasName("layer 3 copy")
            .hasHolder(groupCopy);
        assertThat(groupCopy.getLayer(1))
            .hasName("layer 4 copy")
            .hasHolder(groupCopy);
    }
}
