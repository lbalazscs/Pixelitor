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
import org.junit.jupiter.params.Parameter;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import pixelitor.*;
import pixelitor.Canvas;
import pixelitor.compactions.CropConfig;
import pixelitor.compactions.FlipDirection;
import pixelitor.compactions.Outsets;
import pixelitor.compactions.QuadrantAngle;
import pixelitor.filters.FilterContext;
import pixelitor.history.ContentLayerMoveEdit;
import pixelitor.history.History;
import pixelitor.history.PixelitorEdit;
import pixelitor.testutils.WithMask;
import pixelitor.testutils.WithSelection;
import pixelitor.testutils.WithTranslation;
import pixelitor.utils.ImageUtils;

import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.stream.Stream;

import static pixelitor.assertions.PixelitorAssertions.assertThat;
import static pixelitor.assertions.PixelitorAssertions.assertThatThrownBy;
import static pixelitor.filters.FilterContext.PREVIEWING;
import static pixelitor.layers.ImageLayer.State.*;

@ParameterizedClass(name = "mask = {0}, translation = {1}, sel = {2}")
@MethodSource("instancesToTest")
@DisplayName("image layer tests")
@TestMethodOrder(MethodOrderer.Random.class)
class ImageLayerTest {
    private static final String FILTER_NAME = "filterName";
    private static final Color FILTER_COLOR = Color.RED;
    private static final int TRANSPARENT = 0;

    @Parameter(0)
    private WithMask withMask;

    @Parameter(1)
    private WithTranslation withTranslation;

    @Parameter(2)
    private WithSelection withSelection;

    // the fixture
    private Composition comp;
    private ImageLayer layer;
    private IconUpdateChecker iconChecker;

    static Stream<Arguments> instancesToTest() {
        return TestUtils.combinations(
            List.of(WithMask.NO, WithMask.YES),
            List.of(WithTranslation.NO, WithTranslation.YES),
            List.of(WithSelection.NO, WithSelection.YES)
        );
    }

    @BeforeAll
    static void beforeAllTests() {
        UnitTestEnv.init();
    }

    @BeforeEach
    void beforeEachTest() {
        comp = TestComps.createComp("ImageLayerTest", 1, false);
        layer = (ImageLayer) comp.getLayer(0);

        withMask.configure(comp);
        withTranslation.configure(comp);
        withSelection.configure(comp);

        // the configuration above can create history edits (moving the layer)
        History.clear();

        // a sanity check of the fixture, so that a failing test
        // can't be caused by an invalid starting state
        assertThat(comp).invariantsAreOK();
        assertThat(layer).imageCoversCanvas();

        iconChecker = new IconUpdateChecker(layer);
    }

    @Test
    void setImage_invalidatesCacheWithoutUpdatingIcon() {
        // populate the composition's composite image cache
        BufferedImage compositeBefore = comp.getCompositeImage();
        assertThat(comp.getCompositeImage()).isSameAs(compositeBefore);

        BufferedImage newImage = createLayerSizedImage();
        layer.setImage(newImage);

        assertThat(layer).imageIs(newImage);
        assertThat(comp.getCompositeImage()).isNotSameAs(compositeBefore);
        // updating the icon is the responsibility of the caller
        iconChecker.verifyNoUpdates();
    }

    @Test
    void setImage_null_fails() {
        BufferedImage origImage = layer.getImage();

        assertThatThrownBy(() -> layer.setImage(null))
            .isInstanceOf(NullPointerException.class);

        assertThat(layer).imageIs(origImage);
    }

    @Test
    void startPreviewing() {
        BufferedImage imageBefore = layer.getImage();

        layer.startPreviewing();

        assertThat(layer)
            .stateIs(PREVIEW)
            .hasPreviewImage()
            .imageIs(imageBefore);
        // with a selection, the preview is drawn into a copy so that the real
        // image stays untouched; otherwise the reference is simply shared
        if (withSelection.isTrue()) {
            assertThat(layer.getPreviewImage())
                .isNotSameAs(imageBefore)
                .hasSameSizeAs(imageBefore);
        } else {
            assertThat(layer).previewImageIs(imageBefore);
        }
        iconChecker.verifyNoUpdates();
    }

