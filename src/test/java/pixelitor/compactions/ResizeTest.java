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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.MethodSource;
import pixelitor.Composition;
import pixelitor.TestComps;

import java.awt.Rectangle;

import static pixelitor.assertions.PixelitorAssertions.assertThat;

@ParameterizedClass(name = "translation = {0}, sel = {1}, mask = {2}, #layers = {3}")
@MethodSource("instancesToTest")
@DisplayName("resize tests")
class ResizeTest extends CompActionTestBase {
    @Test
    void shrinkUniformly() {
        verifyResize(
            TestComps.WIDTH / 2, TestComps.HEIGHT / 2, Resize.Mode.STRETCH,
            TestComps.WIDTH / 2, TestComps.HEIGHT / 2);
    }

    @Test
    void enlargeUniformly() {
        verifyResize(
            TestComps.WIDTH * 2, TestComps.HEIGHT * 2, Resize.Mode.STRETCH,
            TestComps.WIDTH * 2, TestComps.HEIGHT * 2);
    }

    @Test
    void stretchNonUniformly() {
        verifyResize(
            TestComps.WIDTH * 2, TestComps.HEIGHT / 2, Resize.Mode.STRETCH,
            TestComps.WIDTH * 2, TestComps.HEIGHT / 2);
    }

    @Test
    void resizeAspectRatioWidthLimited() {
        verifyResize(
            TestComps.WIDTH / 2, TestComps.HEIGHT, Resize.Mode.ASPECT_RATIO,
            TestComps.WIDTH / 2, TestComps.HEIGHT / 2);
    }

    @Test
    void resizeAspectRatioHeightLimited() {
        verifyResize(
            TestComps.WIDTH * 3, TestComps.HEIGHT * 2, Resize.Mode.ASPECT_RATIO,
            TestComps.WIDTH * 2, TestComps.HEIGHT * 2);
    }

    @Test
    void resizeToSameSizeIsNoOp() {
        testNoOpAction(new Resize(TestComps.WIDTH, TestComps.HEIGHT));
        testNoOpAction(new Resize(TestComps.WIDTH * 2, TestComps.HEIGHT, Resize.Mode.ASPECT_RATIO));
    }

    private void verifyResize(int targetWidth, int targetHeight, Resize.Mode mode,
                              int expectedWidth, int expectedHeight) {
        testActionWithUndoRedo(
            new Resize(targetWidth, targetHeight, mode),
            "Resize",
            resizedComp -> checkStateAfterResize(resizedComp, expectedWidth, expectedHeight));
    }

    private void checkStateAfterResize(Composition resizedComp,
                                       int expectedWidth,
                                       int expectedHeight) {
        double scaleX = expectedWidth / (double) TestComps.WIDTH;
        double scaleY = expectedHeight / (double) TestComps.HEIGHT;

        if (withSelection.isTrue()) {
            var expectedSelBounds = new Rectangle(
                (int) Math.round(origSelection.x * scaleX),
                (int) Math.round(origSelection.y * scaleY),
                (int) Math.round(origSelection.width * scaleX),
                (int) Math.round(origSelection.height * scaleY));
            assertThat(resizedComp).selectionBoundsIs(expectedSelBounds);
        }

        int expectedTx = (int) Math.round(origTx * scaleX);
        int expectedTy = (int) Math.round(origTy * scaleY);

        assertThat(resizedComp)
            .canvasSizeIs(expectedWidth, expectedHeight)
            .hasNumLayers(layerCount.getCount())
            .activeLayerNameIs(origActiveLayerName)
            .allImageLayersAndMasksHaveSize(
                expectedWidth - expectedTx,
                expectedHeight - expectedTy)
            .allImageLayersAndMasksHaveTranslation(expectedTx, expectedTy)
            .allLayersHaveMask(withMask.isTrue())
            .hasSelection(withSelection.isTrue())
            .allLayerUIsAreOK();
    }
}
