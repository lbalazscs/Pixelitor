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
import org.junit.jupiter.params.Parameter;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import pixelitor.*;
import pixelitor.history.History;
import pixelitor.history.LayerOpacityEdit;
import pixelitor.history.PixelitorEdit;
import pixelitor.layers.LayerMaskActions.ToggleMaskEnabledAction;
import pixelitor.layers.LayerMaskActions.ToggleMaskLinkedAction;
import pixelitor.testutils.WithMask;

import java.awt.Dimension;
import java.awt.Rectangle;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static pixelitor.HistoryHelper.assertHistoryEditsAre;
import static pixelitor.HistoryHelper.verifyUndoRedo;
import static pixelitor.assertions.PixelitorAssertions.assertThat;
import static pixelitor.layers.BlendingMode.*;
import static pixelitor.layers.TestLayers.createEmptyImageLayer;

/**
 * Tests the functionality common to all Layer subclasses.
 */
@ParameterizedClass(name = "class = {0}, with mask = {1}")
@MethodSource("instancesToTest")
@DisplayName("layer tests")
@TestMethodOrder(MethodOrderer.Random.class)
class LayerTest {
    private Composition comp;
    private Layer layer;  // the primary tested layer
    private ImageLayer layer2; // a secondary layer for context

    @Parameter(0)
    private Class<? extends Layer> layerClass;

    @Parameter(1)
    private WithMask withMask;

    private IconUpdateChecker iconChecker;

    static Stream<Arguments> instancesToTest() {
        return TestUtils.combinations(List.of(
            ImageLayer.class,
            TextLayer.class,
            ShapesLayer.class,
            GradientFillLayer.class,
            ColorFillLayer.class,
            SmartObject.class,
            AdjustmentLayer.class,
            SmartFilter.class,
            LayerGroup.class
        ), List.of(WithMask.NO, WithMask.YES));
    }

    @BeforeAll
    static void beforeAllTests() {
        UnitTestEnv.init(true);
    }

    @BeforeEach
    void beforeEachTest() {
        comp = TestComps.createEmptyComp("LayerTest");
        layer = TestLayers.createLayer(layerClass, comp);

        // Add the layer to the new composition.
        // For smart filters, their owning smart object will be added.
        comp.addLayerWithoutUI(layer.getTopLevelLayer());

        layer2 = createEmptyImageLayer(comp, "LayerTest layer 2");
        comp.addLayerWithoutUI(layer2);

        withMask.configure(layer);
        iconChecker = new IconUpdateChecker(layer);

        comp.setActiveLayer(layer, false, null);

        assertThat(comp)
            .hasNumLayers(2)
            .activeLayerIs(layer)
            .invariantsAreOK();
        assertThat(layer).hasName(TestLayers.DEFAULT_LAYER_NAME);

        History.clear();
    }

    @AfterEach
    void afterEachTest() {
        assertThat(comp).invariantsAreOK();
        HistoryHelper.verifyAndClearHistory();
    }

    @Test
    void hidingAndShowing() {
        String hideEditName = "Hide " + layer.getTypeString();
        String showEditName = "Show " + layer.getTypeString();

        checkShown(layer);

        // hide the layer
        layer.setVisible(false, true, true);
        verifyUndoRedo(hideEditName,
            () -> checkShown(layer),
            () -> checkHidden(layer));

        // setting the same visibility should be a no-op
        layer.setVisible(false, true, true);
        assertHistoryEditsAre(hideEditName);

        // show hidden layer again
        layer.setVisible(true, true, true);
        verifyUndoRedo(new String[]{hideEditName, showEditName},
            () -> checkHidden(layer),
            () -> checkShown(layer));

        // setting the same visibility should be a no-op
        layer.setVisible(true, true, true);
        assertHistoryEditsAre(hideEditName, showEditName);

        iconChecker.verifyNoUpdates();
    }

    @Test
    void isolating() {
        if (layer instanceof SmartFilter) {
            return; // smart filters can't be isolated
        }

        checkShown(layer);
        checkShown(layer2);

        layer.isolate(); // isolate the primary layer

        checkShown(layer);
        checkHidden(layer2); // other layers should be hidden
        assertHistoryEditsAre("Isolate");

        layer.isolate(); // toggle isolation off, this is an undo

        checkShown(layer);
        checkShown(layer2);
        assertHistoryEditsAre("Isolate");

        History.redo("Isolate");
        checkShown(layer);
        checkHidden(layer2);

        iconChecker.verifyNoUpdates();
    }