    @Test
    void startPreviewing_whenAlreadyPreviewing_failsAssertion() {
        layer.startPreviewing();

        assertThatThrownBy(() -> layer.startPreviewing())
            .isInstanceOf(AssertionError.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onFilterDialogAccepted(boolean showOriginal) {
        BufferedImage origImage = layer.getImage();
        BufferedImage filterResult = startPreviewSession(showOriginal);

        layer.onFilterDialogAccepted(FILTER_NAME);

        assertThat(layer)
            .stateIs(NORMAL)
            .hasNoPreviewImage()
            .visibleImageIs(layer.getImage());
        if (withSelection.isTrue()) {
            // the preview was a copy of the original with the selected region replaced
            assertThat(layer)
                .imageIsNot(origImage)
                .imageHasSameSizeAs(origImage);
        } else {
            assertThat(layer).imageIs(filterResult);
        }
        assertFilterResultApplied(layer.getImage());
        assertThat(comp).invariantsAreOK();
        iconChecker.verifyOnlyLayerUpdated(1);

        BufferedImage acceptedImage = layer.getImage();
        verifyFilterUndoRedo(FILTER_NAME, origImage, acceptedImage);
    }

    @Test
    void onFilterDialogCanceled_withoutPreviewSession_failsAssertion() {
        assertThatThrownBy(() -> layer.onFilterDialogCanceled())
            .isInstanceOf(AssertionError.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onFilterDialogCanceled_restoresOriginalState(boolean showOriginal) {
        BufferedImage origImage = layer.getImage();
        startPreviewSession(showOriginal);

        layer.onFilterDialogCanceled();

        assertThat(layer)
            .stateIs(NORMAL)
            .hasNoPreviewImage()
            .imageIs(origImage)
            .visibleImageIs(origImage);
        History.assertNumEditsIs(0);
        iconChecker.verifyNoUpdates();
    }

    @Test
    void changePreviewImage_withoutPreviewSession_throws() {
        assertThatThrownBy(() -> layer.changePreviewImage(
            createFilterResult(), FILTER_NAME, PREVIEWING))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void changePreviewImage_inPreviewState_showsNewPreview() {
        BufferedImage origImage = layer.getImage();
        BufferedImage filterResult = createFilterResult();
        layer.startPreviewing();

        layer.changePreviewImage(filterResult, FILTER_NAME, PREVIEWING);

        assertThat(layer)
            .stateIs(PREVIEW)
            .imageIs(origImage)
            .visibleImageIs(layer.getPreviewImage());
        if (withSelection.isTrue()) {
            // the result replaces only the selected region of the preview image
            assertThat(layer.getPreviewImage())
                .isNotSameAs(filterResult)
                .hasSameSizeAs(origImage);
        } else {
            assertThat(layer).previewImageIs(filterResult);
        }
        assertFilterResultApplied(layer.getPreviewImage());
        assertFilterResultNotApplied(layer.getImage());
        iconChecker.verifyNoUpdates();
    }

    @Test
    void setShowOriginal_togglesBetweenOriginalAndPreview() {
        BufferedImage origImage = layer.getImage();
        startPreviewSession(false);
        BufferedImage previewImage = layer.getPreviewImage();

        layer.setShowOriginal(true);
        assertThat(layer)
            .stateIs(SHOW_ORIGINAL)
            .visibleImageIs(origImage);

        layer.setShowOriginal(true); // already showing the original
        assertThat(layer)
            .stateIs(SHOW_ORIGINAL)
            .visibleImageIs(origImage);

        layer.setShowOriginal(false);
        assertThat(layer)
            .stateIs(PREVIEW)
            .previewImageIs(previewImage)
            .visibleImageIs(previewImage);

        iconChecker.verifyNoUpdates();
    }

    static Stream<FilterContext> nonPreviewContexts() {
        return Stream.of(FilterContext.values())
            .filter(context -> !context.isPreview());
    }

    @ParameterizedTest
    @MethodSource("nonPreviewContexts")
    void filterWithoutDialogFinished(FilterContext context) {
        BufferedImage origImage = layer.getImage();
        BufferedImage src = layer.getFilterSourceImage();
        BufferedImage dest = createFilterResult();

        layer.filterWithoutDialogFinished(src, dest, context, FILTER_NAME);

        assertThat(layer).stateIs(NORMAL);
        if (withSelection.isFalse()) {
            assertThat(layer).imageIs(dest);
        }
        assertFilterResultApplied(layer.getImage());
        assertThat(comp)
            .isDirty()
            .invariantsAreOK();
        iconChecker.verifyOnlyLayerUpdated(1);
        if (context.needsUndo()) {
            verifyFilterUndoRedo(FILTER_NAME, origImage, layer.getImage());
        } else {
            History.assertNumEditsIs(0);
        }
    }

    private void verifyFilterUndoRedo(String editName,
                                      BufferedImage origImage,
                                      BufferedImage filteredImage) {
        History.assertNumEditsIs(1);

        History.undo(editName);
        assertThat(layer).imageHasSameSizeAs(origImage);
        if (withSelection.isFalse()) {
            // without a selection the whole image is swapped back
            assertThat(layer).imageIsNot(filteredImage);
        }
        assertFilterResultNotApplied(layer.getImage());
        assertThat(comp).invariantsAreOK();

        History.redo(editName);
        assertThat(layer).imageHasSameSizeAs(origImage);
        if (withSelection.isFalse()) {
            assertThat(layer).imageIs(filteredImage);
        }
        assertFilterResultApplied(layer.getImage());
        assertThat(comp).invariantsAreOK();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void changeImageForUndoRedo(boolean ignoreSelection) {
        BufferedImage origImage = layer.getImage();
        BufferedImage newImg = createLayerSizedImage();

        layer.changeImageForUndoRedo(newImg, ignoreSelection);

        if (withSelection.isTrue() && !ignoreSelection) {
            assertThat(layer)
                .imageIsNot(newImg)
                .imageHasSameSizeAs(origImage);
        } else {
            assertThat(layer).imageIs(newImg);
        }
        iconChecker.verifyNoUpdates();
    }

    @Test
    void getContentBounds() {
        assertThat(layer).contentBoundsIsEqualTo(expectedOrigBounds());
        iconChecker.verifyNoUpdates();
    }

    @Test
    void createTmpLayer_isCanvasSized() {
        TmpLayer tmpLayer = layer.createTmpLayer(AlphaComposite.SrcOver, false);

        // canvas-sized even if the layer is bigger than the canvas
        assertThat(tmpLayer).isNotNull();
        Canvas canvas = comp.getCanvas();
        assertThat(tmpLayer.getWidth()).isEqualTo(canvas.getWidth());
        assertThat(tmpLayer.getHeight()).isEqualTo(canvas.getHeight());
        iconChecker.verifyNoUpdates();
    }

    @Test
    void mergeTmpDrawingLayerDown_paintsIntoExistingImage() {
        BufferedImage origImage = layer.getImage();
        layer.createTmpLayer(AlphaComposite.SrcOver, false);

        layer.mergeTmpDrawingLayerDown();

        // the tmp layer is painted onto the existing image, which isn't replaced
        assertThat(layer).imageIs(origImage);
        assertThat(comp).invariantsAreOK();
        iconChecker.verifyNoUpdates();
    }

    @Test
    void mergeTmpDrawingLayerDown_withoutTmpLayer_doesNothing() {
        BufferedImage origImage = layer.getImage();

        layer.mergeTmpDrawingLayerDown();

        assertThat(layer).imageIs(origImage);
        iconChecker.verifyNoUpdates();
    }

    @Test
    void getCanvasSizedSubImage() {
        BufferedImage image = layer.getCanvasSizedSubImage();

        assertThat(image).hasSameSizeAs(comp.getCanvas());
        if (withTranslation.isTrue()) {
            // the layer is bigger than the canvas, so a sub-image is returned
            assertThat(image).isNotSameAs(layer.getImage());
        } else {
            assertThat(image).isSameAs(layer.getImage());
        }
        iconChecker.verifyNoUpdates();
    }

    @Test
    void getFilterSourceImage() {
        var filterSourceImage = layer.getFilterSourceImage();

        assertThat(filterSourceImage).isNotNull();
        iconChecker.verifyNoUpdates();
        if (withSelection.isTrue()) {
            assertThat(filterSourceImage)
                .isNotSameAs(layer.getImage())
                .hasSameSizeAs(WithSelection.SELECTION_SHAPE);
        } else {
            assertThat(filterSourceImage).isSameAs(layer.getImage());
        }
    }

    @Test
    void getFilterSourceImage_isStableDuringPreviewSession() {
        layer.startPreviewing();
        BufferedImage sourceBefore = layer.getFilterSourceImage();

        // a preview result must not leak into the source of the next preview run
        layer.changePreviewImage(
            ImageUtils.copyImage(sourceBefore), FILTER_NAME, PREVIEWING);

        assertThat(layer.getFilterSourceImage()).isSameAs(sourceBefore);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void getSelectedSubImage(boolean copyIfNoSelection) {
        BufferedImage layerImage = layer.getImage();

        BufferedImage subImage = layer.getSelectedSubImage(copyIfNoSelection);

        assertThat(subImage).isNotNull();
        if (withSelection.isTrue()) {
            assertThat(subImage)
                .isNotSameAs(layerImage)
                .hasSameSizeAs(WithSelection.SELECTION_SHAPE);
        } else if (copyIfNoSelection) {
            assertThat(subImage)
                .isNotSameAs(layerImage)
                .hasSameSizeAs(layerImage);
        } else {
            assertThat(subImage).isSameAs(layerImage);
        }
        iconChecker.verifyNoUpdates();
    }

    record CropCase(String description, Rectangle cropRect,
                    boolean allowGrowing, boolean deleteCroppedPixels) {
        CropConfig config() {
            // the crop is not based on a selection and doesn't add a hiding mask
            return new CropConfig(false, allowGrowing, deleteCroppedPixels, false);
        }

        // the layer's content bounds relative to the cropped canvas
        Rectangle expectedContentBounds(Rectangle origBounds) {
            if (deleteCroppedPixels) {
                return new Rectangle(0, 0, cropRect.width, cropRect.height);
            }
            Rectangle bounds = allowGrowing
                ? origBounds.union(cropRect)
                : new Rectangle(origBounds);
            bounds.translate(-cropRect.x, -cropRect.y);
            return bounds;
        }

        Dimension expectedCanvasSize(Rectangle canvasBounds) {
            Rectangle newCanvas = allowGrowing
                ? cropRect
                : cropRect.intersection(canvasBounds);
            return newCanvas.getSize();
        }

        @Override
        public String toString() {
            return description; // used as the test display name
        }
    }

    static Stream<CropCase> cropCases() {
        return Stream.of(
            new CropCase("delete pixels, no growing",
                new Rectangle(3, 3, 5, 5), false, true),
            new CropCase("delete pixels, grow right & down",
                new Rectangle(3, 3, 50, 50), true, true),
            new CropCase("delete pixels, grow up & left",
                new Rectangle(-3, -3, 10, 10), true, true),
            new CropCase("keep pixels, no growing",
                new Rectangle(3, 4, 50, 50), false, false),
            new CropCase("keep pixels, growing allowed but not needed",
                new Rectangle(3, 3, 5, 5), true, false),
            new CropCase("keep pixels, grow right & down",
                new Rectangle(3, 4, 50, 50), true, false),
            new CropCase("keep pixels, grow left",
                new Rectangle(-10, 3, 20, 3), true, false),
            new CropCase("keep pixels, grow up & left",
                new Rectangle(-3, -3, 10, 10), true, false),
            new CropCase("keep pixels, grow down",
                new Rectangle(8, 5, 4, 10), true, false)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cropCases")
    void crop(CropCase testCase) {
        Rectangle origBounds = expectedOrigBounds();
        assertThat(layer).contentBoundsIsEqualTo(origBounds);

        layer.crop(testCase.cropRect(), testCase.config());

        assertThat(layer).contentBoundsIsEqualTo(
            testCase.expectedContentBounds(origBounds));
        iconChecker.verifyNoUpdates();
        assertImageCoversCanvasAfterResize(testCase.expectedCanvasSize(origBounds));
    }

    // crop() doesn't resize the canvas, so do it like the caller would,
    // and check that the layer image still covers it
    private void assertImageCoversCanvasAfterResize(Dimension newCanvasSize) {
        comp.getCanvas().resize(newCanvasSize.width, newCanvasSize.height,
            comp.getView(), true);
        assertThat(layer).imageCoversCanvas();
    }

    private Rectangle expectedOrigBounds() {
        int tx = layer.getTx();
        int ty = layer.getTy();
        return new Rectangle(tx, ty, TestComps.WIDTH - tx, TestComps.HEIGHT - ty);
    }

    @Test
    void cropToCanvasSize() {
        BufferedImage origImage = layer.getImage();

        boolean changed = layer.cropToCanvasSize();

        assertThat(changed).isEqualTo(withTranslation.isTrue());
        assertThat(layer).contentBoundsIsEqualTo(comp.getCanvasBounds());
        if (withTranslation.isTrue()) {
            assertThat(layer).imageIsNot(origImage);
        } else {
            assertThat(layer).imageIs(origImage); // nothing to crop
        }
        iconChecker.verifyNoUpdates();
    }

    @Test
    void cropToCanvasSizeWithHistory() {
        String editName = "Layer to Canvas Size";
        BufferedImage origImage = layer.getImage();
        BufferedImage origMaskImage = withMask.isTrue() ? layer.getMask().getImage() : null;

        layer.cropToCanvasSizeWithHistory();

        assertThat(layer).contentBoundsIsEqualTo(comp.getCanvasBounds());
        if (withMask.isTrue()) {
            assertThat(layer.getMask()).contentBoundsIsEqualTo(comp.getCanvasBounds());
        }
        assertThat(comp).invariantsAreOK();
        // an edit is created only if the layer was bigger than the canvas
        History.assertNumEditsIs(withTranslation.isTrue() ? 1 : 0);

        if (withTranslation.isTrue()) {
            History.undo(editName);
            assertThat(layer)
                .imageHasSameSizeAs(origImage)
                .translationIs(withTranslation.getExpectedValue());
            if (withMask.isTrue()) {
                assertThat(layer.getMask())
                    .imageHasSameSizeAs(origMaskImage)
                    .translationIs(withTranslation.getExpectedValue());
            }
            assertThat(comp).invariantsAreOK();

            History.redo(editName);
            assertThat(layer).contentBoundsIsEqualTo(comp.getCanvasBounds());
            if (withMask.isTrue()) {
                assertThat(layer.getMask()).contentBoundsIsEqualTo(comp.getCanvasBounds());
            }
            assertThat(comp).invariantsAreOK();
        }
    }

    static Stream<Arguments> flipCases() {
        return TestUtils.combinations(
            List.of(FlipDirection.values()),
            List.of(false, true)
        );
    }

    @ParameterizedTest
    @MethodSource("flipCases")
    void flip(FlipDirection direction, boolean layerTransform) {
        BufferedImage origImage = layer.getImage();
        Rectangle expectedBounds = mirrorAcrossCanvas(layer.getContentBounds(), direction);

        layer.flip(direction, layerTransform);

        assertThat(layer)
            .imageIsNot(origImage)
            .contentBoundsIsEqualTo(expectedBounds)
            .imageCoversCanvas();
        verifyEditAndIconAfterTransform(layerTransform);
    }

    private Rectangle mirrorAcrossCanvas(Rectangle b, FlipDirection direction) {
        return direction == FlipDirection.HORIZONTAL
            ? new Rectangle(comp.getCanvasWidth() - b.x - b.width, b.y, b.width, b.height)
            : new Rectangle(b.x, comp.getCanvasHeight() - b.y - b.height, b.width, b.height);
    }

    @ParameterizedTest
    @EnumSource(FlipDirection.class)
    void flip_layerTransform_canBeUndoneAndRedone(FlipDirection direction) {
        verifyUndoRedoOfLayerTransform(direction.getDisplayName(),
            () -> layer.flip(direction, true));
    }

    static Stream<Arguments> quadrantRotateCases() {
        return TestUtils.combinations(
            List.of(QuadrantAngle.values()),
            List.of(false, true)
        );
    }

    @ParameterizedTest
    @MethodSource("quadrantRotateCases")
    void rotateQuadrant(QuadrantAngle angle, boolean layerTransform) {
        BufferedImage origImage = layer.getImage();
        Rectangle origBounds = layer.getContentBounds();

        layer.rotate(angle, layerTransform);

        assertThat(layer).imageIsNot(origImage);
        if (layerTransform) {
            // the canvas is unchanged, so the rotated image must still cover it
            assertThat(layer).imageCoversCanvas();
        } else {
            // the layer moves together with the rotated composition
            assertThat(layer).contentBoundsIsEqualTo(
                rotatedWithCanvas(origBounds, angle));
        }
        verifyEditAndIconAfterTransform(layerTransform);
    }

    // where the content bounds end up if the canvas is rotated as well
    private Rectangle rotatedWithCanvas(Rectangle b, QuadrantAngle angle) {
        int canvasW = comp.getCanvasWidth();
        int canvasH = comp.getCanvasHeight();
        return switch (angle) {
            case ANGLE_90 -> new Rectangle(canvasH - b.y - b.height, b.x, b.height, b.width);
            case ANGLE_180 -> new Rectangle(canvasW - b.x - b.width, canvasH - b.y - b.height, b.width, b.height);
            case ANGLE_270 -> new Rectangle(b.y, canvasW - b.x - b.width, b.height, b.width);
        };
    }

    // Layer-level transforms record their own history edit and refresh the
    // icon, while for whole-composition transforms the caller does both.
    private void verifyEditAndIconAfterTransform(boolean layerTransform) {
        int expected = layerTransform ? 1 : 0;
        History.assertNumEditsIs(expected);
        iconChecker.verifyOnlyLayerUpdated(expected);
    }

    private void verifyUndoRedoOfLayerTransform(String editName, Runnable transform) {
        Rectangle boundsBefore = layer.getContentBounds();

        transform.run();

        Rectangle boundsAfter = layer.getContentBounds();
        History.assertNumEditsIs(1);

        History.undo(editName);
        assertThat(layer)
            .contentBoundsIsEqualTo(boundsBefore)
            .imageCoversCanvas();

        History.redo(editName);
        assertThat(layer)
            .contentBoundsIsEqualTo(boundsAfter)
            .imageCoversCanvas();
    }

    @ParameterizedTest
    @EnumSource(QuadrantAngle.class)
    void rotateQuadrant_layerTransform_canBeUndoneAndRedone(QuadrantAngle angle) {
        verifyUndoRedoOfLayerTransform(angle.getDisplayName(),
            () -> layer.rotate(angle, true));
    }

    @Test
    void rotateArbitraryAngle_layerTransform_canBeUndoneAndRedone() {
        verifyUndoRedoOfLayerTransform("Rotate Layer",
            () -> layer.rotate(Math.toRadians(30), true));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rotateByArbitraryAngle(boolean layerTransform) {
        BufferedImage origImage = layer.getImage();

        layer.rotate(Math.toRadians(30), layerTransform);

        // neither variant resizes the canvas, so the image must still cover it
        assertThat(layer)
            .imageIsNot(origImage)
            .imageCoversCanvas();
        verifyEditAndIconAfterTransform(layerTransform);
    }

    @Test
    void rotateByZeroAngle_doesNothing() {
        BufferedImage origImage = layer.getImage();

        layer.rotate(0.0, true);

        assertThat(layer).imageIs(origImage);
        History.assertNumEditsIs(0);
        iconChecker.verifyNoUpdates();
    }

    @Test
    void finalizeTransform_commitsLiveTransformWithUndoableEdit() {
        String editName = "Free Transform Layer";
        BufferedImage origImage = layer.getImage();
        Rectangle boundsBefore = layer.getContentBounds();
        Point2D center = comp.getCanvas().getImCenter();

        layer.prepareForTransform();
        layer.imTransform(AffineTransform.getRotateInstance(
            Math.toRadians(30), center.getX(), center.getY()));
        PixelitorEdit edit = layer.finalizeTransform();

        assertThat(edit).isNotNull();
        assertThat(layer)
            .imageIsNot(origImage)
            .imageCoversCanvas();
        iconChecker.verifyOnlyLayerUpdated(1);
        Rectangle boundsAfter = layer.getContentBounds();

        History.add(edit);
        History.undo(editName);
        assertThat(layer).contentBoundsIsEqualTo(boundsBefore);
        History.redo(editName);
        assertThat(layer).contentBoundsIsEqualTo(boundsAfter);
    }

    @Test
    void finalizeTransform_withoutTransform_returnsNullAndKeepsImage() {
        BufferedImage origImage = layer.getImage();

        layer.prepareForTransform();
        PixelitorEdit edit = layer.finalizeTransform();

        assertThat(edit).isNull();
        assertThat(layer).imageIs(origImage);
        History.assertNumEditsIs(0);
    }

    @Test
    void enlargeCanvas() {
        // top, right, bottom, left: all different to catch mixed-up sides, and all
        // bigger than the overhang (4) of a translated layer, so that the image
        // must always be enlarged to exactly the new canvas size
        var outsets = new Outsets(5, 6, 7, 8);
        int expectedW = TestComps.WIDTH + outsets.left() + outsets.right();
        int expectedH = TestComps.HEIGHT + outsets.top() + outsets.bottom();

        layer.enlargeCanvas(outsets);

        assertThat(layer)
            .imageSizeIs(expectedW, expectedH)
            .hasNoTranslation()
            .contentBoundsIs(0, 0, expectedW, expectedH);
        iconChecker.verifyNoUpdates();
    }

    @Test
    void enlargeCanvas_withinOverhang() {
        if (withTranslation.isFalse()) {
            return; // without translation there is no overhang to absorb the enlargement
        }
        BufferedImage origImage = layer.getImage();
        // top, right, bottom, left (top != left to catch swapped axes)
        var outsets = new Outsets(1, 0, 0, 2);
        int expectedTx = withTranslation.getExpectedTx() + outsets.left();
        int expectedTy = withTranslation.getExpectedTy() + outsets.top();

        layer.enlargeCanvas(outsets);

        assertThat(layer)
            .imageIs(origImage)
            .translationIs(expectedTx, expectedTy)
            .contentBoundsIs(expectedTx, expectedTy,
                origImage.getWidth(), origImage.getHeight());
        iconChecker.verifyNoUpdates();
    }

    @Test
    void createMovementEdit_whenImageCoversCanvas_keepsImage() {
        BufferedImage origImage = layer.getImage();

        ContentLayerMoveEdit edit = layer.createMovementEdit(layer.getTx(), layer.getTy());

        assertThat(edit).isNotNull();
        assertThat(layer).imageIs(origImage);
        iconChecker.verifyNoUpdates();
    }

    @Test
    void createMovementEdit_enlargesImageIfCanvasGotExposed() {
        BufferedImage origImage = layer.getImage();
        int prevTx = layer.getTx();
        int prevTy = layer.getTy();
        // simulates a drag that left the canvas edges uncovered
        layer.forceTranslation(3, 2);

        ContentLayerMoveEdit edit = layer.createMovementEdit(prevTx, prevTy);

        assertThat(edit).isNotNull();
        assertThat(layer)
            .imageIsNot(origImage)
            .imageCoversCanvas();
        assertThat(comp).invariantsAreOK();
        iconChecker.verifyNoUpdates();
    }

    @Test
    void duplicate() {
        // non-default values, otherwise the copying couldn't be verified
        layer.setOpacity(0.5f);
        layer.setBlendingMode(BlendingMode.MULTIPLY);

        ImageLayer duplicate = (ImageLayer) layer.copy(CopyOptions.duplicateLayer(), comp);

        assertThat(duplicate)
            .isNotSameAs(layer)
            .contentBoundsIsEqualTo(layer.getContentBounds())
            .hasBlendingMode(BlendingMode.MULTIPLY)
            .hasOpacity(0.5f)
            .hasMask(layer.hasMask());
        // the pixel data must be an independent copy
        assertThat(duplicate.getImage())
            .isNotSameAs(layer.getImage())
            .hasSameSizeAs(layer.getImage());
        if (layer.hasMask()) {
            assertThat(duplicate.getMask()).isNotSameAs(layer.getMask());
        }
        iconChecker.verifyNoUpdates();
    }

    @Test
    void applyLayerMask() {
        if (withMask.isFalse()) {
            return;
        }
        assertThat(layer).hasMask();

        BufferedImage prevImage = layer.applyLayerMask(true);

        assertThat(layer).hasNoMask();
        // the returned image is a copy of the image from before the mask was applied
        assertThat(prevImage)
            .isNotSameAs(layer.getImage())
            .hasSameSizeAs(layer.getImage());
        assertThat(comp).invariantsAreOK();
        History.assertNumEditsIs(1);
        // the icon update counts are cumulative: apply, undo and redo
        // each refresh the layer icon once
        iconChecker.verifyOnlyLayerUpdated(1);

        History.undo("Apply Layer Mask");
        assertThat(layer).hasMask();
        assertThat(comp).invariantsAreOK();
        iconChecker.verifyOnlyLayerUpdated(2);

        History.redo("Apply Layer Mask");
        assertThat(layer).hasNoMask();
        assertThat(comp).invariantsAreOK();
        iconChecker.verifyOnlyLayerUpdated(3);
    }

    static Stream<Dimension> resizeTargets() {
        return Stream.of(
            new Dimension(40, 20), // exactly 2x
            new Dimension(33, 17), // non-integer ratios, exercises the rounding correction
            new Dimension(7, 3)    // shrinking
        );
    }

    @ParameterizedTest
    @MethodSource("resizeTargets")
    void resize_keepsImageCoveringTheResizedCanvas(Dimension newCanvasSize) {
        layer.resize(newCanvasSize).join();

        // Layer.resize() doesn't resize the canvas, the caller does
        comp.getCanvas().resize(newCanvasSize.width, newCanvasSize.height,
            comp.getView(), true);
        assertThat(layer).imageCoversCanvas();
        assertThat(layer.getTx()).isLessThanOrEqualTo(0);
        assertThat(layer.getTy()).isLessThanOrEqualTo(0);
        if (withTranslation.isFalse()) {
            assertThat(layer)
                .hasNoTranslation()
                .imageSizeIs(newCanvasSize.width, newCanvasSize.height);
        }
    }

    private BufferedImage createLayerSizedImage() {
        BufferedImage img = layer.getImage();
        return ImageUtils.createSysCompatibleImage(img.getWidth(), img.getHeight());
    }

    // mimics a filter: the result has the size of the filter source image
    // (the selected area if there is a selection), and it is filled with a
    // solid color so that a wrongly placed result can be detected
    private BufferedImage createFilterResult() {
        BufferedImage src = layer.getFilterSourceImage();
        BufferedImage result = ImageUtils.createSysCompatibleImage(
            src.getWidth(), src.getHeight());
        Graphics2D g = result.createGraphics();
        g.setColor(FILTER_COLOR);
        g.fillRect(0, 0, result.getWidth(), result.getHeight());
        g.dispose();
        return result;
    }

    /**
     * Runs the first part of a filter dialog session: starts previewing,
     * shows a filter result, and optionally switches to "Show Original".
     * Returns the filter result passed to the layer.
     */
    private BufferedImage startPreviewSession(boolean showOriginal) {
        BufferedImage origImage = layer.getImage();
        BufferedImage filterResult = createFilterResult();

        layer.startPreviewing();
        layer.changePreviewImage(filterResult, FILTER_NAME, PREVIEWING);

        if (showOriginal) {
            layer.setShowOriginal(true);
            assertThat(layer)
                .stateIs(SHOW_ORIGINAL)
                .visibleImageIs(origImage);
        } else {
            assertThat(layer)
                .stateIs(PREVIEW)
                .visibleImageIs(layer.getPreviewImage());
        }
        return filterResult;
    }

    // reads the pixel at a canvas-space point, taking the layer translation into account
    private int pixelAt(BufferedImage img, int canvasX, int canvasY) {
        return img.getRGB(canvasX - layer.getTx(), canvasY - layer.getTy());
    }

    private void assertFilterResultApplied(BufferedImage img) {
        Rectangle sel = WithSelection.SELECTION_SHAPE;
        int red = FILTER_COLOR.getRGB();
        assertThat(pixelAt(img, sel.x, sel.y)).isEqualTo(red);
        assertThat(pixelAt(img, sel.x + sel.width - 1, sel.y + sel.height - 1)).isEqualTo(red);

        // just outside the selection: only changed if there is no selection
        int expectedOutside = withSelection.isTrue() ? TRANSPARENT : red;
        assertThat(pixelAt(img, sel.x - 1, sel.y)).isEqualTo(expectedOutside);
        assertThat(pixelAt(img, sel.x + sel.width, sel.y + sel.height - 1)).isEqualTo(expectedOutside);
    }

    private void assertFilterResultNotApplied(BufferedImage img) {
        Rectangle sel = WithSelection.SELECTION_SHAPE;
        assertThat(pixelAt(img, sel.x, sel.y)).isEqualTo(TRANSPARENT);
        assertThat(pixelAt(img, sel.x + sel.width - 1, sel.y + sel.height - 1)).isEqualTo(TRANSPARENT);
        assertThat(pixelAt(img, sel.x - 1, sel.y)).isEqualTo(TRANSPARENT);
        assertThat(pixelAt(img, sel.x + sel.width, sel.y + sel.height - 1)).isEqualTo(TRANSPARENT);
    }
}
