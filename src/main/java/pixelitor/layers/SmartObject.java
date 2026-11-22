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

import pixelitor.AppMode;
import pixelitor.Composition;
import pixelitor.CopyOptions;
import pixelitor.Views;
import pixelitor.compactions.CropConfig;
import pixelitor.compactions.FlipDirection;
import pixelitor.compactions.Outsets;
import pixelitor.compactions.QuadrantAngle;
import pixelitor.filters.Filter;
import pixelitor.filters.gui.FilterWithGUI;
import pixelitor.gui.View;
import pixelitor.gui.utils.Dialogs;
import pixelitor.gui.utils.TaskAction;
import pixelitor.history.*;
import pixelitor.io.FileChoosers;
import pixelitor.io.FileIO;
import pixelitor.utils.Messages;
import pixelitor.utils.Threads;
import pixelitor.utils.Utils;
import pixelitor.utils.debug.Debug;
import pixelitor.utils.debug.DebugNode;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static pixelitor.layers.LayerMoveDirection.DOWN;
import static pixelitor.layers.LayerMoveDirection.UP;
import static pixelitor.utils.Threads.onEDT;
import static pixelitor.utils.Thumbnails.createThumbnail;

/**
 * A layer that embeds a {@link Composition}
 * and supports non-destructive editing via smart filters.
 */
public class SmartObject extends CompositeLayer {
    @Serial
    private static final long serialVersionUID = 8594248957749192719L;

    private static final String NAME_PREFIX = "smart ";
    private Composition content;

    // only used for migrating from very old pxc versions where the field is not present
    @SuppressWarnings({"FieldCanBeLocal", "FieldMayBeFinal"})
    private boolean newVersion = true;

    // The file containing the linked content, if this smart object's content is linked.
    // This is the same object as the content's file field, but it's not transient.
    private File linkedContentFile;

    // timestamp of the last known modification to the linked content file
    private transient long linkedContentTimestamp;

    // "legacy" fields from Pixelitor 4.3.0, which are only
    // used for automatic migration of old pxc files
    private boolean smartFilterIsVisible = true;
    private List<Filter> smartFilters = new ArrayList<>();

    // the list of smart filters applied to this smart object
    private List<SmartFilter> filters = new ArrayList<>();

    // transformer from old pxc files, used for migration
    private AffineTransform contentTransform;

    // the transformer for non-destructive transforms:
    // it is null until the first transform (resize, flip, etc.),
    // and it then replaces the content as the chain's input
    private ImageTransformer imageTransformer;

    // the cached final image of this smart object
    private transient BufferedImage image = null;

    private transient boolean imageCacheStale = false;

    // it's important to call updateIconImage() only when we are
    // sure that the smart object's image is up-to-date, because otherwise
    // the filters could be started concurrently on different threads
    private transient boolean iconCacheStale = false;

    // constructor for converting a layer into a smart object
    public SmartObject(Layer layer) {
        super(layer.getComp(), NAME_PREFIX + layer.getName());

        createContentFrom(layer);

        layer.copyCommonPropertiesTo(this);

        assert checkInvariants();
    }

    // constructor for creating a smart object with a given content
    public SmartObject(Composition parent, Composition content) {
        super(parent, NAME_PREFIX + content.getName());
        setContent(content);

        assert checkInvariants();
    }

    // constructor called for "Add Linked"
    public SmartObject(File file, Composition parent, Composition content) {
        super(parent, file.getName());
        linkedContentFile = file;
        updateLinkedContentTimestamp();
        setContent(content);

        assert checkInvariants();
    }

    // constructor for duplication
    private SmartObject(SmartObject orig, CopyOptions copyOptions, Composition newComp) {
        super(newComp, copyOptions.createLayerCopyName(orig.getName()));
        assert orig.content.checkInvariants();
        if (copyOptions.deepContentCopy()) {
            Composition origContent = orig.content;
            Composition newContent = origContent.copy(copyOptions);
            setContent(newContent);
            assert origContent.checkInvariants();
        } else {
            setContent(orig.getContent());
        }
        image = orig.image;

        linkedContentFile = orig.linkedContentFile;
        linkedContentTimestamp = orig.linkedContentTimestamp;

        // must be set before adding the filters, so that the
        // first filter is wired to the transformer right away
        if (orig.imageTransformer != null) {
            imageTransformer = orig.imageTransformer.copy(content);
        }

        for (SmartFilter origFilter : orig.filters) {
            SmartFilter copy = (SmartFilter) origFilter.copy(copyOptions, newComp);
            copy.setSmartObject(this);
            addSmartFilter(copy, false, false);
        }

        setTranslation(orig.getTx(), orig.getTy());

        assert checkInvariants();
    }