    private static void checkShown(Layer layer) {
        assertThat(layer)
            .isVisible()
            .uiIsVisible();
    }

    private static void checkHidden(Layer layer) {
        assertThat(layer)
            .isNotVisible()
            .uiIsNotVisible();
    }

    @Test
    void duplicating() {
        String origName = TestLayers.DEFAULT_LAYER_NAME;

        // configure non-default properties to verify they are copied
        layer.setVisible(false);
        layer.setOpacity(0.5f);
        layer.setBlendingMode(DIFFERENCE);
        if (withMask.isTrue()) {
            layer.setMaskEnabled(false, false);
            layer.getMask().setLinked(false, false);
        }

        Layer copy1 = verifyCopy(layer, CopyOptions.duplicateLayer(), origName + " copy", withMask.isTrue());
        Layer copy2 = verifyCopy(copy1, CopyOptions.duplicateLayer(), origName + " copy 2", withMask.isTrue());
        verifyCopy(copy2, CopyOptions.duplicateLayer(), origName + " copy 3", withMask.isTrue());

        // in this case the name shouldn't change
        verifyCopy(layer, CopyOptions.fullStateBackup(), origName, withMask.isTrue());

        if (withMask.isTrue()) {
            verifyCopy(layer, CopyOptions.duplicateLayer().withoutMask(), origName + " copy", false);
        }

        if (layer.isTopLevel()) {
            Composition otherComp = Composition.createEmpty(TestComps.WIDTH, TestComps.HEIGHT, ImageMode.RGB);
            otherComp.setName("other");
            otherComp.initDebugName();
            Layer copyInOtherComp = layer.copy(CopyOptions.duplicateLayer(), otherComp);
            assertSame(otherComp, copyInOtherComp.getComp());
            assertSame(copyInOtherComp, otherComp.getActiveLayer());
        }

        History.assertNumEditsIs(0);
        iconChecker.verifyUpdateCounts(0, withMask.isTrue() ? 1 : 0);
    }

    private Layer verifyCopy(Layer source, CopyOptions copyOptions, String expectedName, boolean expectMask) {
        Layer copy = source.copy(copyOptions, comp);
        assertNotSame(source, copy);
        assertSame(comp, copy.getComp());

        copy.createUI();
        assertThat(copy)
            .hasName(expectedName)
            .isInstanceOf(layer.getClass())
            .isVisible(source.isVisible())
            .hasOpacity(source.getOpacity())
            .hasBlendingMode(source.getBlendingMode())
            .hasMask(expectMask);

        if (expectMask) {
            assertNotSame(source.getMask(), copy.getMask());
            assertSame(copy, copy.getMask().getOwner());
            assertEquals(source.isMaskEnabled(), copy.isMaskEnabled());
            assertEquals(source.getMask().isLinked(), copy.getMask().isLinked());
        }

        return copy;
    }

    @Test
    void changingOpacity() {
        float oldValue = 1.0f;
        float newValue = 0.7f;
        assertThat(layer).isOpaque();

        // change the opacity of the layer
        layer.setOpacity(newValue, true, true);

        PixelitorEdit lastEdit = History.getLastEdit();
        assertThat(lastEdit).isInstanceOf(LayerOpacityEdit.class);
        assertSame(layer, ((LayerOpacityEdit) lastEdit).getLayer());

        verifyUndoRedo("Layer Opacity Change",
            () -> assertThat(layer).hasOpacity(oldValue),
            () -> assertThat(layer).hasOpacity(newValue));

        // setting the same opacity should be a no-op
        layer.setOpacity(newValue, true, true);
        assertHistoryEditsAre("Layer Opacity Change");

        iconChecker.verifyNoUpdates();
    }

    @Test
    void changingBlendingMode() {
        BlendingMode initialMode = layerClass == LayerGroup.class
            ? PASS_THROUGH : NORMAL;

        assertThat(layer).hasBlendingMode(initialMode);

        layer.setBlendingMode(DIFFERENCE, true, true);
        verifyUndoRedo("Blending Mode Change",
            () -> assertThat(layer).hasBlendingMode(initialMode),
            () -> assertThat(layer).hasBlendingMode(DIFFERENCE));

        // setting the same blending mode should be a no-op
        layer.setBlendingMode(DIFFERENCE, true, true);
        assertHistoryEditsAre("Blending Mode Change");

        // LayerGroup updates its icon on the initial change, undo, and redo
        int expectedLayerIconUpdates = layerClass == LayerGroup.class ? 3 : 0;
        iconChecker.verifyOnlyLayerUpdated(expectedLayerIconUpdates);
    }

