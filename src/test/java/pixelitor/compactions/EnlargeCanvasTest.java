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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import pixelitor.Composition;
import pixelitor.TestComps;

import java.awt.Rectangle;

import static pixelitor.assertions.PixelitorAssertions.assertThat;

@ParameterizedClass(name = "translation = {0}, sel = {1}, mask = {2}, #layers = {3}")
@MethodSource("instancesToTest")
@DisplayName("enlarge canvas tests")
class EnlargeCanvasTest extends CompActionTestBase {
    @ParameterizedTest(name = "top={0}, right={1}, bottom={2}, left={3}")
    @CsvSource({
        "3, 4, 5, 2", // enlargement smaller than negative translation
        "7, 4, 5, 6", // enlargement larger than negative translation
        "2, 4, 5, 6", // asymmetric: top < |origTy|, left > |origTx|
        "4, 0, 0, 4", // matches negative translation exactly, zero right/bottom
        "0, 5, 3, 0"  // zero top/left enlargement
    })
    void enlargeCanvas(int top, int right, int bottom, int left) {
        var outsets = new Outsets(top, right, bottom, left);
        testActionWithUndoRedo(
            new EnlargeCanvas(outsets),
            "Enlarge Canvas",
            enlargedComp -> checkStateAfterEnlargeCanvas(enlargedComp, outsets));
    }

    private void checkStateAfterEnlargeCanvas(Composition enlargedComp, Outsets outsets) {
        int top = outsets.top();
        int right = outsets.right();
        int bottom = outsets.bottom();
        int left = outsets.left();

        int newCanvasWidth = TestComps.WIDTH + left + right;
        int newCanvasHeight = TestComps.HEIGHT + top + bottom;

        int expectedTx = Math.min(0, origTx + left);
        int expectedTy = Math.min(0, origTy + top);
        int expectedImageWidth = origImageWidth + right + Math.max(0, origTx + left);
        int expectedImageHeight = origImageHeight + bottom + Math.max(0, origTy + top);

        assertThat(enlargedComp)
            .canvasSizeIs(newCanvasWidth, newCanvasHeight)
            .hasNumLayers(origComp.getNumLayers())
            .allLayersHaveMask(withMask.isTrue())
            .allImageLayersAndMasksHaveTranslation(expectedTx, expectedTy)
            .allImageLayersAndMasksHaveSize(expectedImageWidth, expectedImageHeight)
            .hasSelection(withSelection.isTrue())
            .allLayerUIsAreOK();

        if (withSelection.isTrue()) {
            var expectedSelection = new Rectangle(origSelection);
            expectedSelection.translate(left, top);
            assertThat(enlargedComp).selectionBoundsIs(expectedSelection);
        }
    }
}
