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
import pixelitor.HistoryHelper;
import pixelitor.TestComps;

import java.awt.Point;
import java.awt.Rectangle;

import static pixelitor.assertions.PixelitorAssertions.assertThat;
import static pixelitor.compactions.QuadrantAngle.*;

@ParameterizedClass(name = "translation = {0}, sel = {1}, mask = {2}, #layers = {3}")
@MethodSource("instancesToTest")
@DisplayName("rotate tests")
class RotateTest extends CompActionTestBase {

    @ParameterizedTest(name = "{0}")
    @EnumSource
    void rotate(QuadrantAngle angle) {
        testActionWithUndoRedo(
            new Rotate(angle),
            angle.getDisplayName(),
            rotatedComp -> checkStateAfterRotate(rotatedComp, angle));
    }

    @ParameterizedTest(name = "{0} then inverse")
    @EnumSource
    void rotateAndReverse(QuadrantAngle angle) {
        QuadrantAngle inverse = switch (angle) {
            case ANGLE_90 -> ANGLE_270;
            case ANGLE_180 -> ANGLE_180;
            case ANGLE_270 -> ANGLE_90;
        };

        Composition rotated = new Rotate(angle).process(origComp).join();
        assertThat(rotated).isNotSameAs(origComp);
        HistoryHelper.verifyUndoRedo(
            new String[]{angle.getDisplayName()},
            this::checkOriginalState,
            () -> {
                Composition current = view.getComp();
                assertThat(current)
                    .isSameAs(rotated)
                    .invariantsAreOK();
                checkStateAfterRotate(current, angle);
            }
        );

        Composition restored = new Rotate(inverse).process(rotated).join();
        assertThat(restored).isNotSameAs(rotated);
        HistoryHelper.verifyUndoRedo(
            new String[]{angle.getDisplayName(), inverse.getDisplayName()},
            () -> {
                Composition current = view.getComp();
                assertThat(current)
                    .isSameAs(rotated)
                    .invariantsAreOK();
                checkStateAfterRotate(current, angle);
            },
            () -> {
                Composition current = view.getComp();
                assertThat(current)
                    .isSameAs(restored)
                    .invariantsAreOK();
                checkRestoredState(current);
            }
        );
    }

    private void checkStateAfterRotate(Composition rotatedComp, QuadrantAngle angle) {
        checkCompositionStructure(rotatedComp);
        checkSizesAfterRotate(rotatedComp, angle);
        checkTranslationAfterRotate(rotatedComp, angle);
        if (withSelection.isTrue()) {
            checkSelectionAfterRotate(rotatedComp, angle);
        }
    }

    private void checkCompositionStructure(Composition comp) {
        assertThat(comp)
            .hasNumLayers(layerCount.getCount())
            .activeLayerNameIs(origActiveLayerName)
            .allLayersHaveMask(withMask.isTrue())
            .hasSelection(withSelection.isTrue())
            .hasNoPath()
            .allLayerUIsAreOK();
    }

    @SuppressWarnings("SuspiciousNameCombination")
    private void checkSizesAfterRotate(Composition rotatedComp, QuadrantAngle angle) {
        boolean swapDimensions = angle != ANGLE_180;
        int expectedCanvasWidth = swapDimensions ? TestComps.HEIGHT : TestComps.WIDTH;
        int expectedCanvasHeight = swapDimensions ? TestComps.WIDTH : TestComps.HEIGHT;
        int expectedLayerWidth = swapDimensions ? origImageHeight : origImageWidth;
        int expectedLayerHeight = swapDimensions ? origImageWidth : origImageHeight;

        assertThat(rotatedComp)
            .canvasSizeIs(expectedCanvasWidth, expectedCanvasHeight)
            .allImageLayersAndMasksHaveSize(expectedLayerWidth, expectedLayerHeight);
    }

    private void checkRestoredState(Composition restoredComp) {
        checkCompositionStructure(restoredComp);
        assertThat(restoredComp)
            .canvasSizeIs(TestComps.WIDTH, TestComps.HEIGHT)
            .allImageLayersAndMasksHaveSize(origImageWidth, origImageHeight)
            .allImageLayersAndMasksHaveTranslation(withTranslation.getExpectedValue());
        if (withSelection.isTrue()) {
            assertThat(restoredComp).selectionBoundsIs(origSelection);
        }
    }

    @SuppressWarnings("SuspiciousNameCombination")
    private void checkTranslationAfterRotate(Composition rotatedComp, QuadrantAngle angle) {
        int origRight = origTx + origImageWidth;
        int origBottom = origTy + origImageHeight;

        // Coordinate mappings for a canvas of size W x H:
        // 90°:  (x, y) -> (H - y, x)
        // 180°: (x, y) -> (W - x, H - y)
        // 270°: (x, y) -> (y, W - x)
        Point expectedTranslation = switch (angle) {
            case ANGLE_90 -> new Point(TestComps.HEIGHT - origBottom, origTx);
            case ANGLE_180 -> new Point(TestComps.WIDTH - origRight, TestComps.HEIGHT - origBottom);
            case ANGLE_270 -> new Point(origTy, TestComps.WIDTH - origRight);
        };
        assertThat(rotatedComp).allImageLayersAndMasksHaveTranslation(expectedTranslation);
    }

    @SuppressWarnings("SuspiciousNameCombination")
    private void checkSelectionAfterRotate(Composition rotatedComp, QuadrantAngle angle) {
        int distFromBottom = TestComps.HEIGHT - origSelection.height - origSelection.y;
        int distFromRight = TestComps.WIDTH - origSelection.width - origSelection.x;
        int distFromLeft = origSelection.x;
        int distFromTop = origSelection.y;

        Rectangle rotatedSelectionBounds = switch (angle) {
            case ANGLE_90 -> new Rectangle(
                distFromBottom, distFromLeft,
                origSelection.height, origSelection.width);
            case ANGLE_180 -> new Rectangle(
                distFromRight, distFromBottom,
                origSelection.width, origSelection.height);
            case ANGLE_270 -> new Rectangle(
                distFromTop, distFromRight,
                origSelection.height, origSelection.width);
        };

        assertThat(rotatedComp).selectionBoundsIs(rotatedSelectionBounds);
    }
}
