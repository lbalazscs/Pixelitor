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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import pixelitor.Composition;
import pixelitor.TestComps;
import pixelitor.UnitTestEnv;
import pixelitor.compactions.Outsets;
import pixelitor.history.History;
import pixelitor.history.PixelitorEdit;
import pixelitor.testutils.WithTranslation;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;

import static java.awt.image.BufferedImage.TYPE_BYTE_GRAY;
import static java.awt.image.BufferedImage.TYPE_INT_ARGB;
import static pixelitor.assertions.PixelitorAssertions.assertThat;
import static pixelitor.assertions.PixelitorAssertions.assertThatThrownBy;

@DisplayName("layer mask tests")
@TestMethodOrder(MethodOrderer.Random.class)
class LayerMaskTest {
    private static final int BLACK = Color.BLACK.getRGB();
    private static final int WHITE = Color.WHITE.getRGB();

    private Composition comp;
    private ImageLayer layer;
    private LayerMask mask;

    @BeforeAll
    static void beforeAllTests() {
        UnitTestEnv.init();
    }

    @BeforeEach
    void beforeEachTest() {
        comp = TestComps.createComp("LayerMaskTest", 1, true);
        layer = (ImageLayer) comp.getLayer(0);
        mask = layer.getMask();

        History.clear();

        assertThat(comp).invariantsAreOK();
        assertThat(layer).hasMask();
        assertThat(mask).imageCoversCanvas();
    }

    @ParameterizedTest
    @EnumSource(WithTranslation.class)
    void enlargeCanvas_padsWithWhite(WithTranslation translation) {
        translation.configure(comp);
        History.clear();

        BufferedImage origImage = mask.getImage();
        fillWithColor(origImage, Color.BLACK);
        int oldW = origImage.getWidth();
        int oldH = origImage.getHeight();
        int tx = mask.getTx();
        int ty = mask.getTy();

        // top, right, bottom, left - all distinct and > 4 to exceed the 4-pixel overhang
        var outsets = new Outsets(5, 6, 7, 8);
        int expectedW = TestComps.WIDTH + outsets.left() + outsets.right();
        int expectedH = TestComps.HEIGHT + outsets.top() + outsets.bottom();

        mask.enlargeCanvas(outsets);

        assertThat(mask)
            .imageSizeIs(expectedW, expectedH)
            .hasNoTranslation()
            .contentBoundsIs(0, 0, expectedW, expectedH);

        BufferedImage enlarged = mask.getImage();
        int oldX = tx + outsets.left();
        int oldY = ty + outsets.top();

        // old region remains black
        assertThat(enlarged.getRGB(oldX, oldY)).isEqualTo(BLACK);
        assertThat(enlarged.getRGB(oldX + oldW - 1, oldY + oldH - 1)).isEqualTo(BLACK);

        // newly padded areas on all four sides are white
        assertThat(enlarged.getRGB(oldX - 1, oldY)).isEqualTo(WHITE);
        assertThat(enlarged.getRGB(oldX + oldW, oldY)).isEqualTo(WHITE);
        assertThat(enlarged.getRGB(oldX, oldY - 1)).isEqualTo(WHITE);
        assertThat(enlarged.getRGB(oldX, oldY + oldH)).isEqualTo(WHITE);
    }

    @Test
    void setImage_recreatesTransparencyImageOverNewRaster() {
        BufferedImage transparencyBefore = mask.getTransparencyImage();
        BufferedImage newImage = new BufferedImage(TestComps.WIDTH, TestComps.HEIGHT, TYPE_BYTE_GRAY);
        fillWithColor(newImage, Color.BLACK);
        newImage.getRaster().setSample(1, 2, 0, 80);

        mask.setImage(newImage);

        BufferedImage transparencyAfter = mask.getTransparencyImage();
        assertThat(mask).imageIs(newImage);
        assertThat(transparencyAfter)
            .isNotSameAs(transparencyBefore)
            .hasSameSizeAs(newImage);
        assertThat(transparencyAfter.getColorModel()).isSameAs(LayerMask.TRANSPARENCY_COLOR_MODEL);
        assertThat(transparencyAfter.getRaster()).isSameAs(newImage.getRaster());
        assertThat(alphaAt(transparencyAfter, 0, 0)).isZero();
        assertThat(alphaAt(transparencyAfter, 1, 2)).isEqualTo(80);
    }

