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

public record CropConfig(
    // whether the crop is based on a selection
    boolean fromSelection,

    // whether the crop can enlarge the canvas
    boolean allowGrowing,

    // whether pixels outside the crop area should be deleted
    boolean deleteCroppedPixels,

    // whether a mask should be added to hide parts of the
    // cropped image that lie outside the selection shape
    boolean addHidingMask
) {
    String editName() {
        return addHidingMask ? "Crop and Hide" : "Crop";
    }

    // not checked in the constructor to make unit testing easier
    public boolean isValid() {
        // a hiding mask can only be created from a selection
        return !addHidingMask || fromSelection;
    }

    @Override
    public String toString() {
        return "fromSel=%s, grow=%s, delete=%s, hideMask=%s"
            .formatted(fromSelection, allowGrowing, deleteCroppedPixels, addHidingMask);
    }
}
