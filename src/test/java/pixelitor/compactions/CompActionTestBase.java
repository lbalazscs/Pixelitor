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

package pixelitor.compactions;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.Parameter;
import org.junit.jupiter.params.provider.Arguments;
import pixelitor.*;
import pixelitor.gui.View;
import pixelitor.history.History;
import pixelitor.testutils.LayerCount;
import pixelitor.testutils.WithMask;
import pixelitor.testutils.WithSelection;
import pixelitor.testutils.WithTranslation;

import java.awt.Rectangle;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static pixelitor.assertions.PixelitorAssertions.assertThat;

/**
 * Abstract base class for {@link CompAction} unit tests.
 */
@TestMethodOrder(MethodOrderer.Random.class)
abstract class CompActionTestBase {
    protected Composition origComp;
    protected View view;

    protected Rectangle origSelection;
    protected int origTx;
    protected int origTy;
    protected int origImageWidth;
    protected int origImageHeight;
    protected String origActiveLayerName;

    @Parameter(0)
    protected WithTranslation withTranslation;

    @Parameter(1)
    protected WithSelection withSelection;

    @Parameter(2)
    protected WithMask withMask;

    @Parameter(3)
    protected LayerCount layerCount;

    static Stream<Arguments> instancesToTest() {
        return TestUtils.combinations(
            List.of(WithTranslation.NO, WithTranslation.YES),
            List.of(WithSelection.NO, WithSelection.YES),
            List.of(WithMask.NO, WithMask.YES),
            List.of(LayerCount.ONE, LayerCount.TWO)
        );
    }

    @BeforeAll
    static void beforeAllBaseTests() {
        UnitTestEnv.init(true);
    }

    @BeforeEach
    void beforeEachTest() {
        origTx = withTranslation.getExpectedTx();
        origTy = withTranslation.getExpectedTy();
        origImageWidth = TestComps.WIDTH - origTx;
        origImageHeight = TestComps.HEIGHT - origTy;

        origComp = TestComps.createComp(getClass().getSimpleName(), 2, true);
        assertThat(origComp)
            .hasName(getClass().getSimpleName())
            .hasNumLayers(2)
            .layerNamesAre("layer 1", "layer 2")
            .activeLayerNameIs("layer 2")
            .doesNotHaveSelection()
            .firstLayerHasMask()
            .secondLayerHasMask();

        withTranslation.configure(origComp);
        withSelection.configure(origComp);
        withMask.configure(origComp);
        layerCount.configure(origComp);

        origActiveLayerName = origComp.getActiveLayer().getName();
        if (withSelection.isTrue()) {
            origSelection = WithSelection.SELECTION_SHAPE;
        }
        History.clear();
        view = origComp.getView();

        checkOriginalState();
    }

    @AfterEach
    void afterEachTest() {
        HistoryHelper.verifyAndClearHistory();
    }

    protected void checkOriginalState() {
        assertThat(origComp)
            .isSameAs(view.getComp())
            .canvasSizeIs(TestComps.WIDTH, TestComps.HEIGHT)
            .hasNumLayers(layerCount.getCount())
            .activeLayerNameIs(origActiveLayerName)
            .allImageLayersAndMasksHaveSize(origImageWidth, origImageHeight)
            .allImageLayersAndMasksHaveTranslation(withTranslation.getExpectedValue())
            .allLayersHaveMask(withMask.isTrue())
            .hasSelection(withSelection.isTrue())
            .hasNoPath()
            .allLayerUIsAreOK()
            .invariantsAreOK();

        if (withSelection.isTrue()) {
            assertThat(origComp).selectionBoundsIs(origSelection);
        }
    }

    protected void testNoOpAction(CompAction action) {
        Composition result = action.process(origComp).join();
        assertThat(result).isSameAs(origComp);
        HistoryHelper.assertNoEditWasAdded();
        checkOriginalState();
    }

    protected void testActionWithUndoRedo(CompAction action,
                                          String editName,
                                          Consumer<Composition> postActionChecker) {
        Composition result = action.process(origComp).join();
        assertThat(result).isNotSameAs(origComp);

        HistoryHelper.verifyUndoRedo(
            editName,
            this::checkOriginalState,
            () -> {
                Composition current = view.getComp();
                assertThat(current)
                    .isSameAs(result)
                    .invariantsAreOK();
                postActionChecker.accept(current);
            }
        );
    }
}