    @Test
    void renaming() {
        String initialName = TestLayers.DEFAULT_LAYER_NAME;
        String newName = "newName";
        String editName = "Rename Layer to \"" + newName + "\"";
        assertThat(layer).hasName(initialName);

        // rename the layer
        layer.setName(newName, true);
        verifyUndoRedo(editName,
            () -> checkName(initialName),
            () -> checkName(newName));

        // renaming to the same name should be a no-op
        layer.setName(newName, true);
        assertHistoryEditsAre(editName);

        iconChecker.verifyNoUpdates();
    }

    private void checkName(String newName) {
        assertThat(layer).hasName(newName).hasUiName(newName);
    }

    @Test
    void activatingProgrammatically() {
        assertThat(layer).isActive();
        assertThat(layer2).isNotActive();

        layer2.activate(); // doesn't add history
        assertThat(layer2).isActive();
        assertThat(layer).isNotActive();
        assertThat(comp).activeLayerIs(layer2);

        layer.activate();
        assertThat(layer).isActive();
        assertThat(layer2).isNotActive();
        assertThat(comp).activeLayerIs(layer);

        History.assertNumEditsIs(0);
        iconChecker.verifyNoUpdates();
    }

    @Test
    void activatingWithHistory() {
        assertThat(layer).isActive();
        assertThat(layer2).isNotActive();

        comp.setActiveLayer(layer2, true, "Layer Selection Change");
        verifyUndoRedo("Layer Selection Change",
            () -> {
                assertThat(layer).isActive();
                assertThat(layer2).isNotActive();
                assertThat(comp).activeLayerIs(layer);
            },
            () -> {
                assertThat(layer2).isActive();
                assertThat(layer).isNotActive();
                assertThat(comp).activeLayerIs(layer2);
            });

        iconChecker.verifyNoUpdates();
    }

    @Test
    void resizing() {
        Dimension origSize = comp.getCanvas().getSize();

        resizeLayerAndCanvas(origSize);
        resizeLayerAndCanvas(new Dimension(30, 25));
        resizeLayerAndCanvas(new Dimension(25, 30));
        resizeLayerAndCanvas(new Dimension(10, 1));
        resizeLayerAndCanvas(new Dimension(1, 10));
        resizeLayerAndCanvas(origSize);

        History.assertNumEditsIs(0);
        iconChecker.verifyNoUpdates();
    }

    // resizing is normally handled at the Composition level, so the
    // canvas must be updated together with the layer between resizes
    private void resizeLayerAndCanvas(Dimension newSize) {
        layer.resize(newSize).join();
        comp.getCanvas().resize(newSize.width, newSize.height, comp.getView(), false);
    }

    @Test
    void changingStackIndex() {
        Layer topLevelLayer = layer.getTopLevelLayer();
        assertThat(comp).layersAre(topLevelLayer, layer2);

        topLevelLayer.reorderTopLevelLayer(1);
        verifyUndoRedo("Layer Reordering",
            () -> assertThat(comp).layersAre(topLevelLayer, layer2),
            () -> assertThat(comp).layersAre(layer2, topLevelLayer));

        // reordering to the current index should be a no-op
        topLevelLayer.reorderTopLevelLayer(1);
        assertHistoryEditsAre("Layer Reordering");

        iconChecker.verifyNoUpdates();
    }

    @Test
    void addingMask() {
        if (withMask.isTrue()) {
            return; // only test adding if no mask exists initially
        }

        // set up a dummy selection for mask types that require it
        comp.createSelectionFrom(new Rectangle(1, 1, 2, 2));
        for (MaskInitMethod initMethod : MaskInitMethod.values()) {
            assertThat(layer).hasNoMask().hasNoMaskUI().isNotEditingMask();
            assertThat(comp).hasSelection();

            layer.addMask(initMethod);

            String expectedEditName = initMethod.needsSelection()
                ? "Layer Mask from Selection"
                : "Add Layer Mask";
            verifyUndoRedo(expectedEditName,
                () -> {
                    assertThat(layer).hasNoMask().hasNoMaskUI().isNotEditingMask();
                    assertThat(comp).hasSelection();
                },
                () -> {
                    assertThat(layer)
                        .hasMask()
                        .hasMaskUI()
                        .maskIsEnabled()
                        .maskIsLinked()
                        .isEditingMask();
                    assertThat(comp).hasSelection(!initMethod.needsSelection());
                });

            // undo again to reset state for the next mask type in the loop
            History.undo(expectedEditName);
            assertThat(layer).hasNoMask().hasNoMaskUI().isNotEditingMask();
            assertThat(comp).hasSelection();

            iconChecker.verifyNoUpdates();
        }
    }

