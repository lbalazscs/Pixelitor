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

import pixelitor.Canvas;
import pixelitor.Composition;
import pixelitor.CopyOptions;
import pixelitor.ImageMode;
import pixelitor.compactions.CropConfig;
import pixelitor.compactions.FlipDirection;
import pixelitor.compactions.Outsets;
import pixelitor.compactions.QuadrantAngle;
import pixelitor.filters.FilterContext;
import pixelitor.gui.View;
import pixelitor.history.*;
import pixelitor.io.ORAImageInfo;
import pixelitor.io.PXCFormat;
import pixelitor.tools.Tools;
import pixelitor.tools.transform.Transformable;
import pixelitor.tools.util.PPoint;
import pixelitor.tools.util.PRectangle;
import pixelitor.utils.ImageResizeUtils;
import pixelitor.utils.ImageUtils;
import pixelitor.utils.Messages;
import pixelitor.utils.debug.Debug;
import pixelitor.utils.debug.DebugNode;
import pixelitor.utils.debug.DebugNodes;
import pixelitor.utils.test.Assertions;

import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serial;
import java.util.concurrent.CompletableFuture;

import static java.awt.RenderingHints.*;
import static java.lang.String.format;
import static java.util.Objects.requireNonNull;
import static pixelitor.compactions.FlipDirection.HORIZONTAL;
import static pixelitor.layers.ImageLayer.State.*;
import static pixelitor.utils.ImageUtils.copyImage;
import static pixelitor.utils.ImageUtils.replaceSelectedRegion;
import static pixelitor.utils.Threads.onEDT;
import static pixelitor.utils.Thumbnails.createThumbnail;

/**
 * A layer that holds and renders pixel data from a BufferedImage.
 * <p>
 * Invariants (outside of a Move Tool drag):
 * <ul>
 *   <li>The image always covers the canvas completely, so the translation
 *   is zero or negative, and the image can be bigger than the canvas.</li>
 *   <li>The image's raster starts at the origin (no sub-images).</li>
 *   <li>The {@link State} is NORMAL unless a filter dialog is open, and the
 *   preview resources exist only in the other states.</li>
 * </ul>
 * Setting a new image doesn't update the layer icon, because that is the
 * caller's responsibility.
 */
public class ImageLayer extends ContentLayer implements Drawable, Transformable {
    // A safeguard against absurd image allocations resulting from extreme transforms.
    // A maximum canvas (9999x9999) rotated 45° requires ~200 MP, so 250 MP provides
    // headroom while preventing multi-gigabyte allocations or integer overflow.
    private static final long MAX_TRANSFORM_PIXELS = 250_000_000L;

    public enum State {
        NORMAL, // no GUI filter is running on the layer
        PREVIEW, // a filter dialog is shown
        SHOW_ORIGINAL // a filter dialog is shown, and "Show Original" is checked
    }

    @Serial
    private static final long serialVersionUID = 2L;

    // The result of a geometric transformation.
    private record TransformResult(BufferedImage image, int tx, int ty) {
    }

    //
    // all variables are transient
    //
    private transient State state = NORMAL;

    private transient TmpLayer tmpLayer;

    /**
     * The regular image content of this image layer.
     * Transient because BufferedImage can't be directly serialized.
     */
    protected transient BufferedImage image = null;

    /**
     * The image shown during filter previews.
     */
    private transient BufferedImage previewImage;

    /**
     * The source image for filters, which can differ
     * from the layer's image if there is a selection.
     * Cached only during filter preview sessions.
     */
    private transient BufferedImage filterSourceImage;

    // the current transform to be applied for live preview during a free transform session
    private transient AffineTransform liveTransform;

    // the layer's own translation when the session started, as a transform
    private transient AffineTransform originalTransform;

    private ImageLayer(Composition comp, String name) {
        super(comp, name);
    }

    public ImageLayer(Composition comp, BufferedImage image, String name) {
        this(comp, image, name, 0, 0);
    }

    /**
     * Creates a new layer with the given image and initial translation.
     */
    public ImageLayer(Composition comp, BufferedImage image,
                      String name, int tx, int ty) {
        super(comp, name);

        setImage(image);

        // has to be set before creating the icon image
        // because it could be nonzero when duplicating
        setTranslation(tx, ty);
    }

    /**
     * Creates a new, empty (fully transparent) image layer.
     */
    public static ImageLayer createEmpty(Composition comp, String name) {
        ImageLayer imageLayer = new ImageLayer(comp, name);

        BufferedImage emptyImage = imageLayer.createEmptyLayerImage(
            comp.getCanvasWidth(), comp.getCanvasHeight());
        imageLayer.setImage(emptyImage);

        return imageLayer;
    }

