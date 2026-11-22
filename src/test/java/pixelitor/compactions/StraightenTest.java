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
import org.junit.jupiter.params.provider.ValueSource;
import pixelitor.Composition;
import pixelitor.TestComps;

import static pixelitor.assertions.PixelitorAssertions.assertThat;

@ParameterizedClass(name = "translation = {0}, sel = {1}, mask = {2}, #layers = {3}")
@MethodSource("instancesToTest")
@DisplayName("straighten tests")
class StraightenTest extends CompActionTestBase {

    @ParameterizedTest(name = "angle = {0}°")
    @ValueSource(doubles = {5.0, -5.0, 30.0})
    void straighten(double angleDegrees) {
        testActionWithUndoRedo(
            new Straighten(angleDegrees),
            Straighten.NAME,
            this::checkStateAfterStraighten);
    }

    @Test
    void straightenZeroAngle() {
        testNoOpAction(new Straighten(0.0));
    }

    private void checkStateAfterStraighten(Composition straightenedComp) {
        assertThat(straightenedComp)
            .canvasSizeIs(TestComps.WIDTH, TestComps.HEIGHT)
            .hasNumLayers(layerCount.getCount())
            .activeLayerNameIs(origActiveLayerName)
            .allImageLayersAndMasksHaveMinSize(TestComps.WIDTH, TestComps.HEIGHT)
            .allLayersHaveMask(withMask.isTrue())
            .hasSelection(withSelection.isTrue())
            .hasNoPath()
            .allLayerUIsAreOK();

        if (withSelection.isTrue()) {
            assertThat(straightenedComp.getSelection().getShapeBounds2D())
                .isNotEqualTo(origSelection);
        }
    }
}
