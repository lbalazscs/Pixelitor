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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import pixelitor.Composition;
import pixelitor.HistoryHelper;
import pixelitor.TestComps;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static pixelitor.assertions.PixelitorAssertions.assertThat;

/**
 * Tests {@link Crop} with every valid {@link CropConfig}, on compositions with
 * and without layer translation, selection and masks, and with one or two layers.
 */
@ParameterizedClass(name = "translation = {0}, sel = {1}, mask = {2}, #layers = {3}")
@MethodSource("instancesToTest")
@DisplayName("crop tests")
class CropTest extends CompActionTestBase {
    private static final int CROP_X = 10;
    private static final int CROP_Y = 3;
    private static final int CROP_WIDTH = 15;
    private static final int CROP_HEIGHT = 3;
    private static final Rectangle CROP_RECT = new Rectangle(CROP_X, CROP_Y, CROP_WIDTH, CROP_HEIGHT);

    // how far the crop rectangle sticks out of the canvas on the right
    // (vertically it is always inside the canvas)
    private static final int OVERHANG = CROP_X + CROP_WIDTH - TestComps.WIDTH;

    // the width of the crop rectangle after clipping it to the canvas
    private static final int CLIPPED_CROP_WIDTH = CROP_WIDTH - OVERHANG;

    // The part of the test selection (4,4,8,4) that overlaps the crop rectangle
    // is (10,4,2,2), which is (0,1,2,2) in the coordinates of the cropped image.
    // This is also the area that a hiding mask based on the selection must reveal.
    private static final Rectangle CROPPED_SELECTION_BOUNDS = new Rectangle(0, 1, 2, 2);

    static Stream<CropConfig> validCropConfigs() {
        // each bit of the counter is one of the four flags
        return IntStream.range(0, 16)
            .mapToObj(bits -> new CropConfig(
                (bits & 1) != 0,
                (bits & 2) != 0,
                (bits & 4) != 0,
                (bits & 8) != 0))
            .filter(CropConfig::isValid);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("validCropConfigs")
    void crop(CropConfig config) {
        if (config.fromSelection() && !withSelection.isTrue()) {
            return; // cropping from selection requires an existing selection
        }

        testActionWithUndoRedo(
            new Crop(CROP_RECT, config, null),
            config.editName(),
            croppedComp -> assertCroppedState(croppedComp, config));
    }

    private void assertCroppedState(Composition croppedComp, CropConfig config) {
        int canvasWidth = config.allowGrowing() ? CROP_WIDTH : CLIPPED_CROP_WIDTH;
        int canvasHeight = CROP_HEIGHT;

        int imageWidth;
        int imageHeight;
        Point layerTranslation;
        if (config.deleteCroppedPixels()) {
            // the layer images are trimmed to the new canvas
            imageWidth = canvasWidth;
            imageHeight = canvasHeight;
            layerTranslation = new Point(0, 0);
        } else {
            // the layer images are kept, but extended if the canvas grew beyond them
            imageWidth = origImageWidth + (config.allowGrowing() ? OVERHANG : 0);
            imageHeight = origImageHeight;
            layerTranslation = new Point(origTx - CROP_X, origTy - CROP_Y);
        }

        assertThat(croppedComp)
            .canvasSizeIs(canvasWidth, canvasHeight)
            .allLayersHaveMask(config.addHidingMask() || withMask.isTrue())
            .allImageLayersHaveSize(imageWidth, imageHeight)
            .allImageLayersHaveTranslation(layerTranslation)
            .allLayerUIsAreOK();

        assertSelectionAfterCrop(croppedComp, config);

        boolean hidingMaskIsNew = config.addHidingMask() && withMask.isFalse();
        if (hidingMaskIsNew) {
            // a newly added hiding mask always has the size of the canvas and
            // no translation, even if the layer image is larger than the canvas
            assertThat(croppedComp)
                .allMasksHaveSize(canvasWidth, canvasHeight)
                .allMasksHaveTranslation(new Point(0, 0));
        } else {
            // existing masks (if any) are cropped together with their layers
            assertThat(croppedComp)
                .allMasksHaveSize(imageWidth, imageHeight)
                .allMasksHaveTranslation(layerTranslation);
        }
    }

    private void assertSelectionAfterCrop(Composition croppedComp, CropConfig config) {
        if (withSelection.isTrue() && !config.fromSelection()) {
            // an existing selection is intersected with the crop rectangle
            // and moved into the coordinate system of the cropped image
            assertThat(croppedComp).selectionBoundsIs(CROPPED_SELECTION_BOUNDS);
        } else {
            // either there was no selection, or it was consumed by the crop
            assertThat(croppedComp).doesNotHaveSelection();
        }
    }

    @Test
    @DisplayName("a selection that doesn't overlap the crop rectangle is removed")
    void cropRemovesSelectionOutsideCropRect() {
        if (withSelection.isTrue()) {
            return; // needs a selection
        }

        var cropRect = new Rectangle(14, 0, 4, 4); // no overlap with the selection (4,4,8,4)
        var config = new CropConfig(false, false, true, false);

        testActionWithUndoRedo(
            new Crop(cropRect, config, null),
            config.editName(),
            croppedComp -> assertThat(croppedComp)
                .canvasSizeIs(4, 4)
                .doesNotHaveSelection());
    }

    @Test
    @DisplayName("a crop rectangle outside the canvas does nothing")
    void cropOutsideCanvasIsNoOp() {
        var config = new CropConfig(false, false, true, false);
        var outsideCanvas = new Rectangle(TestComps.WIDTH + 5, 0, 5, 5);

        Composition result = new Crop(outsideCanvas, config, null).process(origComp).join();

        assertThat(result).isSameAs(origComp);
        checkOriginalState();
        HistoryHelper.assertNoEditWasAdded();
    }
}