    /**
     * Creates a layer from an external (pasted or drag-and-dropped)
     * image, centering and padding it to fit the canvas.
     */
    public static ImageLayer fromExternalImage(BufferedImage externalImg,
                                               Composition comp,
                                               String layerName) {
        ImageLayer layer = new ImageLayer(comp, layerName);

        Canvas canvas = comp.getCanvas();
        int canvasWidth = canvas.getWidth();
        int canvasHeight = canvas.getHeight();
        int imgWidth = externalImg.getWidth();
        int imgHeight = externalImg.getHeight();

        int newWidth = Math.max(canvasWidth, imgWidth);
        int newHeight = Math.max(canvasHeight, imgHeight);

        BufferedImage finalImage;
        if (imgWidth < canvasWidth || imgHeight < canvasHeight) {
            finalImage = layer.createEmptyLayerImage(newWidth, newHeight);
            Graphics2D g = finalImage.createGraphics();
            g.drawImage(externalImg, (newWidth - imgWidth) / 2, (newHeight - imgHeight) / 2, null);
            g.dispose();
        } else {
            finalImage = ImageUtils.toSysCompatibleImage(externalImg);
        }

        layer.setImage(finalImage);
        // center the (at least canvas-sized) image on the canvas; always <= 0
        layer.setTranslation((canvasWidth - newWidth) / 2, (canvasHeight - newHeight) / 2);

        return layer;
    }

    @Serial
    private void writeObject(ObjectOutputStream out) throws IOException {
        out.defaultWriteObject();
        PXCFormat.serializeImage(out, image);
    }

    @Serial
    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        // the other transient fields already have the right default (null) values,
        // but the field initializers don't run when deserializing.
        state = NORMAL;