    @Test
    void deletingMask() {
        if (withMask.isFalse()) {
            return;  // only test deleting if a mask exists
        }

        comp.setMaskViewMode(MaskViewMode.EDIT_MASK, layer);
        assertThat(layer).hasMask().hasMaskUI().isEditingMask();

        layer.deleteMask(true);
        verifyUndoRedo("Delete Layer Mask",
            () -> assertThat(layer).hasMask().hasMaskUI().isEditingMask(),
            () -> assertThat(layer).hasNoMask().hasNoMaskUI().isNotEditingMask());

        iconChecker.verifyNoUpdates();
    }

    @Test
    void togglingMaskEnabled() {
        if (withMask.isFalse()) {
            return; // only test if a mask exists
        }
        var action = new ToggleMaskEnabledAction(layer);
        checkMaskIsEnabled(action);

        // disable the layer mask
        layer.setMaskEnabled(false, true);
        verifyUndoRedo("Disable Layer Mask",
            () -> checkMaskIsEnabled(action),
            () -> checkMaskIsDisabled(action));
        iconChecker.verifyUpdateCounts(0, 3);

        // setting the same enabled state should be a no-op
        layer.setMaskEnabled(false, true);
        assertHistoryEditsAre("Disable Layer Mask");

        // now test enabling the layer mask
        layer.setMaskEnabled(true, true);
        verifyUndoRedo(new String[]{"Disable Layer Mask", "Enable Layer Mask"},
            () -> checkMaskIsDisabled(action),
            () -> checkMaskIsEnabled(action));
        iconChecker.verifyUpdateCounts(0, 6);
    }

    private void checkMaskIsEnabled(ToggleMaskEnabledAction action) {
        assertThat(layer).hasMask().maskIsEnabled();
        assertThat(action).textIs("Disable"); // the next possible action
    }

    private void checkMaskIsDisabled(ToggleMaskEnabledAction action) {
        assertThat(layer).hasMask().maskIsDisabled();
        assertThat(action).textIs("Enable"); // the next possible action
    }

    @Test
    void linkingMask() {
        if (withMask.isFalse()) {
            return; // only test if a mask exists
        }
        var linkAction = new ToggleMaskLinkedAction(layer);
        checkMaskIsLinked(linkAction);

        // unlink the layer mask
        layer.getMask().setLinked(false, true);
        verifyUndoRedo("Unlink Layer Mask",
            () -> checkMaskIsLinked(linkAction),
            () -> checkMaskIsNotLinked(linkAction));

        // now link back the layer mask
        layer.getMask().setLinked(true, true);
        verifyUndoRedo(new String[]{"Unlink Layer Mask", "Link Layer Mask"},
            () -> checkMaskIsNotLinked(linkAction),
            () -> checkMaskIsLinked(linkAction));

        iconChecker.verifyNoUpdates();
    }

    private void checkMaskIsLinked(ToggleMaskLinkedAction linkAction) {
        assertThat(layer).maskIsLinked();
        assertThat(linkAction).textIs("Unlink"); // the next possible action
        assertSame(layer.getMask(), layer.getLinked());
    }

    private void checkMaskIsNotLinked(ToggleMaskLinkedAction linkAction) {
        assertThat(layer).maskIsNotLinked();
        assertThat(linkAction).textIs("Link"); // the next possible action
        assertNull(layer.getLinked());
    }

    @Test
    void editingMask() {
        if (withMask.isFalse()) {
            return; // only test if a mask exists
        }

        assertThat(layer).isNotEditingMask();
        assertSame(layer.getMask(), layer.getLinked());

        layer.setEditingMask(true);
        assertThat(layer).isEditingMask();
        assertNull(layer.getLinked());

        layer.setEditingMask(false);
        assertThat(layer).isNotEditingMask();
        assertSame(layer.getMask(), layer.getLinked());

        iconChecker.verifyNoUpdates();
        History.assertNumEditsIs(0);
    }
}