    @Serial
    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        in.defaultReadObject();

        if (!newVersion) {
            // if the pxc was saved with an old version, assume smart filters are visible
            smartFilterIsVisible = true;
        }

        this.imageCacheStale = false;
        // further initialization happens in afterDeserialization()
    }

    @Serial
    private void writeObject(ObjectOutputStream out) throws IOException {
        Composition backup = content;
        try {
            if (isContentLinked()) {
                // if the content is linked, then it should not
                // be serialized with the main composition
                // because it lives in its own file
                content = null;
            }
            out.defaultWriteObject();
        } finally {
            content = backup;
        }
    }

    @Override
    public void afterDeserialization() {
        if (isContentLinked()) {
            if (linkedContentFile.exists()) {
                updateLinkedContentTimestamp();
                // load the content from the file
                assert content == null;
                setContent(FileIO.loadCompSync(linkedContentFile));
            } else { // linked file not found
                // Set a transparent image as content to avoid all sorts of errors.
                // It will be replaced if the content is found later.
                setContent(Composition.createTransparent(comp.getCanvas()));

                EventQueue.invokeLater(this::handleMissingContent);
            }
        } else {
            assert content != null;
            content.addOwner(this);
        }

        // Migrate from the Pixelitor 4.3.0 serialization format.
        // This is done here to ensure that even linked content is not null.
        migratePXCFormat();

        // must be done after migration
        for (SmartFilter filter : filters) {
            filter.adaptToContext();
        }

        recalcImage();

        assert checkInvariants();
    }

    private void migratePXCFormat() {
        if (filters == null) { // new field, will be null in old pxc files
            filters = new ArrayList<>();
            if (smartFilters.size() > 1) {
                // the old pxc format supported only one smart filter
                throw new IllegalStateException("# filters = " + smartFilters.size());
            }
            for (Filter filter : smartFilters) {
                SmartFilter newFilter = new SmartFilter(filter, baseSource(), this);
                newFilter.setVisible(smartFilterIsVisible);
                filters.add(newFilter);
            }
            smartFilters = null; // clear legacy field
        }
        if (contentTransform != null) {
            imageTransformer = new ImageTransformer(content, contentTransform,
                comp.getCanvasWidth(), comp.getCanvasHeight());
            contentTransform = null; // clear legacy field
            rewireFilterChain(); // the filters must now read from the transformer
        }
    }

    private void handleMissingContent() {
        assert Threads.calledOnEDT();

        String title = linkedContentFile.getName() + " Not Found";
        String msg = "<html>The linked file <b>" + linkedContentFile.getAbsolutePath() +
            "</b> was not found.<br>You can search for it or use a transparent image.";
        boolean shouldSearch = Dialogs.showOKCancelQuestion(msg, title,
            new String[]{"Search...", "Use Transparent Image"}, 0, JOptionPane.ERROR_MESSAGE);

        File newFile = null;
        if (shouldSearch) {
            newFile = FileChoosers.selectSupportedOpenFile();
        }
        if (newFile != null) { // user selected a new file
            linkedContentFile = newFile;
            updateLinkedContentTimestamp();

            FileIO.loadCompAsync(linkedContentFile)
                .thenAcceptAsync(loadedComp -> {
                    setContent(loadedComp);
                    invalidateIconImageCache();
                    holder.update();
                }, onEDT)
                .exceptionally(Messages::showExceptionOnEDT);
        } else {
            // if the user gives up, use the previously created transparent image
            linkedContentFile = null;
        }
    }

    private void createContentFrom(Layer srcLayer) {
        Composition newContent = Composition.createEmpty(comp.getCanvasWidth(), comp.getCanvasHeight(), comp.getMode());
        // the layer's mask stays outside the content and becomes the smart object's mask
        if (srcLayer instanceof LayerGroup group) {
            // copy the group's children into the new content
            int numLayers = group.getNumLayers();
            assert numLayers > 0;
            for (int i = 0; i < numLayers; i++) {
                Layer layerCopy = group.getLayer(i).copy(CopyOptions.duplicateLayer(true), newContent);
                newContent.addLayerWithoutUI(layerCopy);
            }
        } else {
            CopyOptions options = CopyOptions.duplicateLayer(true).withoutMask();
            Layer contentLayer = srcLayer.copy(options, newContent);
            contentLayer.setName("original content", false);
            contentLayer.setHolder(newContent);
            newContent.addLayerWithoutUI(contentLayer);
        }
        newContent.setName(getName());
        newContent.initDebugName();
        setContent(newContent);
    }

    private void recalcImage() {
        ImageSource finalSource = filters.isEmpty() ? baseSource() : filters.getLast();
        image = finalSource.getImage();
        imageCacheStale = false;

        if (iconCacheStale) {
            updateIconImage();
            iconCacheStale = false;
        }
    }

    @Override
    public void update() {
        if (imageCacheStale) {
            recalcImage();
        }
        super.update();
    }

    @Override
    public void invalidateImageCache() {
        imageCacheStale = true;
    }

    public void invalidateIconImageCache() {
        iconCacheStale = true;
    }

    /**
     * Ensures that all parent compositions will reflect the changes in this
     * smart object when they are repainted.
     */
    public void propagateContentChanges(Composition content, boolean force) {
        // the content reference might have been changed during editing
        // (e.g., by undo) or by reloading it from its file
        setContent(content);

        if (!content.isDirty() && !force) {
            return;
        }

        // invalidate everything because if the content reference
        // didn't change, then setContent didn't do it
        invalidateAllCaches(true);

        holder.smartObjectChanged(isContentLinked());
    }

    private void invalidateAllCaches(boolean invalidateTransformer) {
        invalidateIconImageCache();
        invalidateImageCache();
        invalidateFilterCaches();

        if (invalidateTransformer && imageTransformer != null) {
            imageTransformer.invalidateCache();
        }
    }

    private void invalidateFilterCaches() {
        if (!filters.isEmpty()) {
            filters.getFirst().invalidateChain();
        }
    }

    public BufferedImage getVisibleImage() {
        if (imageCacheStale) {
            recalcImage();
        }
        return image;
    }

    @Override
    protected String getRasterizedName() {
        return Utils.removePrefix(name, NAME_PREFIX);
    }

    @Override
    protected SmartObject createTypeSpecificCopy(CopyOptions options, Composition newComp) {
        return new SmartObject(this, options, newComp);
    }

    @Override
    public void replaceWithSmartObject() {
        throw new IllegalStateException(); // it's already a smart object
    }

    @Override
    public boolean isConvertibleToSmartObject() {
        return false;
    }

    @Override
    protected void addSmartObjectMenus(JPopupMenu popup) {
        popup.add(new TaskAction("Edit Contents", this::showEditUI));
        popup.add(new TaskAction("Clone", () ->
            comp.shallowDuplicate(this)));
        if (isContentLinked()) {
            popup.add(new TaskAction("Embed Contents", this::embedLinkedContent));
            popup.add(new TaskAction("Reload Contents", this::reloadLinkedContentAsync));
        }
        if (SmartFilter.copiedSmartFilter != null) {
            popup.add(new TaskAction("Paste " + SmartFilter.copiedSmartFilter.getName(), () -> {
                // copy again, so it can be pasted multiple times
                SmartFilter newSF = (SmartFilter) SmartFilter.copiedSmartFilter.copy(CopyOptions.duplicateLayer(), comp);
                newSF.setSmartObject(this);
                addSmartFilter(newSF, true, true);
            }));
        }
        if (AppMode.isDevelopment()) {
            popup.add(new TaskAction("Debug Images", this::debugImages));
        }
    }

    @Override
    public boolean showEditUI() {
        View contentView = content.getView();
        if (contentView == null) {
            Views.addNew(content);
        } else { // if the view is already open, just activate it
            Views.activate(contentView);
        }
        return true;
    }

    public void forEachNestedSmartObject(Consumer<SmartObject> action) {
        assert checkInvariants();

        action.accept(this);
        content.forEachNestedSmartObject(action);
    }

    public int getNumSmartFilters() {
        return filters.size();
    }

    public SmartFilter getSmartFilter(int index) {
        return filters.get(index);
    }

    // adds a smart filter, and shows its configuration dialog,
    // but if the user cancels the dialog, the filter is removed
    public void addSmartFilterWithDialog(Filter filter) {
        SmartFilter smartFilter = new SmartFilter(filter, baseSource(), this);

        // if the filter has a dialog, then adding to history
        // is deferred until the dialog is accepted
        boolean hasDialog = filter instanceof FilterWithGUI;
        addSmartFilter(smartFilter, !hasDialog, true);

        if (hasDialog) {
            smartFilter.setTentative(true);
            if (smartFilter.showEditUI()) { // dialog was accepted
                smartFilter.setTentative(false);
                History.add(new NewSmartFilterEdit(this, smartFilter));
            } else {
                deleteSmartFilter(smartFilter, false, true);
            }
        }
    }

    public void addSmartFilter(SmartFilter newFilter, boolean addToHistory, boolean update) {
        insertSmartFilter(newFilter, filters.size(), update, update);

        if (addToHistory) {
            History.add(new NewSmartFilterEdit(this, newFilter));
        }
    }

    @Override
    public void insertLayer(Layer newLayer, int index) {
        insertSmartFilter((SmartFilter) newLayer, index, true, true);
    }

    private void rewireFilterChain() {
        ImageSource currentSource = baseSource();
        for (int i = 0; i < filters.size(); i++) {
            SmartFilter currentFilter = filters.get(i);
            SmartFilter nextFilter = (i < filters.size() - 1) ? filters.get(i + 1) : null;

            currentFilter.setImageSource(currentSource);
            currentFilter.setNext(nextFilter);

            currentSource = currentFilter;
        }
    }

    private void insertSmartFilter(SmartFilter newFilter, int index, boolean update, boolean activate) {
        assert newFilter.isDirectChildOf(this);

        filters.add(index, newFilter);
        rewireFilterChain();

        if (update) {
            updateChildrenUI();
            if (activate) {
                comp.setActiveLayer(newFilter); // activate after its UI has been created
            }

            // the new filter itself keeps its cache, which is important for undo
            newFilter.invalidateDownstream();

            invalidateImageCache();
            invalidateIconImageCache();
            holder.update();
            fireSmartFilterCountChanged();
        } else if (activate) {
            comp.setActiveLayer(newFilter);
        }

        assert checkInvariants();
    }

    public void deleteSmartFilter(SmartFilter filter, boolean addToHistory, boolean update) {
        int index = filters.indexOf(filter);
        if (index == -1) {
            throw new IllegalStateException(filter.getName() + " not found in " + getName());
        }

        // must be created before the removal, because it captures
        // the active layer and its mask view mode, and
        // deleteSmartFilterAtIndex always activates a neighbor
        DeleteLayerEdit deleteEdit = addToHistory
            ? new DeleteLayerEdit(this, filter, index)
            : null;

        deleteSmartFilterAtIndex(index);

        filter.setNext(null);

        fireSmartFilterCountChanged();
        if (deleteEdit != null) {
            History.add(deleteEdit);
        }

        invalidateImageCache();
        invalidateIconImageCache();
        if (update) {
            holder.update();
            updateChildrenUI();
        }
        assert checkInvariants();
    }

    private void deleteSmartFilterAtIndex(int index) {
        SmartFilter previous = (index > 0) ? filters.get(index - 1) : null;
        SmartFilter next = (index < filters.size() - 1) ? filters.get(index + 1) : null;

        if (next != null) {
            comp.setActiveLayer(next);
        } else if (previous != null) {
            comp.setActiveLayer(previous);
        } else {
            comp.setActiveLayer(this);
        }

        filters.remove(index);
        rewireFilterChain();

        // invalidate from the point of deletion onwards.
        if (next != null) {
            next.invalidateChain();
        }
    }

    private void fireSmartFilterCountChanged() {
        if (!isActive() && hasUI()) {
            LayerEvents.fireLayerCountChanged(this, filters.size());
        }
    }

    public View findNearestOpenView() {
        if (isContentOpen()) {
            return content.getView();
        }
        return comp.findNearestOpenView();
    }

    public CompletableFuture<Composition> checkAutoReload() {
        assert !isContentOpen();
        assert checkInvariants();

        if (isContentLinked()) {
            long currentTimestamp = linkedContentFile.lastModified();
            if (currentTimestamp > linkedContentTimestamp) {
                linkedContentTimestamp = currentTimestamp;

                Views.activate(findNearestOpenView());
                boolean shouldReload = Messages.showReloadFileQuestion(linkedContentFile);
                if (shouldReload) {
                    // if this content is reloaded, then return because
                    // the nested smart objects don't have to be checked
                    return reloadLinkedContentAsync();
                }
            }
        }

        // recursively check nested smart objects within the content
        return content.checkAutoReload();
    }

    private CompletableFuture<Composition> reloadLinkedContentAsync() {
        // the timestamp is read before the loading starts, so that
        // if the file is modified while it is being loaded,
        // the next auto-check will still notice the newer version
        updateLinkedContentTimestamp();

        return FileIO.loadCompAsync(linkedContentFile)
            .thenApplyAsync(loadedContent -> {
                // this also replaces the content reference
                propagateContentChanges(loadedContent, true);
                findNearestOpenView().repaint();
                return loadedContent;
            }, onEDT)
            .exceptionally(Messages::showExceptionOnEDT);
    }

    public Composition getContent() {
        return content;
    }

    public void setContent(Composition content) {
        if (this.content == content) {
            return;
        }
        this.content = content;
        content.addOwner(this);

        if (imageTransformer != null) {
            imageTransformer.setContent(content);
        }

        if (filters != null) { // null only while migrating old pxc files
            rewireFilterChain();
            invalidateFilterCaches();
        }
        invalidateImageCache();

        assert checkInvariants();
    }

    public boolean isContentOpen() {
        return content.isOpen();
    }

    public boolean isContentLinked() {
        return linkedContentFile != null;
    }

    public boolean isContentEmbedded() {
        return !isContentLinked();
    }

    public void setLinkedContentFile(File file) {
        this.linkedContentFile = file;
        updateLinkedContentTimestamp();
    }

    private void updateLinkedContentTimestamp() {
        linkedContentTimestamp = linkedContentFile.lastModified();
    }

    private void embedLinkedContent() {
        String path = linkedContentFile.getAbsolutePath();
        linkedContentFile = null;
        Messages.showInfo("Embedded Content",
            "<html>The file <b>" + path + "</b> is no longer used.");
    }

    // the source of the starting image for the smart filters:
    // the transformer if there is one, otherwise the content
    private ImageSource baseSource() {
        return imageTransformer != null ? imageTransformer : content;
    }

    /**
     * Returns the composition responsible for saving the contents of this smart object to its file.
     */
    public Composition findSavingComp() {
        SmartObject currentSO = this;

        // traverse up through potentially multiple levels of nesting
        // until it finds either linked content or a top-level composition
        while (true) {
            // if the content is linked (saved as a separate file),
            // then the content is responsible for saving itself
            if (currentSO.isContentLinked()) {
                return currentSO.getContent();
            }

            Composition parent = currentSO.getComp();
            if (parent.isSmartObjectContent()) {
                // we assume all smart objects having this content are
                // in the same composition, so we can take any one of
                // them to continue traversing up the hierarchy
                currentSO = parent.getOwners().getFirst();
            } else {
                // we've reached a top-level composition (not smart
                // object content), which saves all its embedded content
                return parent;
            }
        }
    }

    @Override
    public CompletableFuture<Void> resize(Dimension newSize) {
        double sx = newSize.getWidth() / comp.getCanvasWidth();
        double sy = newSize.getHeight() / comp.getCanvasHeight();

        setTranslation((int) (getTx() * sx), (int) (getTy() * sy));
        applyImageTransform(AffineTransform.getScaleInstance(sx, sy),
            newSize.width, newSize.height);

        List<CompletableFuture<Void>> futures = new ArrayList<>();
        forEachFilterMask(mask -> futures.add(mask.resize(newSize)));
        if (futures.isEmpty()) { // no smart filter has a mask
            return CompletableFuture.completedFuture(null);
        }

        return Utils.allOf(futures);
    }

    @Override
    public void flip(FlipDirection direction, boolean layerTransform) {
        // A layer-only flip would need its own history edit. The only callers
        // passing true (FlipDirection.createActiveLayerAction) accept only
        // image layers, so this is never expected to happen for smart objects.
        assert !layerTransform : "layer-only flip is not supported for smart objects";

        BufferedImage img = getVisibleImage();
        int imgWidth = img.getWidth();
        int imgHeight = img.getHeight();

        // the same translation formulas as in ImageLayer.flip
        int newTx;
        int newTy;
        if (direction == FlipDirection.HORIZONTAL) {
            newTx = comp.getCanvasWidth() - imgWidth - getTx();
            newTy = getTy();
        } else {
            newTx = getTx();
            newTy = comp.getCanvasHeight() - imgHeight - getTy();
        }

        // a flip doesn't change the image size
        applyImageTransform(direction.createImTransform(img), imgWidth, imgHeight);
        setTranslation(newTx, newTy);

        forEachFilterMask(mask -> mask.flip(direction, false));
    }

    @Override
    public void rotate(QuadrantAngle angle, boolean layerTransform) {
        // see the comment in flip()
        assert !layerTransform : "layer-only rotation is not supported for smart objects";

        BufferedImage img = getVisibleImage();
        int imgWidth = img.getWidth();
        int imgHeight = img.getHeight();

        // These are still the old canvas dimensions, because the layers
        // are transformed before the canvas is resized. The translation
        // formulas of ImageLayer.rotateFullComp rely on the same thing.
        int canvasWidth = comp.getCanvasWidth();
        int canvasHeight = comp.getCanvasHeight();

        // the same translation formulas as in ImageLayer.rotateFullComp
        int newTx;
        int newTy;
        switch (angle.getAngleDegrees()) {
            case 90 -> {
                newTx = canvasHeight - imgHeight - getTy();
                newTy = getTx();
            }
            case 270 -> {
                newTx = getTy();
                newTy = canvasWidth - imgWidth - getTx();
            }
            case 180 -> {
                newTx = canvasWidth - imgWidth - getTx();
                newTy = canvasHeight - imgHeight - getTy();
            }
            default -> throw new IllegalStateException("angle = " + angle.getAngleDegrees());
        }

        // 90 and 270 degrees swap the image dimensions
        boolean swapDimensions = angle != QuadrantAngle.ANGLE_180;
        int newImgWidth = swapDimensions ? imgHeight : imgWidth;
        int newImgHeight = swapDimensions ? imgWidth : imgHeight;

        applyImageTransform(angle.createImTransform(img), newImgWidth, newImgHeight);
        setTranslation(newTx, newTy);

        forEachFilterMask(mask -> mask.rotate(angle, false));
    }

    @Override
    public void rotate(double angleRadians, boolean layerTransform) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    // applies a new transform to the output of the content, creating
    // the transformer on the first transform and chaining it afterwards
    private void applyImageTransform(AffineTransform at, int targetWidth, int targetHeight) {
        if (imageTransformer == null) {
            imageTransformer = new ImageTransformer(content, at, targetWidth, targetHeight);
            rewireFilterChain(); // the filters must now read from the transformer
        } else {
            imageTransformer.chainTransform(at, targetWidth, targetHeight);
        }
        invalidateAllCaches(false);
    }

    private void forEachFilterMask(Consumer<LayerMask> action) {
        for (SmartFilter filter : filters) {
            if (filter.hasMask()) {
                action.accept(filter.getMask());
            }
        }
    }

    @Override
    ContentLayerMoveEdit createMovementEdit(int prevTx, int prevTy) {
        // a smart object never enlarges the image
        return new ContentLayerMoveEdit(this, null, prevTx, prevTy);
    }

    public SmartObject createShallowCopy() {
        CopyOptions options = CopyOptions.smartObjectShallowCopy();
        SmartObject copy = new SmartObject(this, options, comp);
        copyMaskTo(copy, options, comp);
        return copy;
    }

    @Override
    public void reorderActiveLayer(LayerMoveDirection direction) {
        SmartFilter smartFilter = getActiveSmartFilter();
        if (smartFilter != null) {
            move(smartFilter, direction);
        }
    }

    public void moveUp(SmartFilter smartFilter) {
        move(smartFilter, UP);
    }

    public void moveDown(SmartFilter smartFilter) {
        move(smartFilter, DOWN);
    }

    public void move(SmartFilter smartFilter, LayerMoveDirection direction) {
        int index = filters.indexOf(smartFilter);
        if (direction.isAtEdge(index, filters.size())) {
            return; // already at the top or bottom of the filter stack
        }
        String editName = "Move " + smartFilter.getName() + (direction == UP ? " Up" : " Down");
        int indexA = direction == UP ? index : index - 1;
        int indexB = indexA + 1;
        swapSmartFilters(indexA, indexB, editName);
        comp.setActiveLayer(smartFilter);
    }

    public void swapSmartFilters(int indexA, int indexB, String editName) {
        assert Math.abs(indexA - indexB) == 1;

        Collections.swap(filters, indexA, indexB);
        rewireFilterChain();

        assert checkInvariants();

        if (editName != null) {
            History.add(new SwapSmartFiltersEdit(editName, this, indexA, indexB));
        }

        updateChildrenUI();

        // invalidate from the first of the swapped filters' new position
        filters.get(Math.min(indexA, indexB)).invalidateChain();
        invalidateImageCache();
        invalidateIconImageCache();
        holder.update();
    }

    public boolean containsSmartFilter(SmartFilter filter) {
        return filters.contains(filter);
    }

    public void editActiveSmartFilter() {
        if (filters.isEmpty()) {
            Messages.showInfo("No Smart Filters",
                "<html>There are no smart filters in the smart object <b>" + getName() + "</b>.");
            return;
        }

        SmartFilter active = getActiveSmartFilter();
        if (active != null) {
            active.showEditUI();
        } else {
            // edit the last smart filter if none is activated
            filters.getLast().showEditUI();
        }
    }

    private SmartFilter getActiveSmartFilter() {
        for (SmartFilter filter : filters) {
            if (filter.isActive()) {
                return filter;
            }
        }
        return null; // the smart object as a whole is selected
    }

    @Override
    public boolean checkInvariants() {
        if (!super.checkInvariants()) {
            return false;
        }

        if (!content.isSmartObjectContent()) {
            throw new AssertionError("content of %s (%s) is not marked as smart object content"
                .formatted(getName(), content.getDebugName()));
        }
        if (!content.getOwners().contains(this)) {
            throw new AssertionError(getName() + " not owner of its content");
        }
        if (filters != null) { // pxc might not be migrated yet
            ImageSource base = baseSource();
            for (int i = 0; i < filters.size(); i++) {
                SmartFilter filter = filters.get(i);
                if (!filter.checkInvariants()) {
                    return false;
                }
                if (i == 0) {
                    if (filter.getImageSource() != base) {
                        throw new AssertionError("first filter (%s) doesn't use the base source".formatted(filter.getName()));
                    }
                } else {
                    if (filter.getImageSource() != filters.get(i - 1)) {
                        throw new AssertionError("bad source in " + filter.getName());
                    }
                }
                if (i == filters.size() - 1) {
                    if (filter.getNext() != null) {
                        throw new AssertionError("last filter has next");
                    }
                } else {
                    if (filter.getNext() != filters.get(i + 1)) {
                        throw new AssertionError("bad next in " + filter.getName());
                    }
                }
            }
        }
        if (contentTransform != null) {
            // legacy field, should be null after migration
            throw new AssertionError();
        }
        return content.checkInvariants();
    }

    @Override
    public String getTypeString() {
        return "Smart Object";
    }

    private void debugImages() {
        BufferedImage soImage = image;
        BufferedImage contentImage = content.getCompositeImage();

        Debug.debugImage(soImage, "image");
        Debug.debugImage(contentImage, "contentImage");
        if (imageTransformer != null) {
            BufferedImage transformerCache = imageTransformer.getCachedImage();
            if (transformerCache != null) {
                Debug.debugImage(transformerCache, "transformerCache");
            }
        }
        for (SmartFilter filter : filters) {
            BufferedImage filterCache = filter.getCachedImage();
            if (filterCache != null) {
                Debug.debugImage(filterCache, "filterCache for " + filter.getName());
            }
        }
    }

    public int indexOf(SmartFilter sf) {
        return filters.indexOf(sf);
    }

    @Override
    public int indexOf(Layer layer) {
        // All LayerHolder methods deliberately cast Layer arguments to
        // SmartFilter, throwing a ClassCastException if used with any
        // other child type. A smart object should only hold smart filters,
        // so any other child type indicates a programming error.
        return filters.indexOf((SmartFilter) layer);
    }

    @Override
    public int getNumLayers() {
        return filters.size();
    }

    @Override
    public SmartFilter getLayer(int index) {
        return filters.get(index);
    }

    @Override
    public boolean hasDirectChild(Layer layer) {
        return filters.contains((SmartFilter) layer);
    }

    @Override
    public Iterable<SmartFilter> directChildren() {
        return filters;
    }

    @Override
    public void insertDirectChild(Layer newLayer, int index) {
        SmartFilter newSmartFilter = (SmartFilter) newLayer;

        // this is called when duplicating a smart filter.
        newSmartFilter.invalidateCache();

        insertSmartFilter(newSmartFilter, index, false, false);

        // the caller updates and activates later, but the caches must be invalidated now
        invalidateImageCache();
        invalidateIconImageCache();
    }

    @Override
    public void deleteLayer(Layer layer, boolean addToHistory) {
        deleteSmartFilter((SmartFilter) layer, addToHistory, true);
    }

    @Override
    public boolean canBeEmpty() {
        return true;
    }

    @Override
    protected BufferedImage transformImage(BufferedImage src) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void paint(Graphics2D g, boolean firstVisibleLayer) {
        g.drawImage(getVisibleImage(), getTx(), getTy(), null);
    }

    /**
     * Returns the image bounds relative to the canvas.
     */
    @Override
    public Rectangle getContentBounds(boolean includeTransparent) {
        return new Rectangle(getTx(), getTy(), image.getWidth(), image.getHeight());
    }

    @Override
    public int getPixelAtPoint(Point p) {
        if (image != null) {
            // this could be stale data, however this method is
            // called by the Move Tool, which doesn't modify the pixels
            return HitTesting.getPixelAt(this, image, p);
        }
        return 0;
    }

    @Override
    public void crop(Rectangle cropRect, CropConfig config) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void enlargeCanvas(Outsets out) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void replaceLayer(Layer before, Layer after) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void removeDirectChild(Layer layer, boolean removeUI) {
        // it's not enough to just remove it from the list; invariants must be preserved.
        // (the removeUI argument is ignored for the same reason as in LayerGroup)
        deleteSmartFilter((SmartFilter) layer, false, false);
    }

    @Override
    public BufferedImage createIconThumbnail() {
        // TODO: The thumbnail isn't created from the canvas-visible region of the image.
        return createThumbnail(getVisibleImage(), thumbCheckerboardPainter);
    }

    @Override
    public void smartObjectChanged(boolean linked) {
        throw new IllegalStateException();
    }

    @Override
    public DebugNode createDebugNode(String key) {
        DebugNode node = super.createDebugNode(key);

        boolean linked = isContentLinked();
        node.addBoolean("linked", linked);
        if (linked) {
            node.addString("linked content file", linkedContentFile.getAbsolutePath());
        }
        node.add(content.createDebugNode("content"));

        for (SmartFilter filter : filters) {
            node.add(filter.createDebugNode("smart filter"));
        }
        if (imageTransformer != null) {
            node.add(imageTransformer.createDebugNode("image transformer"));
        }

        return node;
    }
}