        in.defaultReadObject();
        setImage(PXCFormat.deserializeImage(in));
    }

    public State getState() {
        return state;
    }

    private void setState(State newState) {
        state = newState;
        if (newState != NORMAL) {
            return;
        }

        // back to normal: release the preview resources
        flushUnlessLayerImage(previewImage);
        previewImage = null;
        flushUnlessLayerImage(filterSourceImage);
        filterSourceImage = null;
    }

    // Without a selection the preview resources can be the layer's own
    // image, which stays in use and must not be flushed.
    private void flushUnlessLayerImage(BufferedImage img) {
        if (img != null && img != image) {
            img.flush();
        }
    }

    /**
     * Sets whether to show the original image instead of
     * the filter preview during a filter dialog session.
     */
    @Override
    public void setShowOriginal(boolean showOriginal) {
        State targetState = showOriginal ? SHOW_ORIGINAL : PREVIEW;
        if (state == targetState) {
            return;
        }

        setState(targetState);
        imageRefChanged();
        update();
    }

    @Override
    protected ImageLayer createTypeSpecificCopy(CopyOptions options, Composition newComp) {
        BufferedImage imageCopy = copyImage(image);
        String copyName = options.createLayerCopyName(name);
        return new ImageLayer(newComp, imageCopy, copyName, getTx(), getTy());
    }

    @Override
    public BufferedImage getImage() {
        return image;
    }

    @Override
    public BufferedImage getFilterSourceImage() {
        if (state == NORMAL) {
            return getSelectedSubImage(false);
        }

        if (filterSourceImage == null) {
            filterSourceImage = getSelectedSubImage(false);
        }
        return filterSourceImage;
    }

    @Override
    public BufferedImage getSelectedSubImage(boolean copyIfNoSelection) {
        var selection = comp.getSelection();
        if (selection == null) { // no selection => return full image
            return copyIfNoSelection ? copyImage(image) : image;
        }

        // there is selection
        return ImageUtils.extractSelectedRegion(image,
            selection, getTx(), getTy());
    }

    @Override
    public BufferedImage getCanvasSizedSubImage() {
        return canvasSizedPartOf(image);
    }

    private BufferedImage getCanvasSizedVisibleImage() {
        return canvasSizedPartOf(getVisibleImage());
    }

    // all the images of a layer have the same size, so
    // isBigLayer() can be evaluated on the current image
    private BufferedImage canvasSizedPartOf(BufferedImage src) {
        if (!isBigLayer()) {
            return src;
        }
        return src.getSubimage(-getTx(), -getTy(),
            comp.getCanvasWidth(), comp.getCanvasHeight());
    }

    /**
     * Returns the currently visible image, which may be the original
     * or a filter preview, including the off-canvas parts.
     */
    public BufferedImage getVisibleImage() {
        BufferedImage visibleImage = switch (state) {
            case NORMAL, SHOW_ORIGINAL -> image;
            case PREVIEW -> previewImage;
        };

        assert visibleImage != null : "state = " + state + " in " + getName();
        return visibleImage;
    }

    /**
     * Returns a transparent image, but it's overridden in the
     * {@link LayerMask} subclass to return a white image.
     */
    protected BufferedImage createEmptyLayerImage(int width, int height) {
        return ImageUtils.createSysCompatibleImage(width, height);
    }

    @Override
    public BufferedImage toImage(boolean applyMask, boolean applyOpacity) {
        if (!usesMask() && getOpacity() == 1.0f) {
            return getCanvasSizedVisibleImage();
        }
        return super.toImage(applyMask, applyOpacity);
    }

    @Override
    public ORAImageInfo getORAImageInfo() {
        return new ORAImageInfo(image, getTx(), getTy());
    }

    @Override
    public boolean isRasterizable() {
        return false;
    }

    private void setPreviewWithSelection(BufferedImage newPreview) {
        previewImage = replaceSelectedRegion(previewImage, newPreview, false, this);

        setState(PREVIEW);
        imageRefChanged();
        update();
    }

    private void setImageWithSelection(BufferedImage newImage, boolean isUndoRedo) {
        image = replaceSelectedRegion(image, newImage, isUndoRedo, this);
        imageRefChanged();

        comp.invalidateImageCache();
        invalidateMaskedImageCache();
    }

    @Override
    public void setImage(BufferedImage newImage) {
        BufferedImage prevRef = image;
        image = requireNonNull(newImage);

        assert image != prevRef;
        imageRefChanged();

        assert Assertions.rasterStartsAtOrigin(newImage);

        comp.invalidateImageCache();
        invalidateMaskedImageCache();

        if (prevRef != null && prevRef != image) {
            prevRef.flush();
        }
    }

    /**
     * Replaces the layer's image and creates a corresponding history edit.
     */
    public void replaceImage(BufferedImage newImage, String editName) {
        BufferedImage prevImage = image;
        setImage(newImage);

        History.add(new ImageEdit(editName, comp, this, prevImage, true));
        update();
        updateIconImage();
    }

    void replaceTranslatedImage(BufferedImage newImage, String editName, int newTx, int newTy) {
        int prevTx = getTx();
        int prevTy = getTy();
        setTranslation(newTx, newTy);

        BufferedImage prevImage = image;
        setImage(newImage);

        History.add(createTranslatedImageEdit(editName, prevImage, prevTx, prevTy));
        update();
        updateIconImage();
    }

    /**
     * Prepares the layer for a filter preview session.
     */
    @Override
    public void startPreviewing() {
        assert state == NORMAL : "state was " + state;

        if (comp.hasSelection()) {
            // if we have a selection, then the preview image reference can't be simply
            // the image reference, because when we draw into the preview image, we would
            // also draw on the real image, and after cancel we would still have the
            // changed version.
            previewImage = copyImage(image);
        } else {
            // if there is no selection, then there is no problem, because
            // the previewImage reference will be overwritten
            previewImage = image;
        }
        setState(PREVIEW);
    }

    /**
     * Ends a filter preview session and cleans up resources.
     */
    @Override
    public void stopPreviewing() {
        assert state == PREVIEW || state == SHOW_ORIGINAL;
        assert previewImage != null;

        setState(NORMAL);

        // so that layer mask transparency image is regenerated
        // from the real image after the previews
        imageRefChanged();

        update();
    }

    /**
     * Commits the result of a filter preview and adds a history edit if needed.
     */
    @Override
    public void onFilterDialogAccepted(String filterName) {
        assert state == PREVIEW || state == SHOW_ORIGINAL;
        assert previewImage != null;

        // the backup image passed to the history edit must
        // be different from the layer's actual image
        BufferedImage backup = getSelectedSubImage(true);
        History.add(new ImageEdit(filterName, comp, this,
            backup, false));

        image = previewImage;
        imageRefChanged();
        updateIconImage();

        boolean wasShowOriginal = state == SHOW_ORIGINAL;
        setState(NORMAL);

        if (wasShowOriginal) {
            update();
        }
    }

    /**
     * Cancels a filter preview, discarding any changes.
     */
    @Override
    public void onFilterDialogCanceled() {
        stopPreviewing();
    }

    /**
     * Updates the image shown during a filter preview.
     */
    @Override
    public void changePreviewImage(BufferedImage newPreview, String filterName, FilterContext context) {
        if (state == NORMAL) {
            throw new IllegalStateException(format(
                "change preview in normal state, filter = %s, context = %s, class = %s",
                filterName, context, getClass().getSimpleName()));
        }

        assert previewImage != null :
            format("previewImage was null with %s, context = %s, class = %s",
                filterName, context, getClass().getSimpleName());

        assert newPreview != null;
        assert newPreview != image;

        setPreviewWithSelection(newPreview);
    }

    /**
     * Applies the result of a non-interactive filter operation.
     */
    @Override
    public void filterWithoutDialogFinished(BufferedImage src, BufferedImage dest, FilterContext context, String filterName) {
        requireNonNull(src);
        requireNonNull(dest);

        assert dest != image : filterName + " returned the original image, context = " + context;

        comp.setDirty(true);

        // filters without dialog run in the normal state
        assert state == NORMAL;

        setImageWithSelection(dest, false);

        if (context.needsUndo()) {
            var edit = new ImageEdit(filterName, comp, this,
                src, false);
            History.add(edit);
        }

        update();
        updateIconImage();
    }

    @Override
    public void changeImageForUndoRedo(BufferedImage img, boolean ignoreSelection) {
        requireNonNull(img);
        assert img != image;
        assert state == NORMAL;

        if (ignoreSelection) {
            setImage(img);
        } else {
            setImageWithSelection(img, true);
        }
    }

    /**
     * Returns the image bounds in image space, optionally
     * excluding the transparent pixels at the edges.
     */
    @Override
    public Rectangle getContentBounds(boolean includeTransparent) {
        if (includeTransparent) {
            return new Rectangle(getTx(), getTy(), image.getWidth(), image.getHeight());
        } else {
            Rectangle rect = ImageUtils.calcOpaqueBounds(image);
            if (rect != null) {
                rect.translate(getTx(), getTy());
            }
            return rect;
        }
    }

    @Override
    public int getPixelAtPoint(Point p) {
        return HitTesting.getPixelAt(this, image, p);
    }

    /**
     * Enlarges the image (keeping its pixels) so that it covers the given area,
     * which is relative to the current canvas origin.
     */
    private void enlargeImage(Rectangle areaToCover) {
        Rectangle current = getContentBounds();
        Rectangle target = current.union(areaToCover);

        BufferedImage enlarged = createImageWithContentAt(
            target.width, target.height, current.x - target.x, current.y - target.y);

        // the new translation is the image position relative to the area to cover
        setTranslation(target.x - areaToCover.x, target.y - areaToCover.y);
        setImage(enlarged);
    }

    /**
     * Returns a new image of the given size, filled with the "empty" value of this
     * layer type (transparent for image layers, white for masks), with the current
     * image drawn into it at (x, y).
     */
    private BufferedImage createImageWithContentAt(int width, int height, int x, int y) {
        BufferedImage result = createEmptyLayerImage(width, height);
        Graphics2D g = result.createGraphics();
        g.setComposite(AlphaComposite.Src); // exact copy, no blending rounding
        g.drawImage(image, x, y, null);
        g.dispose();
        return result;
    }

    @Override
    public void flip(FlipDirection direction, boolean layerTransform) {
        int newTx = getTx();
        int newTy = getTy();
        if (direction == HORIZONTAL) {
            newTx = comp.getCanvasWidth() - image.getWidth() - getTx();
        } else {
            newTy = comp.getCanvasHeight() - image.getHeight() - getTy();
        }

        BufferedImage dest = ImageUtils.createImageWithSameCM(image);
        drawTransformedCopy(image, dest, direction.createImTransform(image));

        commitTransformedImage(dest, newTx, newTy, layerTransform, direction.getDisplayName());
    }

    @Override
    public void rotate(QuadrantAngle angle, boolean layerTransform) {
        if (layerTransform) {
            rotateOnlyThisLayer(angle);
        } else {
            rotateFullComp(angle);
        }
    }

    @Override
    public void rotate(double angleRadians, boolean layerTransform) {
        if (Math.abs(angleRadians) < 1.0e-12) {
            return;
        }

        Point2D canvasCenter = comp.getCanvas().getImCenter();
        AffineTransform rotation = AffineTransform.getRotateInstance(
            angleRadians, canvasCenter.getX(), canvasCenter.getY());
        rotateImage(rotation, VALUE_INTERPOLATION_BILINEAR, "Rotate Layer", layerTransform);
    }

    // this is a layer-only transform, the canvas does not change
    private void rotateOnlyThisLayer(QuadrantAngle angle) {
        Point2D canvasCenter = comp.getCanvas().getImCenter();
        AffineTransform rotation = AffineTransform.getQuadrantRotateInstance(
            angle.getAngleDegrees() / 90, canvasCenter.getX(), canvasCenter.getY());
        // nearest neighbor is exact for multiples of 90 degrees
        rotateImage(rotation, VALUE_INTERPOLATION_NEAREST_NEIGHBOR, angle.getDisplayName(), true);
    }

    // Rotates the image with a transform given relative to the canvas.
    private void rotateImage(AffineTransform rotation, Object interpolationHint,
                             String editName, boolean layerTransform) {
        // the transform must also include the layer's current translation
        // (applied to a copy, so the argument isn't mutated)
        AffineTransform transform = new AffineTransform(rotation);
        transform.translate(getTx(), getTy());

        TransformResult result = applyTransform(image, transform, interpolationHint);
        if (result == null) {
            throw new IllegalStateException(
                "transform resulted in an empty or excessively large image");
        }
        commitTransformedImage(result.image(), result.tx(), result.ty(), layerTransform, editName);
    }

    // this is a full composition transform, the canvas will also be rotated
    private void rotateFullComp(QuadrantAngle angle) {
        // the canvas dimensions are still the ones from before the rotation
        int canvasW = comp.getCanvasWidth();
        int canvasH = comp.getCanvasHeight();
        int imgW = image.getWidth();
        int imgH = image.getHeight();
        int tx = getTx();
        int ty = getTy();

        // an exhaustive switch expression: adding a new angle won't compile until handled
        Point newTranslation = switch (angle) {
            case ANGLE_90 -> new Point(canvasH - imgH - ty, tx);
            case ANGLE_180 -> new Point(canvasW - imgW - tx, canvasH - imgH - ty);
            case ANGLE_270 -> new Point(ty, canvasW - imgW - tx);
        };

        BufferedImage dest = angle.createDestImage(image);
        drawTransformedCopy(image, dest, angle.createImTransform(image));

        setTranslation(newTranslation.x, newTranslation.y);
        setImage(dest);
    }

    // Draws the image into the destination as an exact copy (no blending).
    // Nearest neighbor is exact for flips and multiples of 90 degrees.
    private static void drawTransformedCopy(BufferedImage src, BufferedImage dest,
                                            AffineTransform transform) {
        Graphics2D g = dest.createGraphics();
        g.setComposite(AlphaComposite.Src);
        g.setRenderingHint(KEY_INTERPOLATION, VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.setTransform(transform);
        g.drawImage(src, 0, 0, null);
        g.dispose();
    }

    // Installs the result of a geometric transform: as an undoable layer-level
    // operation, or silently as part of a composition-level operation whose
    // caller takes care of the history and the UI updates.
    private void commitTransformedImage(BufferedImage newImage, int newTx, int newTy,
                                        boolean layerTransform, String editName) {
        if (layerTransform) {
            replaceTranslatedImage(newImage, editName, newTx, newTy);
        } else {
            setTranslation(newTx, newTy);
            setImage(newImage);
        }
    }

    @Override
    public void setTranslation(int tx, int ty) {
        // don't allow positive translations for image layers,
        // because the image must always fully cover the canvas
        if (tx > 0 || ty > 0) {
            throw new IllegalArgumentException("tx = " + tx + ", ty = " + ty + ", this = " + this);
        }
        super.setTranslation(tx, ty);
    }

    /**
     * Sets the layer's translation, skipping the "no positive translation" check
     * of {@link #setTranslation}. Needed temporarily while the layer is moved
     * so that the image doesn't cover the canvas.
     */
    public void forceTranslation(int tx, int ty) {
        super.setTranslation(tx, ty);
    }

    @Override
    public void crop(Rectangle cropRect, CropConfig config) {
        assert !cropRect.isEmpty() : "empty crop rectangle: " + cropRect;

        boolean deleteCropped = config.deleteCroppedPixels();
        if (!deleteCropped && !config.allowGrowing()) {
            // the simple case: it's guaranteed that the image will
            // cover the new canvas, so just set the new translation
            super.crop(cropRect, config);
            return;
        }

        boolean imageCoversNewCanvas = getContentBounds().contains(cropRect);

        if (deleteCropped) {
            // the cropRect is in image space, but relative to the canvas,
            // so it's translated to get the correct image coordinates
            int cropX = cropRect.x - getTx();
            int cropY = cropRect.y - getTy();

            // the new image has exactly the size of the crop rectangle (this can
            // also grow the image), and the new translation is always zero;
            // keep ImageUtils.crop() when not growing to preserve non-sys-compatible ColorModels
            BufferedImage newImage = imageCoversNewCanvas
                ? ImageUtils.crop(image, cropX, cropY, cropRect.width, cropRect.height)
                : createImageWithContentAt(cropRect.width, cropRect.height, -cropX, -cropY);
            setImage(newImage);
            setTranslation(0, 0);
        } else if (imageCoversNewCanvas) {
            // no need to change the image, just set the translation
            super.crop(cropRect, config);
        } else {
            // the pixels are kept, but the image has to be enlarged,
            // and the translation will not be zero
            enlargeImage(cropRect);
        }
    }

    /**
     * Crops the layer to the canvas size and records the action in history.
     */
    public void cropToCanvasSizeWithHistory() {
        BufferedImage backupImage = getImage();
        // must be created before the change
        var translationEdit = new TranslationEdit(comp, this, true);

        boolean changed = cropToCanvasSize();
        if (!changed) {
            Messages.showStatusMessage("The layer <b>\"%s\"</b> was already the same size (%dx%d) as the canvas."
                .formatted(getName(), comp.getCanvasWidth(), comp.getCanvasHeight()));
            return;
        }

        boolean maskChanged = false;
        BufferedImage maskBackupImage = null;
        if (hasMask()) {
            maskBackupImage = mask.getImage();
            maskChanged = mask.cropToCanvasSize();
        }

        ImageEdit imageEdit;
        String editName = "Layer to Canvas Size";
        if (maskChanged) {
            imageEdit = new ImageAndMaskEdit(editName, comp, this, backupImage, maskBackupImage);
        } else {
            // no mask or no mask change, a simple ImageEdit will do
            imageEdit = new ImageEdit(editName, comp, this, backupImage, true);
            imageEdit.setFadeable(false);
        }
        History.add(new MultiEdit(editName, comp, translationEdit, imageEdit));

        Messages.showStatusMessage("The layer <b>\"%s\"</b> was cropped to %dx%d from %dx%d."
            .formatted(getName(), comp.getCanvasWidth(), comp.getCanvasHeight(), backupImage.getWidth(), backupImage.getHeight()));
    }

    /**
     * Crops the layer to the canvas size without creating a history edit.
     */
    public boolean cropToCanvasSize() {
        if (!isBigLayer()) {
            return false; // nothing changed
        }

        BufferedImage newImage = ImageUtils.crop(image,
            -getTx(), -getTy(),
            comp.getCanvasWidth(), comp.getCanvasHeight());

        setImage(newImage);
        setTranslation(0, 0);

        return true; // there was a change
    }

    @Override
    public void enlargeCanvas(Outsets out) {
        // all coordinates in this method are
        // relative to the previous canvas state
        Rectangle imageBounds = getContentBounds();
        Rectangle canvasBounds = comp.getCanvasBounds();

        int newX = canvasBounds.x - out.left();
        int newY = canvasBounds.y - out.top();
        int newWidth = canvasBounds.width + out.left() + out.right();
        int newHeight = canvasBounds.height + out.top() + out.bottom();
        var newCanvasBounds = new Rectangle(newX, newY, newWidth, newHeight);

        if (imageBounds.contains(newCanvasBounds)) {
            // even after the canvas enlargement, the image does not need to be enlarged
            setTranslation(getTx() + out.left(), getTy() + out.top());
        } else {
            enlargeImage(newCanvasBounds);
        }
    }

    @Override
    public TmpLayer createTmpLayer(Composite c, boolean softSelection) {
        tmpLayer = new TmpLayer(this, c, softSelection);
        return tmpLayer;
    }

    @Override
    public void mergeTmpDrawingLayerDown() {
        if (tmpLayer == null) {
            return;
        }

        Graphics2D g = image.createGraphics();
        tmpLayer.paintOn(g, -getTx(), -getTy());
        g.dispose();

        tmpLayer.dispose();
        tmpLayer = null;
    }

    private boolean imageCoversCanvas() {
        return getContentBounds().contains(comp.getCanvasBounds());
    }

    @Override
    ContentLayerMoveEdit createMovementEdit(int prevTx, int prevTy) {
        // a backup image is needed only if the image
        // has to be enlarged to cover the canvas again
        BufferedImage backupImage = null;
        if (!imageCoversCanvas()) {
            backupImage = image;
            enlargeImage(comp.getCanvasBounds());
        }
        return new ContentLayerMoveEdit(this, backupImage, prevTx, prevTy);
    }

    @Override
    public PixelitorEdit finalizeMovement() {
        PixelitorEdit edit = super.finalizeMovement();
        updateIconImage();
        return edit;
    }

    @Override
    public CompletableFuture<Void> resize(Dimension newSize) {
        int canvasW = comp.getCanvasWidth();
        int canvasH = comp.getCanvasHeight();

        // The image edges (in canvas space) are scaled outwards, with exact integer
        // arithmetic: the left/top edge rounds down (so it stays <= 0), and the
        // right/bottom edge rounds up (so it is >= the new canvas size, because
        // tx + imageWidth >= canvasWidth before the resize).
        int newTx = (int) Math.floorDiv((long) getTx() * newSize.width, canvasW);
        int newTy = (int) Math.floorDiv((long) getTy() * newSize.height, canvasH);
        int right = (int) Math.ceilDiv(
            (long) (getTx() + image.getWidth()) * newSize.width, canvasW);
        int bottom = (int) Math.ceilDiv(
            (long) (getTy() + image.getHeight()) * newSize.height, canvasH);
        int imgTargetWidth = right - newTx;
        int imgTargetHeight = bottom - newTy;

        assert newTx <= 0 && newTy <= 0 : "newTx = " + newTx + ", newTy = " + newTy;
        assert right >= newSize.width && bottom >= newSize.height;
        assert (long) imgTargetWidth * imgTargetHeight < Integer.MAX_VALUE :
            "target = " + imgTargetWidth + "x" + imgTargetHeight
                + ", tx = " + getTx() + ", ty = " + getTy()
                + ", image = " + image.getWidth() + "x" + image.getHeight()
                + ", canvas = " + canvasW + "x" + canvasH + ", newSize = " + newSize;

        return ImageResizeUtils
            .resizeAsync(image, imgTargetWidth, imgTargetHeight)
            .thenAcceptAsync(resizedImg -> {
                setImage(resizedImg);
                setTranslation(newTx, newTy);
            }, onEDT);
    }

    /**
     * Returns true if the layer image is bigger than the canvas.
     */
    private boolean isBigLayer() {
        return image.getWidth() > comp.getCanvasWidth()
            || image.getHeight() > comp.getCanvasHeight();
    }

    @Override
    public void paint(Graphics2D g, boolean firstVisibleLayer) {
        if (liveTransform != null) { // we are in a free-transform session
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.transform(liveTransform);
                g2.drawImage(image, 0, 0, null);
            } finally {
                g2.dispose();
            }
        } else {
            // no active transform, so paint normally
            BufferedImage visibleImage = getVisibleImage();

            if (tmpLayer == null) {
                paintWithoutTmpLayer(g, visibleImage, firstVisibleLayer);
            } else { // we are in the middle of a brush stroke
                paintWithTmpLayer(g, visibleImage);
            }
        }
    }

    protected void paintWithoutTmpLayer(Graphics2D g,
                                        BufferedImage visibleImage,
                                        boolean firstVisibleLayer) {
        if (Tools.isDrawingShapes() && isActive() && !isEditingMask()) {
            paintLayerWithShapes(g, visibleImage, firstVisibleLayer);
        } else { // the simple case
            g.drawImage(visibleImage, getTx(), getTy(), null);
        }
    }

    private void paintWithTmpLayer(Graphics2D g, BufferedImage visibleImage) {
        if (isNormalAndOpaque()) {
            g.drawImage(visibleImage, getTx(), getTy(), null);
            tmpLayer.paintOn(g, 0, 0);
        } else {
            // The composite of the graphics is already set up, but the layer
            // and the temporary layer must be merged first, and only the
            // result can be painted with the layer's blending mode and opacity.
            // Only the canvas area is visible, so a canvas-sized buffer is
            // enough. It is owned by the TmpLayer and reused during the stroke.
            BufferedImage merged = tmpLayer.getMergeBuffer(comp.getCanvas());
            int tx = getTx();
            int ty = getTy();

            Graphics2D mergedG = merged.createGraphics();
            try {
                // Normally the layer image covers the canvas, so the Src
                // drawing below overwrites every pixel of the reused buffer.
                // Otherwise (for example while the layer is being dragged)
                // the leftovers from a previous repaint must be cleared.
                boolean coversCanvas = tx <= 0 && ty <= 0
                    && tx + visibleImage.getWidth() >= merged.getWidth()
                    && ty + visibleImage.getHeight() >= merged.getHeight();
                if (!coversCanvas) {
                    mergedG.setComposite(AlphaComposite.Clear);
                    mergedG.fillRect(0, 0, merged.getWidth(), merged.getHeight());
                }

                // exact copy of the layer content into canvas space
                mergedG.setComposite(AlphaComposite.Src);
                mergedG.drawImage(visibleImage, tx, ty, null);

                // The buffer is in canvas space, so no offset is needed.
                // paintOn also sets the composite of the temporary layer.
                tmpLayer.paintOn(mergedG, 0, 0);
            } finally {
                mergedG.dispose();
            }

            // now draw the merged layer-brush image on the target Graphics
            // with the layer composite
            g.drawImage(merged, 0, 0, null);
        }
    }

    /**
     * Paints the current layer and the unrasterized shapes from the
     * shapes tool on top of it, onto the given Graphics context.
     */
    protected void paintLayerWithShapes(Graphics2D g,
                                        BufferedImage visibleImage,
                                        boolean firstVisibleLayer) {
        if (firstVisibleLayer) {
            // create a copy of the graphics, because we don't want to
            // mess with the clipping of the original
            Graphics2D gCopy = (Graphics2D) g.create();
            gCopy.drawImage(visibleImage, getTx(), getTy(), null);
            comp.applySelectionClipping(gCopy);
            Tools.SHAPES.paintOverActiveLayer(gCopy);
            gCopy.dispose();
        } else {
            // We need to draw inside the layer, but only temporarily.
            // When the mouse is released, then the shape will become part of
            // the image pixels.
            // But, until then, the image and the shape have to be mixed first
            // and then the result must be composited into the main Graphics,
            // otherwise we don't get the correct result if this layer is not the
            // first visible layer and has a blending mode other than normal.
            BufferedImage tmp = comp.getCanvas().createTmpImage();
            Graphics2D tmpG = tmp.createGraphics();
            tmpG.drawImage(visibleImage, getTx(), getTy(), null);

            comp.applySelectionClipping(tmpG);
            Tools.SHAPES.paintOverActiveLayer(tmpG);
            tmpG.dispose();

            g.drawImage(tmp, 0, 0, null);
            tmp.flush();
        }
    }

    @Override
    public void debugImages() {
        Debug.debugImage(image, "image");
        if (previewImage != null) {
            Debug.debugImage(previewImage, "previewImage");
        } else {
            Messages.showInfo("No Preview", "previewImage is null");
        }
    }

    // called when the visible image's variable
    // points to a new reference
    protected void imageRefChanged() {
        // empty here, but overridden in LayerMask
        // to update the transparency image
    }

    @Override
    public BufferedImage createIconThumbnail() {
        BufferedImage bigImg = getCanvasSizedSubImage();
        return createThumbnail(bigImg, thumbCheckerboardPainter);
    }

    /**
     * Deletes the layer mask, but its effect is transferred
     * to the transparency of the layer.
     * Returns the previous layer image before the mask was applied.
     */
    public BufferedImage applyLayerMask(boolean addToHistory) {
        BufferedImage prevLayerImage = copyImage(image);
        LayerMask prevMask = mask;
        MaskViewMode prevMaskViewMode = comp.getMaskViewMode();

        // the layer and the mask can have independent translations
        mask.applyTo(image,
            mask.getTx() - getTx(),
            mask.getTy() - getTy());

        deleteMask(false);

        if (addToHistory) {
            History.add(new ApplyLayerMaskEdit(this, prevMask,
                prevLayerImage, prevMaskViewMode));
        }

        updateIconImage();
        return prevLayerImage;
    }

    @Override
    public BufferedImage transformImage(BufferedImage src) {
        throw new UnsupportedOperationException();
    }

    public BufferedImage getPreviewImage() {
        return previewImage;
    }

    public void convertMode(ImageMode mode) {
        setImage(mode.convert(image));
    }

    @Override
    public String getTypeString() {
        return "Image Layer";
    }

    @Override
    public void repaintRegion(PPoint start, PPoint end, double thickness) {
        invalidateMaskedImageCache();
        comp.repaintRegion(start, end, thickness);
    }

    @Override
    public void repaintRegion(PRectangle area) {
        invalidateMaskedImageCache();
        comp.repaintRegion(area);
    }

    @Override
    public DebugNode createDebugNode(String key) {
        DebugNode node = super.createDebugNode(key);

        node.addAsString("state", state);
        node.add(DebugNodes.createBufferedImageNode("image", image));

        return node;
    }

    // --- Transformable implementation ---

    @Override
    public void prepareForTransform() {
        liveTransform = null;
        originalTransform = AffineTransform.getTranslateInstance(getTx(), getTy());
    }

    @Override
    public void imTransform(AffineTransform at) {
        // the given transform is relative to the canvas origin, but the
        // image is drawn at its own translation
        liveTransform = new AffineTransform(at);
        liveTransform.concatenate(originalTransform);

        comp.invalidateImageCache();
        invalidateMaskedImageCache();
        // the repaint will be triggered by target.updateUI(view) in TransformBox
    }

    @Override
    public PixelitorEdit finalizeTransform() {
        // no net transform (for example the user just clicked without dragging)
        if (liveTransform == null || liveTransform.equals(originalTransform)) {
            cancelTransform(); // clean up state
            return null;
        }

        BufferedImage origImage = image;
        int origTx = getTx();
        int origTy = getTy();

        TransformResult result = applyTransform(
            origImage, liveTransform, VALUE_INTERPOLATION_BILINEAR);
        if (result == null) {
            Messages.showInfo("Transform Canceled",
                "The transformed layer would be too large.");
            cancelTransform();
            return null;
        }

        // commit the changes, clean up, and create the history edit
        setImage(result.image());
        setTranslation(result.tx(), result.ty());
        liveTransform = null;
        updateIconImage();

        return createTranslatedImageEdit("Free Transform Layer", origImage, origTx, origTy);
    }

    private PixelitorEdit createTranslatedImageEdit(String editName, BufferedImage backupImage, int origTx, int origTy) {
        return new MultiEdit(editName, comp,
            new ImageEdit("", comp, this, backupImage, true),
            new TranslationEdit(comp, this, origTx, origTy, false));
    }

    /**
     * Applies a geometric transform to a source image, returning a new image and translation.
     * The returned image is guaranteed to cover the canvas bounds.
     */
    private TransformResult applyTransform(
        BufferedImage sourceImage, AffineTransform transform, Object interpolationHint) {
        // the initial bounds of the image in its own coordinate space
        var sourceBounds = new Rectangle(0, 0, sourceImage.getWidth(), sourceImage.getHeight());

        // the bounds of the transformed image in canvas coordinates
        Rectangle2D transformedBounds = transform.createTransformedShape(sourceBounds).getBounds2D();

        // the new image must be large enough to contain the transformed image and cover the canvas
        Rectangle2D union = transformedBounds.createUnion(comp.getCanvasBounds());

        int newTx = (int) Math.floor(union.getMinX()); // <= 0 because the union contains the canvas
        int newTy = (int) Math.floor(union.getMinY());
        int newWidth = (int) Math.ceil(union.getMaxX()) - newTx;
        int newHeight = (int) Math.ceil(union.getMaxY()) - newTy;

        long pixelCount = (long) newWidth * newHeight;
        if (newWidth <= 0 || newHeight <= 0 || pixelCount > MAX_TRANSFORM_PIXELS) {
            return null; // invalid transform resulted in empty or absurdly large image
        }

        BufferedImage newImage = createEmptyLayerImage(newWidth, newHeight);
        Graphics2D g = newImage.createGraphics();
        g.setRenderingHint(KEY_INTERPOLATION, interpolationHint);

        // create a transform for drawing into the new buffer, which translates
        // the main transform to the new buffer's origin
        AffineTransform drawTransform = (AffineTransform) transform.clone();
        drawTransform.preConcatenate(AffineTransform.getTranslateInstance(-newTx, -newTy));

        g.setTransform(drawTransform);
        g.drawImage(sourceImage, 0, 0, null);
        g.dispose();

        return new TransformResult(newImage, newTx, newTy);
    }

    @Override
    public void cancelTransform() {
        liveTransform = null;
        update();
        updateIconImage();
    }

    @Override
    public void updateUI(View view) {
        view.repaint();
    }
}
