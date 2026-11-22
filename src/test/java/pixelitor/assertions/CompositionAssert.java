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

package pixelitor.assertions;

import pixelitor.Composition;
import pixelitor.layers.ContentLayer;
import pixelitor.layers.ImageLayer;
import pixelitor.layers.Layer;
import pixelitor.tools.pen.Path;

import java.awt.Color;
import java.awt.Point;
import java.awt.Shape;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;

import static org.junit.Assert.assertEquals;
import static pixelitor.assertions.PixelitorAssertions.assertThat;

/**
 * Custom AssertJ assertions for {@link Composition} objects.
 */
public class CompositionAssert extends LayerHolderAssert<CompositionAssert, Composition> {
    public CompositionAssert(Composition actual) {
        super(actual, CompositionAssert.class);
        assert actual.checkInvariants();
    }

    public CompositionAssert isDirty() {
        isNotNull();

        if (!actual.isDirty()) {
            failWithMessage("\nExpecting that actual Composition is dirty but is not.");
        }

        return this;
    }

    public CompositionAssert isNotDirty() {
        isNotNull();

        if (actual.isDirty()) {
            failWithMessage("\nExpecting that actual Composition is not dirty but is.");
        }

        return this;
    }

    public CompositionAssert isOpen() {
        isNotNull();

        if (!actual.isOpen()) {
            failWithMessage("\nExpecting that actual Composition is open but is not.");
        }

        return this;
    }

    public CompositionAssert isNotOpen() {
        isNotNull();

        if (actual.isOpen()) {
            failWithMessage("\nExpecting that actual Composition is not open but is.");
        }

        return this;
    }

    public CompositionAssert canvasSizeIs(int w, int h) {
        isNotNull();

        int actualCanvasWidth = actual.getCanvasWidth();
        int actualCanvasHeight = actual.getCanvasHeight();
        if (actualCanvasWidth != w || actualCanvasHeight != h) {
            String msg = """

                Expecting canvas size of:
                  <%s>
                to be:
                  <%dx%d>
                but was:
                  <%dx%d>""";
            failWithMessage(msg, actual, w, h, actualCanvasWidth, actualCanvasHeight);
        }

        return this;
    }

    public CompositionAssert hasSelection(boolean b) {
        return b ? hasSelection() : doesNotHaveSelection();
    }

    public CompositionAssert hasSelection() {
        isNotNull();

        if (!actual.hasSelection()) {
            failWithMessage("No selection");
        }

        return this;
    }

    public CompositionAssert doesNotHaveSelection() {
        isNotNull();

        if (actual.hasSelection()) {
            failWithMessage("Has selection");
        }

        return this;
    }

    public CompositionAssert activeImageLayerAndMaskSizeIs(int w, int h) {
        isNotNull();

        ImageLayer activeLayer = (ImageLayer) actual.getActiveLayer();
        assertThat(activeLayer).imageAndMaskSizeIs(w, h);

        return this;
    }

    public CompositionAssert allImageLayersHaveSize(int w, int h) {
        isNotNull();
        actual.forEachNestedLayerOfType(ImageLayer.class, layer ->
            assertThat(layer).imageSizeIs(w, h));
        return this;
    }

    public CompositionAssert allMasksHaveSize(int w, int h) {
        isNotNull();
        actual.forEachNestedLayerOfType(ImageLayer.class, layer -> {
            if (layer.hasMask()) {
                assertThat(layer.getMask()).imageSizeIs(w, h);
            }
        });
        return this;
    }

    public CompositionAssert allImageLayersAndMasksHaveSize(int w, int h) {
        isNotNull();
        actual.forEachNestedLayerOfType(ImageLayer.class, layer ->
            assertThat(layer).imageAndMaskSizeIs(w, h));
        return this;
    }

    public CompositionAssert allImageLayersAndMasksHaveMinSize(int minWidth, int minHeight) {
        isNotNull();
        actual.forEachNestedLayerOfType(ImageLayer.class, layer -> {
            checkMinImageSize("layer '" + layer.getName() + "'", layer.getImage(), minWidth, minHeight);
            if (layer.hasMask()) {
                checkMinImageSize("mask of layer '" + layer.getName() + "'", layer.getMask().getImage(), minWidth, minHeight);
            }
        });
        return this;
    }

