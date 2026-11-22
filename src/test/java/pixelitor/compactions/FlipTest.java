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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import pixelitor.Composition;
import pixelitor.TestComps;

import java.awt.Point;
import java.awt.Rectangle;

import static pixelitor.HistoryHelper.verifyUndoRedo;
import static pixelitor.assertions.PixelitorAssertions.assertThat;

@ParameterizedClass(name = "translation = {0}, sel = {1}, mask = {2}, #layers = {3}")
@MethodSource("instancesToTest")
@DisplayName("flip tests")
class FlipTest extends CompActionTestBase {
    @ParameterizedTest(name = "{0}")
    @EnumSource
    void flip(FlipDirection direction) {
        testActionWithUndoRedo(
            new Flip(direction),
            direction.getDisplayName(),
            flippedComp -> checkStateAfterFlip(flippedComp, direction));
    }

    private void checkStateAfterFlip(Composition flippedComp, FlipDirection direction) {
        Point expectedTranslation = calcFlippedTranslation(origTx, origTy, direction);
        Rectangle expectedSelection = withSelection.isTrue()
            ? calcFlippedSelection(origSelection, direction)
            : null;

        checkCompositionState(flippedComp, expectedTranslation, expectedSelection);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource
    void flipTwiceRestoresOriginalState(FlipDirection direction) {
        String editName = direction.getDisplayName();
        testActionWithUndoRedo(
            new Flip(direction),
            editName,
            flippedOnce -> checkStateAfterFlip(flippedOnce, direction));

        Composition flippedOnce = view.getComp();
        Composition flippedTwice = new Flip(direction).process(flippedOnce).join();
        assertThat(flippedTwice).isNotSameAs(flippedOnce);

        verifyUndoRedo(
            new String[]{editName, editName},
            () -> {
                Composition current = view.getComp();
                assertThat(current)
                    .isSameAs(flippedOnce)
                    .invariantsAreOK();
                checkStateAfterFlip(current, direction);
            },
            () -> {
                Composition current = view.getComp();
                assertThat(current)
                    .isSameAs(flippedTwice)
                    .invariantsAreOK();
                checkStateAfterDoubleFlip(current);
            }
        );
    }

    private void checkStateAfterDoubleFlip(Composition flippedTwice) {
        Point expectedTranslation = withTranslation.getExpectedValue();
        Rectangle expectedSelection = withSelection.isTrue() ? origSelection : null;

        checkCompositionState(flippedTwice, expectedTranslation, expectedSelection);
    }

    private void checkCompositionState(Composition comp,
                                       Point expectedTranslation,
                                       Rectangle expectedSelection) {
        assertThat(comp)
            .isDirty()
            .canvasSizeIs(TestComps.WIDTH, TestComps.HEIGHT)
            .hasNumLayers(layerCount.getCount())
            .activeLayerNameIs(origActiveLayerName)
            .allImageLayersAndMasksHaveSize(origImageWidth, origImageHeight)
            .allImageLayersAndMasksHaveTranslation(expectedTranslation)
            .allLayersHaveMask(withMask.isTrue())
            .hasSelection(withSelection.isTrue())
            .hasNoPath()
            .allLayerUIsAreOK();

        if (expectedSelection != null) {
            assertThat(comp).selectionBoundsIs(expectedSelection);
        }
    }

    private Point calcFlippedTranslation(int tx, int ty, FlipDirection direction) {
        // Reflecting x' = W - x maps [tx, tx + width] to [W - tx - width, W - tx]
        return switch (direction) {
            case HORIZONTAL -> new Point(TestComps.WIDTH - tx - origImageWidth, ty);
            case VERTICAL -> new Point(tx, TestComps.HEIGHT - ty - origImageHeight);
        };
    }

    private static Rectangle calcFlippedSelection(Rectangle sel, FlipDirection direction) {
        return switch (direction) {
            case HORIZONTAL -> new Rectangle(
                TestComps.WIDTH - sel.x - sel.width,
                sel.y,
                sel.width,
                sel.height);
            case VERTICAL -> new Rectangle(
                sel.x,
                TestComps.HEIGHT - sel.y - sel.height,
                sel.width,
                sel.height);
        };
    }
}
