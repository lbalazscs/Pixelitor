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
import org.junit.jupiter.params.provider.EnumSource;
import pixelitor.Composition;
import pixelitor.TestComps;
import pixelitor.UnitTestEnv;
import pixelitor.compactions.Outsets;
import pixelitor.filters.painters.TextSettings;
import pixelitor.history.ContentLayerMoveEdit;
import pixelitor.history.History;
import pixelitor.testutils.WithMask;
import pixelitor.utils.Rnd;

import java.awt.Shape;

import static pixelitor.assertions.PixelitorAssertions.assertThat;

@ParameterizedClass(name = "mask = {0}")
@EnumSource(WithMask.class)
@DisplayName("text layer tests")
@TestMethodOrder(MethodOrderer.Random.class)
class TextLayerTest {
    private TextLayer layer;
    private Composition comp;
    private IconUpdateChecker iconChecker;

    @Parameter
    private WithMask withMask;

    @BeforeAll
    static void beforeAllTests() {
        UnitTestEnv.init();
    }

    @BeforeEach
    void beforeEachTest() {
        comp = TestComps.createEmptyComp("TextLayerTest");
        layer = TestLayers.createTextLayer(comp, "Text Layer");
        layer.updateLayerName();
        comp.add(layer);

        withMask.configure(layer);
        iconChecker = new IconUpdateChecker(layer);

        assertThat(comp)
            .hasNumLayers(1)
            .invariantsAreOK();
        History.clear();
    }

    @AfterEach
    void afterEachTest() {
        assertThat(comp).invariantsAreOK();
    }

    @Test
    void replaceWithRasterized() {
        checkBeforeRasterizationState();

        layer.replaceWithRasterized();
        checkAfterRasterizationState();
        History.assertNumEditsIs(1);

        History.undo("Rasterize Text Layer");
        checkBeforeRasterizationState();

        History.redo("Rasterize Text Layer");
        checkAfterRasterizationState();

        // the layer icon is updated when rasterizing, but not
        // through an external updateLayerIconImageAsync call
        iconChecker.verifyNoUpdates();
    }

    private void checkBeforeRasterizationState() {
        assertThat(comp)
            .hasNumLayers(1)
            .typeOfLayerNIs(0, TextLayer.class);
        assertThat(layer)
            .hasUI()
            .hasMask(withMask.isTrue())
            .hasMaskUI(withMask.isTrue());
    }

    private void checkAfterRasterizationState() {
        assertThat(comp)
            .hasNumLayers(1)
            .typeOfLayerNIs(0, ImageLayer.class);

        // the original layer was discarded, and its mask transferred
        assertThat(layer)
            .hasNoUI()
            .hasNoMask();

        // the rasterized layer has a mask if the original had one
        assertThat((ImageLayer) comp.getActiveLayer())
            .hasUI()
            .hasMask(withMask.isTrue())
            .hasMaskUI(withMask.isTrue());
    }

    @Test
    void getTextShape() {
        Shape textShape = layer.getTextShape();
        assertThat(textShape).isNotNull();
    }

    @Test
    void enlargeCanvas() {
        layer.enlargeCanvas(new Outsets(5, 10, 5, 5));

        iconChecker.verifyNoUpdates();
    }

    @Test
    void createMovementEdit() {
        ContentLayerMoveEdit edit = layer.createMovementEdit(5, 5);

        assertThat(edit).isNotNull();
        iconChecker.verifyNoUpdates();
    }

    @Test
    void commitSettings() {
        TextSettings oldSettings = layer.getSettings();
        String oldText = oldSettings.getText();
        String expectedOldName = TextLayer.nameFromText(oldText);

        assertThat(layer).hasName(expectedOldName);
        String newText = Rnd.createRandomString(10);
        String expectedNewName = TextLayer.nameFromText(newText);

        TextSettings newSettings = oldSettings.copy().withText(newText);
        layer.applySettings(newSettings);
        layer.commitSettings(oldSettings);

        assertThat(layer)
            .textIs(newText)
            .hasName(expectedNewName);
        History.assertNumEditsIs(1);

        History.undo("Edit Text Layer");
        assertThat(layer)
            .textIs(oldText)
            .hasName(expectedOldName);

        History.redo("Edit Text Layer");
        assertThat(layer)
            .textIs(newText)
            .hasName(expectedNewName);

        iconChecker.verifyNoUpdates();
    }
}