    private void checkMinImageSize(String target, BufferedImage image, int minWidth, int minHeight) {
        int actualWidth = image.getWidth();
        int actualHeight = image.getHeight();
        if (actualWidth < minWidth || actualHeight < minHeight) {
            failWithMessage("""
                Expecting image size of %s in <%s> to be at least:
                  <%dx%d>
                but was:
                  <%dx%d>""", target, actual, minWidth, minHeight, actualWidth, actualHeight);
        }
    }

    public CompositionAssert activeLayerTranslationIs(Point p) {
        return activeLayerTranslationIs(p.x, p.y);
    }

    public CompositionAssert activeLayerTranslationIs(int tx, int ty) {
        isNotNull();

        ContentLayer layer = (ContentLayer) actual.getActiveLayer();
        assertEquals("tx", tx, layer.getTx());
        assertEquals("ty", ty, layer.getTy());

        return this;
    }

    public CompositionAssert allImageLayersHaveTranslation(int tx, int ty) {
        return allImageLayersHaveTranslation(new Point(tx, ty));
    }

    public CompositionAssert allImageLayersHaveTranslation(Point expected) {
        isNotNull();
        actual.forEachNestedLayerOfType(ImageLayer.class, layer ->
            assertThat(layer).translationIs(expected));
        return this;
    }

    public CompositionAssert allMasksHaveTranslation(int tx, int ty) {
        return allMasksHaveTranslation(new Point(tx, ty));
    }

    public CompositionAssert allMasksHaveTranslation(Point expected) {
        isNotNull();
        actual.forEachNestedLayerOfType(ImageLayer.class, layer -> {
            if (layer.hasMask()) {
                assertThat(layer.getMask()).translationIs(expected);
            }
        });
        return this;
    }

    public CompositionAssert allImageLayersAndMasksHaveTranslation(int tx, int ty) {
        return allImageLayersAndMasksHaveTranslation(new Point(tx, ty));
    }

    public CompositionAssert allImageLayersAndMasksHaveTranslation(Point expected) {
        return allImageLayersHaveTranslation(expected)
            .allMasksHaveTranslation(expected);
    }

    public CompositionAssert allLayersHaveMask(boolean expected) {
        isNotNull();
        actual.forEachNestedLayer(layer ->
            assertThat(layer).hasMask(expected), false);
        return this;
    }

    public CompositionAssert selectionBoundsIs(Rectangle2D rect) {
        hasSelection(); // check for better error messages

        var selShapeBounds = actual.getSelection().getShapeBounds2D();
        assertEquals("selection bounds", rect, selShapeBounds);
        return this;
    }

    public CompositionAssert invariantsAreOK() {
        isNotNull();

        actual.checkInvariants();

        return this;
    }

    public CompositionAssert selectionShapeIs(Shape shape) {
        isNotNull();

        assertThat(actual.getSelectionShape()).isEqualTo(shape);

        return this;
    }

    public CompositionAssert hasGuides() {
        isNotNull();

        assertThat(actual.getGuides()).isNotNull();

        return this;
    }

    public CompositionAssert hasPath() {
        isNotNull();

        assertThat(actual.getActivePath()).isNotNull();

        return this;
    }

    public CompositionAssert hasNoPath() {
        isNotNull();

        assertThat(actual.getActivePath()).isNull();

        return this;
    }

    public CompositionAssert activePathIs(Path expected) {
        isNotNull();

        assertThat(actual.getActivePath()).isSameAs(expected);

        return this;
    }

    public CompositionAssert activeLayerIs(Layer expected) {
        isNotNull();

        assertThat(actual.getActiveLayer()).isSameAs(expected);

        return this;
    }

    public CompositionAssert activeLayerNameIs(String expected) {
        isNotNull();

        assertThat(actual.getActiveLayer().getName()).isEqualTo(expected);

        return this;
    }

    public CompositionAssert hasDpi(int expectedDpi) {
        isNotNull();
        int actualDpi = actual.getDpi();
        if (actualDpi != expectedDpi) {
            failWithMessage("Expected DPI <%d> but was <%d>",
                expectedDpi, actualDpi);
        }
        return this;
    }

    public CompositionAssert hasSolidColor(Color expectedColor) {
        isNotNull();
        BufferedImage image = actual.getCompositeImage();
        int actualRgb = image.getRGB(0, 0);
        if (actualRgb != expectedColor.getRGB()) {
            failWithMessage("Expected image to be filled with color <%s> but was <%s>",
                expectedColor, new Color(actualRgb, true));
        }
        return this;
    }
}