    @Test
    void applyTo_honorsOffset() {
        // white mask with a black rectangle
        BufferedImage maskImg = mask.getImage();
        fillWithColor(maskImg, Color.WHITE);
        int rectX = 2;
        int rectY = 1;
        int rectW = 4;
        int rectH = 3;
        Graphics2D g = maskImg.createGraphics();
        g.setColor(Color.BLACK);
        g.fillRect(rectX, rectY, rectW, rectH);
        g.dispose();

        // opaque red target larger than the mask
        BufferedImage target = new BufferedImage(30, 20, TYPE_INT_ARGB);
        fillWithColor(target, Color.RED);

        int dx = 5;
        int dy = 3;
        mask.applyTo(target, dx, dy);

        int shiftedLeft = rectX + dx;
        int shiftedTop = rectY + dy;
        int shiftedRight = shiftedLeft + rectW - 1;
        int shiftedBottom = shiftedTop + rectH - 1;

        int red = Color.RED.getRGB();
        // shifted black rectangle became transparent
        assertThat(alphaAt(target, shiftedLeft, shiftedTop)).isZero();
        assertThat(alphaAt(target, shiftedRight, shiftedBottom)).isZero();

        // adjacent pixels outside the shifted black rectangle remain opaque red
        assertThat(target.getRGB(shiftedLeft - 1, shiftedTop)).isEqualTo(red);
        assertThat(target.getRGB(shiftedRight + 1, shiftedTop)).isEqualTo(red);
        assertThat(target.getRGB(shiftedLeft, shiftedTop - 1)).isEqualTo(red);
        assertThat(target.getRGB(shiftedLeft, shiftedBottom + 1)).isEqualTo(red);

        // unshifted and swapped-offset coordinates remain opaque red
        assertThat(target.getRGB(rectX, rectY)).isEqualTo(red);
        assertThat(target.getRGB(rectX + dy, rectY + dx)).isEqualTo(red);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void duplicate_copiesLinkedWithIndependentImage(boolean linked) {
        mask.setLinked(linked, false);

        LayerMask copy = mask.duplicate(layer, comp);

        assertThat(copy)
            .isNotSameAs(mask)
            .translationIs(mask.getTx(), mask.getTy());
        assertThat(copy.isLinked()).isEqualTo(linked);
        assertThat(copy.getOwner()).isSameAs(layer);
        assertThat(copy.getComp()).isSameAs(comp);
        assertThat(copy.getImage())
            .isNotSameAs(mask.getImage())
            .hasSameSizeAs(mask.getImage());
        assertThat(copy.getTransparencyImage()).isNotSameAs(mask.getTransparencyImage());
        assertThat(copy.getTransparencyImage().getRaster()).isSameAs(copy.getImage().getRaster());

        // modifying the duplicate's image must not affect the original mask
        fillWithColor(copy.getImage(), Color.BLACK);
        assertThat(copy.getImage().getRGB(0, 0)).isEqualTo(BLACK);
        assertThat(mask.getImage().getRGB(0, 0)).isEqualTo(WHITE);
    }

    @ParameterizedTest
    @EnumSource(WithTranslation.class)
    void hideOutsideShape(WithTranslation translation) {
        translation.configure(comp);
        History.clear();
        assertThat(mask).translationIs(translation.getExpectedValue());

        // populate the owner's masked image cache before modifying the mask
        BufferedImage renderedBefore = layer.toImage(true, true);
        assertThat(renderedBefore).isNotNull();

        Rectangle visibleShape = new Rectangle(5, 2, 8, 5);
        PixelitorEdit edit = mask.hideOutsideShape(visibleShape, true);

        assertThat(edit).isNotNull().nameIs("Modify Mask");
        History.assertNumEditsIs(0); // caller is responsible for adding the edit
        assertMaskPixelsForShape(visibleShape);

        History.add(edit);
        History.undo("Modify Mask");
        // canvas pixel outside the shape is restored to white
        assertThat(mask.getImage().getRGB(-mask.getTx(), -mask.getTy())).isEqualTo(WHITE);

        History.redo("Modify Mask");
        assertMaskPixelsForShape(visibleShape);
    }

    @Test
    void hideOutsideShape_withoutEdit_returnsNull() {
        PixelitorEdit edit = mask.hideOutsideShape(new Rectangle(5, 2, 8, 5), false);

        assertThat(edit).isNull();
        History.assertNumEditsIs(0);
    }

    @Test
    void unsupportedLayerOperations_throw() {
        assertThatThrownBy(() -> mask.createTmpLayer(AlphaComposite.SrcOver, false))
            .isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> mask.createUI())
            .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> mask.updateUI())
            .isInstanceOf(UnsupportedOperationException.class);

        assertThatThrownBy(() -> mask.setVisible(false))
            .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> mask.setVisible(false, true, true))
            .isInstanceOf(UnsupportedOperationException.class);

        assertThatThrownBy(() -> mask.setOpacity(0.5f))
            .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> mask.setOpacity(0.5f, true, true))
            .isInstanceOf(UnsupportedOperationException.class);

        assertThatThrownBy(() -> mask.setBlendingMode(BlendingMode.MULTIPLY))
            .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> mask.setBlendingMode(BlendingMode.MULTIPLY, true, true))
            .isInstanceOf(UnsupportedOperationException.class);

        assertThatThrownBy(() -> mask.isEditingMask())
            .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> mask.isMaskEnabled())
            .isInstanceOf(UnsupportedOperationException.class);
    }

    private void assertMaskPixelsForShape(Rectangle shape) {
        BufferedImage maskImg = mask.getImage();
        BufferedImage transparency = mask.getTransparencyImage();
        int tx = mask.getTx();
        int ty = mask.getTy();

        int left = shape.x - tx;
        int top = shape.y - ty;
        int right = shape.x + shape.width - 1 - tx;
        int bottom = shape.y + shape.height - 1 - ty;

        // corners inside the shape remain white
        assertThat(maskImg.getRGB(left, top)).isEqualTo(WHITE);
        assertThat(maskImg.getRGB(right, bottom)).isEqualTo(WHITE);
        assertThat(alphaAt(transparency, left, top)).isEqualTo(255);

        // canvas pixels just outside the shape on all four sides are filled with black
        assertThat(maskImg.getRGB(left - 1, top)).isEqualTo(BLACK);
        assertThat(maskImg.getRGB(right + 1, bottom)).isEqualTo(BLACK);
        assertThat(maskImg.getRGB(left, top - 1)).isEqualTo(BLACK);
        assertThat(maskImg.getRGB(right, bottom + 1)).isEqualTo(BLACK);
        assertThat(alphaAt(transparency, left - 1, top)).isZero();
    }

    private static void fillWithColor(BufferedImage img, Color color) {
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.dispose();
    }

    private static int alphaAt(BufferedImage img, int x, int y) {
        return img.getRGB(x, y) >>> 24;
    }
}
