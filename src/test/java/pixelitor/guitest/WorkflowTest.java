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

package pixelitor.guitest;

import org.assertj.swing.edt.FailOnThreadViolationRepaintManager;
import org.assertj.swing.exception.WaitTimedOutError;
import org.assertj.swing.fixture.DialogFixture;
import org.assertj.swing.fixture.FrameFixture;
import pixelitor.Composition;
import pixelitor.Features;
import pixelitor.filters.Starburst;
import pixelitor.filters.lookup.ColorBalance;
import pixelitor.gui.utils.BoxAlignment;
import pixelitor.guitest.AppRunner.ExpectConfirmation;
import pixelitor.history.HistoryChecker;
import pixelitor.layers.*;
import pixelitor.tools.BrushType;
import pixelitor.tools.Tools;
import pixelitor.tools.move.MoveMode;
import pixelitor.tools.shapes.StrokeType;
import pixelitor.utils.Utils;

import java.awt.Color;
import java.awt.Dimension;
import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static java.awt.event.KeyEvent.*;
import static pixelitor.assertions.PixelitorAssertions.assertThat;
import static pixelitor.guitest.GUITestUtils.findButtonByText;
import static pixelitor.guitest.GUITestUtils.waitUntil;
import static pixelitor.layers.MaskViewMode.*;
import static pixelitor.selection.SelectionModifyType.EXPAND;
import static pixelitor.tools.DragToolState.IDLE;
import static pixelitor.tools.gradient.GradientColorType.FG_TO_BG;
import static pixelitor.tools.gradient.GradientType.*;
import static pixelitor.tools.move.MoveMode.MOVE_LAYER_ONLY;
import static pixelitor.tools.move.MoveMode.MOVE_SELECTION_ONLY;
import static pixelitor.tools.shapes.ShapeType.*;
import static pixelitor.tools.shapes.TwoPointPaintType.*;

/**
 * A workflow test is an AssertJ-Swing regression test that builds images
 * from scratch using longer workflows, checking the undo/redo of every
 * step along the way. At the end of a workflow, the matching reference
 * image (saved earlier) is opened in a new tab, so that the result can
 * be compared with it visually. It's not a unit test.
 * <p>
 * Every workflow can also be run inside nested layer groups,
 * see {@link GroupSetting}.
 * <p>
 * AssertJ-Swing requires using the following VM option:
 * --add-opens java.base/java.util=ALL-UNNAMED
 * <p>
 * Arguments: &lt;referenceImagesDir&gt; &lt;testNr|all&gt; &lt;groupSetting|all&gt;
 */
public class WorkflowTest {
    public static final String TEST_FONT = "Aharoni";
    public static final String DEFAULT_TEXT = "Pixelitor";

    private static final int INITIAL_WIDTH = 700;
    private static final int INITIAL_HEIGHT = 500;
    private static final int EXTRA_HEIGHT = 20;
    private static final int EXTRA_WIDTH = 50;

    private final AppRunner app;
    private final Mouse mouse;
    private final FrameFixture pw;
    private final Keyboard keyboard;

    private final File referenceImagesDir;

    // each reference image is opened only once, even if
    // the same test runs with several group settings
    private final Set<String> loadedRefImages = new HashSet<>();

    /**
     * Enables running all tests within one or more nested layer groups.
     * <p>
     * The name suffix has one letter per group, from the innermost to the
     * outermost one: "P" is a pass-through group (the default blending mode
     * of groups), "I" is an isolated group (blending mode set to NORMAL).
     */
    enum GroupSetting {
        NO_GROUP(""),
        PASS_THROUGH("P"),
        ISOLATED("I"),
        DOUBLE_PP("PP"),
        DOUBLE_II("II"),
        DOUBLE_PI("PI"), // inner pass-through, outer isolated
        DOUBLE_IP("IP"); // inner isolated, outer pass-through

        private final String nameSuffix;

        GroupSetting(String nameSuffix) {
            this.nameSuffix = nameSuffix;
        }

        public void configure(AppRunner app) {
            if (nameSuffix.isEmpty()) {
                return;
            }
            for (char groupKind : nameSuffix.toCharArray()) {
                // the newly created group becomes the active layer
                app.convertVisibleToGroup();
                if (groupKind == 'I') {
                    app.changeLayerBlendingMode(BlendingMode.NORMAL);
                }
            }
            // go back to the original layer, which is now inside the group(s)
            app.activateLayer("layer 1");
        }

        public String getNameSuffix() {
            return nameSuffix;
        }
    }

    private WorkflowTest(File referenceImagesDir) {
        this.referenceImagesDir = referenceImagesDir;
        app = new AppRunner(new HistoryChecker(), WorkflowTest::log);
        mouse = app.getMouse();
        pw = app.getPW();
        keyboard = app.getKeyboard();

        app.configureRobotDelay();
    }

    private void run(String testsArg, String groupSettingsArg) {
        List<GroupSetting> groupSettings = parseGroupSettings(groupSettingsArg);
        List<Consumer<GroupSetting>> tests = parseTests(testsArg);

        // run the tests in each group setting
        app.runTests(() ->
            groupSettings.forEach(groupSetting ->
                tests.forEach(test ->
                    test.accept(groupSetting))));

        // ensure that manual testing can continue without undoing/redoing
        app.removeHistoryChecker();
    }

    private List<Consumer<GroupSetting>> parseTests(String arg) {
        List<Consumer<GroupSetting>> allTests = List.of(
            this::wfTest1, this::wfTest2, this::wfTest3,
            this::wfTest4, this::wfTest5, this::wfTest6);

        if ("all".equalsIgnoreCase(arg)) {
            return allTests;
        }
        int testNr = Integer.parseInt(arg);
        if (testNr < 1 || testNr > allTests.size()) {
            throw new IllegalArgumentException("Invalid test number: " + arg);
        }
        return List.of(allTests.get(testNr - 1));
    }

    private static List<GroupSetting> parseGroupSettings(String arg) {
        if ("all".equalsIgnoreCase(arg)) {
            return Arrays.asList(GroupSetting.values());
        }
        return List.of(GroupSetting.valueOf(arg));
    }

    private void wfTest1(GroupSetting groupSetting) {
        String compName = startTest(1, groupSetting);
        app.createNewImage(INITIAL_WIDTH, INITIAL_HEIGHT, compName);

        groupSetting.configure(app);

        addHorGuide();
        runFilterWithDialog("Wood");
        duplicateLayerThenUndo(ImageLayer.class);

        app.addTextLayer("Wood", null, DEFAULT_TEXT);
        app.editTextLayer(dialog -> {
            dialog.textBox("textArea").requireText("Wood");
            dialog.slider("fontSize").slideTo(200);
            dialog.comboBox("fontFamily").selectItem(TEST_FONT);
        });
        duplicateLayerThenUndo(TextLayer.class);
        rasterizeThenUndo(TextLayer.class);
        selectionFromText();
        deleteActiveLayer(TextLayer.class);
        rotate90(true);
        invertSelection();
        deselect();
        rotate270(true);
        drawTransparentZigzagRectangle();
        enlargeCanvas();

        app.addEmptyImageLayer(true);
        renderCaustics();
        app.selectLayerAbove(); // select the wood layer
        addHeartShapedTransparency();
        runFilterWithDialog("Drop Shadow");
        app.mergeDown();
        createEllipseSelection();
        expandSelection();
        ellipseSelectionToPath();
        flipHorizontal(true);
        tracePath(BrushType.WOBBLE);
        pathToSelection();
        copySelection();
        move(MOVE_SELECTION_ONLY, 0, -100);
        pasteSelection();
        move(MOVE_SELECTION_ONLY, 0, 50);
        ellipseSelectionToPath();
        app.swapColors();
        tracePath(BrushType.SHAPE);
        flipHorizontal(true);
        clearGuides();
        // switch away from Node tool so path handles are not drawn
        app.clickTool(Tools.BRUSH);

        finishTest("wf1.png");
    }

    private void wfTest2(GroupSetting groupSetting) {
        String compName = startTest(2, groupSetting);
        app.createNewImage(INITIAL_WIDTH, INITIAL_HEIGHT, compName);

        groupSetting.configure(app);

        runFilterWithDialog("Spider Web");
        editSpiderWebImage(compName);

        app.addTextLayer("TEXT", dialog ->
                dialog.comboBox("fontFamily").selectItem(TEST_FONT),
            DEFAULT_TEXT);
        convertLayerToSmartObject();

        editSmartObjectContents(() -> {
            app.editTextLayer(dialog -> dialog.textBox("textArea")
                .requireText("TEXT")
                .deleteText()
                .enterText("WARPED TEXT"));

            app.addLayerMask();
            app.drawGradientFromCenter(RADIAL);
        });

        runFilterWithDialog("Magnify",
            dialog -> {
                dialog.slider("Magnification (%)").slideTo(250);
                dialog.slider("Horizontal").slideTo(250);
            });
        runFilterWithDialog("Frosted Glass");

        app.runMenuCommand("Lower Layer");
        keyboard.undoRedo("Move Frosted Glass Down");

        app.runMenuCommand("Raise Layer");
        keyboard.undoRedo("Move Frosted Glass Down", "Move Frosted Glass Up");

        app.activateLayer("smart TEXT");
        duplicateLayerThenUndo(SmartObject.class);
        rasterizeThenUndo(SmartObject.class);

        int catMargin = 20;
        int catSize = 100;
        CanvasDrag firstCatBounds = CanvasDrag.diagonal(
            catMargin, INITIAL_HEIGHT - catMargin - catSize, catSize);

        app.addShapesLayer(CAT, firstCatBounds);
        duplicateLayerThenUndo(ShapesLayer.class);
        rasterizeThenUndo(ShapesLayer.class);

        CanvasDrag secondCatBounds = new CanvasDrag(
            INITIAL_WIDTH - catMargin,
            INITIAL_HEIGHT - catMargin - catSize,
            INITIAL_WIDTH - catMargin - catSize,
            INITIAL_HEIGHT - catMargin);
        app.addShapesLayer(CAT, secondCatBounds);

        // ensure that the first layer is selected and the box is not shown
        app.selectLayerBelow();
        app.selectLayerBelow();

        // double the text inside the smart object
        editSmartObjectContents("smart TEXT", () -> {
            app.duplicateLayer(TextLayer.class);
            move(MOVE_LAYER_ONLY, 0, -25);
            app.selectLayerBelow();
            move(MOVE_LAYER_ONLY, 0, 50);
        });

        finishTest("wf2.png");
    }

    private void editSpiderWebImage(String compName) {
        app.runMenuCommand("Duplicate");

        addAlignedTextLayer("Spider", BoxAlignment.TOP_LEFT);
        addAlignedTextLayer("Web", BoxAlignment.TOP_RIGHT);

        // switch back to the main tab
        pw.tabbedPane().selectTab(compName);
        EDT.assertActiveCompNameIs(compName);

        runFilterWithDialog("Clouds");
        app.addEmptyImageLayer(false);
        runFilterWithDialog("Fractal Tree",
            dialog -> dialog.slider("Age (Iterations)").slideTo(14));
        app.changeLayerBlendingMode(BlendingMode.HARD_LIGHT);
        flipHorizontal(false);
        app.mergeDown();

        app.addGradientFillLayer(SPIRAL_CW);
        app.changeLayerBlendingMode(BlendingMode.MULTIPLY);
        duplicateLayerThenUndo(GradientFillLayer.class);
        rasterizeThenUndo(GradientFillLayer.class);
        app.mergeDown();

        runFilterWithDialog("Bump Map", dialog ->
            dialog.comboBox("Bump Map").selectItem(compName + " copy"));

        // close the temporary tab
        pw.tabbedPane().selectTab(compName + " copy");
        app.closeCurrentView(ExpectConfirmation.YES);

        // now the main tab should be the active one
        EDT.assertActiveCompNameIs(compName);

        app.addColorFillLayer(Color.BLUE);
        app.changeLayerBlendingMode(BlendingMode.HUE);
        app.changeLayerOpacity(0.5f);

        duplicateLayerThenUndo(ColorFillLayer.class);
        rasterizeThenUndo(ColorFillLayer.class);

        app.mergeDown();
    }

    private void wfTest3(GroupSetting groupSetting) {
        String compName = startTest(3, groupSetting);
        app.createNewImage(INITIAL_WIDTH, INITIAL_HEIGHT, compName);

        groupSetting.configure(app);

        runFilterWithDialog("Spirograph");

        app.addTextLayer("Cutout", dialog -> {
            dialog.slider("fontSize").slideTo(200);
            dialog.comboBox("fontFamily").selectItem(TEST_FONT);
        }, DEFAULT_TEXT);

        convertLayerToSmartObject();
        editSmartObjectContents(() -> {
            // in the contents add a plasma image layer below the existing text layer
            app.addEmptyImageLayer(false);
            app.runMenuCommand("Lower Layer");
            keyboard.undoRedo("Lower Layer");
            runFilterWithDialog("Plasma");

            // select the text layer and set its blending mode to erase
            app.selectLayerAbove();
            app.changeLayerBlendingMode(BlendingMode.ERASE);

            app.addAdjustmentLayer(ColorBalance.NAME, dialog ->
                dialog.slider("Cyan-Red").slideTo(50));

            app.addLayerMask();
            runFilterWithDialog(Starburst.NAME, dialog ->
                dialog.slider("Spiral").slideTo(100));
        });

        // duplicate the whole smart object
        app.duplicateLayer(SmartObject.class);

        // add a smart filter to the original smart object and copy it
        app.selectLayerBelow();
        runFilterWithDialog("Colorize");
        app.clickLayerPopup("Colorize", "Copy Colorize");

        // paste the smart filter into the copy of the smart object
        app.selectLayerAbove(); // select the whole first smart object
        app.selectLayerAbove(); // select the copy smart object
        app.clickLayerPopup("smart Cutout copy", "Paste Colorize");
        keyboard.undoRedoUndo("Add Smart Colorize copy");

        // rasterize, then delete the copy of the smart object
        rasterizeThenUndo(SmartObject.class);
        deleteActiveLayer(SmartObject.class);

        // delete the Colorize smart filter
        app.findLayerIconByLayerName("Colorize").click();
        deleteActiveLayer(SmartFilter.class);

        finishTest("wf3.png");
    }

    private void wfTest4(GroupSetting groupSetting) {
        String compName = startTest(4, groupSetting);
        app.createNewImage(INITIAL_WIDTH, INITIAL_HEIGHT, compName);

        groupSetting.configure(app);

        runFilterWithDialog("Checker Pattern", dialog -> {
            dialog.slider("Width").slideTo(25);
            dialog.slider("Amount").slideTo(17);
        });

        // add a layer mask with a kiwi shape
        app.addLayerMask();
        CanvasDrag kiwiBounds = CanvasDrag.diagonal(150, 50, 400);
        app.drawShape(KIWI, FOREGROUND, NONE, kiwiBounds, true);

        // invert the layer mask so that it's white inside the kiwi
        app.runMenuCommand("Invert");
        keyboard.undoRedo("Invert");

        // edit the checkers pattern inside a smart object's contents
        convertLayerToSmartObject();
        editSmartObjectContents(() -> {
            app.addGradientFillLayer(SPIRAL_CW);
            app.changeLayerBlendingMode(BlendingMode.MULTIPLY);
        });

        // add some smart filters to the checkers kiwi image
        keyboard.pressCtrlOne(); // go back from mask editing to layer editing mode
        runFilterWithDialog("Glass Tiles");
        runFilterWithDialog("Color Balance", dialog ->
            dialog.slider("Yellow-Blue").slideTo(-45));

        app.activateLayer("smart layer 1");

        duplicateLayerThenUndo(SmartObject.class);
        cloneSmartObjectThenUndo();

        // add a blue smart object, and move it below the checkers one
        app.addColorFillLayer(Color.BLUE);
        convertLayerToSmartObject();

        app.runMenuCommand("Lower Layer");
        keyboard.undoRedo("Lower Layer");

        // add a smart filter to the blue smart object
        String causticsFilter = "Caustics";
        runFilterWithDialog(causticsFilter, dialog -> {
            dialog.slider("Zoom (%)").slideTo(50);
            dialog.slider("Samples (Quality)").slideTo(10);
        });

        // add a layer mask with a vertical gradient to the smart filter
        app.clickLayerPopup(causticsFilter, "Add Layer Mask");
        keyboard.undoRedo("Add Layer Mask");

        app.drawGradient(LINEAR, FG_TO_BG,
            new CanvasDrag(100, 0, 100, INITIAL_HEIGHT), Color.BLACK, Color.WHITE);

        // go through all mask view modes, ending with the default one
        app.setMaskViewModeViaRightClick(causticsFilter, NORMAL);
        app.setMaskViewModeViaRightClick(causticsFilter, RUBYLITH);
        app.setMaskViewModeViaRightClick(causticsFilter, VIEW_MASK);
        app.setMaskViewModeViaRightClick(causticsFilter, EDIT_MASK);

        // delete the mask (and undo the deletion), then disable and enable it
        app.deleteMaskViaRightClick(causticsFilter, true);
        app.disableMaskViaRightClick(causticsFilter);
        app.enableMaskViaRightClick(causticsFilter);

        app.changeLayerBlendingMode(BlendingMode.DIFFERENCE);

        // each resize tests its own undo/redo; then both resizes are
        // undone to get back to the original canvas size
        app.resize(300);
        app.resize(5);
        keyboard.undo("Resize");
        keyboard.undo("Resize");

        finishTest("wf4.png");
    }

    private void wfTest5(GroupSetting groupSetting) {
        String compName = startTest(5, groupSetting);
        app.createNewImage(INITIAL_WIDTH, INITIAL_HEIGHT, compName);

        groupSetting.configure(app);

        runFilterWithDialog("Marble");

        // rotate the layer (this also tests undo/redo), then undo the
        // rotation to restore the original orientation
        rotate90(false);
        keyboard.undo("Rotate 90° CW");

        convertLayerToSmartObject();

        // first smart filter
        runFilterWithDialog("Crystallize");

        // resize (this also tests undo/redo), then undo to restore the size
        app.resize(50);
        keyboard.undo("Resize");

        // second smart filter
        runFilterWithDialog("Color Wheel", dialog -> {
            dialog.slider("Brightness (%)").slideTo(100);
            dialog.slider("Saturation (%)").slideTo(100);
        });
        // add a mask to the second smart filter and edit it
        app.addLayerMask();
        runFilterWithDialog("Rose");

        // switch back from the mask and add a third smart filter
        keyboard.pressCtrlOne();
        runFilterWithDialog("Radial Waves", dialog -> {
            dialog.slider("Radial Amplitude (Amount)").slideTo(64);
            dialog.comboBox("Edge Action").selectItem("Reflect Image");
        });

        app.addEmptyImageLayer(false);

        finishTest("wf5.png");
    }

    private void wfTest6(GroupSetting groupSetting) {
        String compName = startTest(6, groupSetting);
        app.createNewImage(INITIAL_WIDTH, INITIAL_HEIGHT, compName);

        app.addTextLayer("Test 6", dialog -> {
            // configure the color of the text layer
            dialog.panel("Color").click();
            DialogFixture colorChooser = app.findDialogByTitle("Color");
            // set the green and blue channels to 0 to get a pure red color
            colorChooser.spinner("Green:").enterTextAndCommit("0");
            colorChooser.spinner("Blue:").enterTextAndCommit("0");
            // accept the color chooser dialog
            colorChooser.button("ok").click();

            // set the font family and size
            dialog.comboBox("fontFamily").selectItem(TEST_FONT);
            dialog.slider("fontSize").slideTo(240);
            // enable the drop shadow effect
            dialog.checkBox("Drop Shadow").check();
        }, DEFAULT_TEXT);

        groupSetting.configure(app);
        finishTest("wf6.png");
    }

    private static String startTest(int testNr, GroupSetting groupSetting) {
        log(String.format("starting workflow test %d, groupSetting = %s...%n", testNr, groupSetting));
        return "wf " + testNr + groupSetting.getNameSuffix();
    }

    private void editSmartObjectContents(Runnable actions) {
        editSmartObjectContents(() -> app.runMenuCommand("Edit Contents"), actions);
    }

    private void editSmartObjectContents(String layerName, Runnable actions) {
        editSmartObjectContents(() -> app.clickLayerPopup(layerName, "Edit Contents"), actions);
    }

    private void editSmartObjectContents(Runnable openContentsAction, Runnable actions) {
        int viewsBefore = EDT.getNumViews();
        openContentsAction.run();
        EDT.assertNumViewsIs(viewsBefore + 1);

        actions.run();

        app.closeCurrentView(ExpectConfirmation.NO);
        EDT.assertNumViewsIs(viewsBefore);
    }

    private void addAlignedTextLayer(String text, BoxAlignment alignment) {
        app.addTextLayer(text, dialog -> {
            dialog.comboBox("alignmentCB").selectItem(alignment.toString());
            dialog.comboBox("fontFamily").selectItem(TEST_FONT);
        }, DEFAULT_TEXT);
    }

    private void addHorGuide() {
        app.runMenuCommand("Add Horizontal Guide...");
        var dialog = app.findDialogByTitle("Add Horizontal Guide");
        dialog.slider("Percent").slideTo(60);
        dialog.button("ok").click();
        dialog.requireNotVisible();

        assertThat(EDT.getActiveGuides())
            .hasHorizontals(0.6)
            .hasNoVerticals();

        keyboard.undoRedo("Create Guides");
    }

    private void runFilterWithDialog(String filterName) {
        runFilterWithDialog(filterName, null);
    }

    /**
     * Runs the filter through its dialog, then tests the undo/redo of the
     * resulting history edit.
     */
    private void runFilterWithDialog(String filterName, Consumer<DialogFixture> customizer) {
        app.runFilterWithDialog(filterName, customizer);

        // filters run on smart objects (or smart filters) are added as smart
        // filters, unless a layer mask is being edited
        boolean addsSmartFilter = EDT.queryActiveLayer(layer ->
            (layer instanceof SmartObject || layer instanceof SmartFilter)
                && !layer.isEditingMask());

        String expectedEditName = addsSmartFilter ? "Add Smart " + filterName : filterName;
        keyboard.undoRedo(expectedEditName);
    }

    private void duplicateLayerThenUndo(Class<? extends Layer> expectedLayerType) {
        int numLayers = EDT.getNumLayersInActiveHolder();

        // duplicates the layer, then tests the undo and redo of the duplication
        app.duplicateLayer(expectedLayerType);
        EDT.assertActiveCompInvariants();

        // leave the composition as it was before the duplication
        keyboard.undo("Duplicate Layer");

        EDT.assertNumLayersInActiveHolderIs(numLayers);
        EDT.assertActiveLayerTypeIs(expectedLayerType);
        EDT.assertActiveCompInvariants();
    }

    private void cloneSmartObjectThenUndo() {
        int numLayers = EDT.getNumLayersInActiveHolder();
        EDT.assertActiveLayerTypeIs(SmartObject.class);

        app.runMenuCommand("Clone");

        EDT.assertNumLayersInActiveHolderIs(numLayers + 1);
        EDT.assertActiveLayerTypeIs(SmartObject.class);

        keyboard.undoRedoUndo("Clone");

        EDT.assertNumLayersInActiveHolderIs(numLayers);
        EDT.assertActiveLayerTypeIs(SmartObject.class);
    }

    private void rasterizeThenUndo(Class<? extends Layer> expectedLayerType) {
        int numLayers = EDT.getNumLayersInActiveHolder();
        EDT.assertActiveLayerTypeIs(expectedLayerType);
        String layerTypeString = EDT.queryActiveLayer(Layer::getTypeString);

        // the menu command and the history edit have the same name
        String name = "Rasterize " + layerTypeString;
        app.runMenuCommand(name);
        waitUntil("layer is rasterized to ImageLayer", 5,
            () -> EDT.isActiveLayerType(ImageLayer.class));

        EDT.assertNumLayersInActiveHolderIs(numLayers);
        EDT.assertActiveLayerTypeIs(ImageLayer.class);
        EDT.assertActiveCompInvariants();

        keyboard.undoRedoUndo(name);

        EDT.assertActiveLayerTypeIs(expectedLayerType);
        EDT.assertNumLayersInActiveHolderIs(numLayers);
        EDT.assertActiveCompInvariants();
    }

    private void selectionFromText() {
        EDT.requireNoSelection();

        app.runMenuCommand("Selection from Text");
        EDT.requireSelection();

        keyboard.undoRedo("Create Selection", EDT::requireNoSelection, EDT::requireSelection);
    }

    private void deleteActiveLayer(Class<? extends Layer> expectedLayerType) {
        EDT.assertActiveLayerTypeIs(expectedLayerType);
        String expectedEditName = "Delete " + EDT.queryActiveLayer(Layer::getName);

        // save a reference, because after deleting the
        // last child, it would stop being the active holder
        LayerHolder holder = EDT.queryActiveComp(Composition::getActiveHolder);
        int numLayers = EDT.call(holder::getNumLayers);

        pw.button("deleteLayer").click();
        assertNumLayers(holder, numLayers - 1);

        keyboard.undoRedo(expectedEditName,
            () -> assertNumLayers(holder, numLayers),
            () -> assertNumLayers(holder, numLayers - 1));
    }

    private static void assertNumLayers(LayerHolder holder, int expected) {
        assertThat(EDT.call(holder::getNumLayers)).isEqualTo(expected);
    }

    private void rotate90(boolean entireComp) {
        rotate(entireComp, "rot_90", "Rotate 90° CW");
    }

    private void rotate270(boolean entireComp) {
        rotate(entireComp, "rot_270", "Rotate 90° CCW");
    }

    /**
     * Rotates the whole composition or only the active layer using the menu item
     * named comp_{commandSuffix} or layer_{commandSuffix}, and tests undo/redo.
     */
    private void rotate(boolean entireComp, String commandSuffix, String editName) {
        Dimension before = EDT.getActiveCanvasSize();
        Dimension rotated = new Dimension(before.height, before.width);

        String prefix = entireComp ? "comp" : "layer";
        app.runMenuCommandByName(prefix + "_" + commandSuffix);

        if (entireComp) {
            // a quarter turn swaps the canvas dimensions
            EDT.assertCanvasSizeIs(rotated);
            keyboard.undoRedo(editName,
                () -> EDT.assertCanvasSizeIs(before),
                () -> EDT.assertCanvasSizeIs(rotated));
        } else {
            keyboard.undoRedo(editName);
        }
    }

    private void invertSelection() {
        EDT.requireSelection();
        app.runMenuCommand("Invert");
        EDT.requireSelection();
        keyboard.undoRedo("Invert");
        EDT.requireSelection();
    }

    private void deselect() {
        EDT.requireSelection();

        app.runMenuCommand("Deselect");
        EDT.requireNoSelection();

        keyboard.undoRedo("Deselect", EDT::requireSelection, EDT::requireNoSelection);
    }

    private void drawTransparentZigzagRectangle() {
        app.clickTool(Tools.SHAPES);

        app.runMenuCommand("Actual Pixels");
        mouse.updateCanvasBounds();

        pw.comboBox("shapeTypeCB").selectItem(RECTANGLE.toString());
        pw.comboBox("fillPaintCB").selectItem(NONE.toString());
        pw.comboBox("strokePaintCB").selectItem(TRANSPARENT.toString());
        EDT.assertShapesToolStateIs(IDLE);
        pw.button("convertToSelection").requireDisabled();

        findButtonByText(pw, "Stroke Settings...")
            .requireEnabled()
            .click();
        var dialog = app.findDialogByTitle("Stroke Settings");
        dialog.slider().slideTo(10);
        dialog.comboBox("strokeType").selectItem(StrokeType.ZIGZAG.toString());
        dialog.button("ok").click();
        dialog.requireNotVisible();

        int margin = 25;
        mouse.moveToCanvas(margin, margin);
        mouse.dragToCanvas(INITIAL_WIDTH - margin, INITIAL_HEIGHT - margin);

        keyboard.undoRedo("Create Shape");

        keyboard.pressEsc();
        // pressing Esc rasterizes the shape
        keyboard.undoRedo("Rasterize Shape");
    }

    private void enlargeCanvas() {
        Dimension before = EDT.getActiveCanvasSize();
        Dimension enlarged = new Dimension(
            before.width + 2 * EXTRA_WIDTH,
            before.height + 2 * EXTRA_HEIGHT);

        app.enlargeCanvas(EXTRA_HEIGHT, EXTRA_WIDTH, EXTRA_HEIGHT, EXTRA_WIDTH);
        EDT.assertCanvasSizeIs(enlarged);

        keyboard.undoRedo("Enlarge Canvas",
            () -> EDT.assertCanvasSizeIs(before),
            () -> EDT.assertCanvasSizeIs(enlarged));
    }

    /**
     * Renders the Caustics filter by finding it with the "Find Filter"
     * dialog (opened with F3) instead of using the menu.
     */
    private void renderCaustics() {
        pw.pressKey(VK_F3);

        var searchDialog = app.findDialogByTitle("Find Filter");
        // the key must be released on the dialog that took the focus,
        // otherwise AssertJ-Swing throws an ActionFailedException
        searchDialog.releaseKey(VK_F3);

        // typing narrows the list of filters, DOWN moves the focus into the list
        searchDialog.textBox()
            .requireEmpty()
            .enterText("caus")
            .pressKey(VK_DOWN);

        searchDialog.list()
            .requireFocused()
            .releaseKey(VK_DOWN)
            .pressKey(VK_ENTER);

        try {
            waitUntil("dialog not visible", 5, () ->
                !searchDialog.target().isVisible());
        } catch (WaitTimedOutError e) {
            // it seems that on Linux the Enter press above is sometimes lost
            searchDialog.button("ok").click();
        }

        searchDialog.requireNotVisible();

        var filterDialog = app.findFilterDialog();
        waitUntil("dialog visible", 5, () ->
            filterDialog.target().isVisible());

        filterDialog.releaseKey(VK_ENTER);
        filterDialog.button("ok").click();
        filterDialog.requireNotVisible();

        keyboard.undoRedo("Caustics");
    }

    private void addHeartShapedTransparency() {
        app.setDefaultColors();
        app.addLayerMask();
        CanvasDrag heartBounds = CanvasDrag.diagonal(340, 100, 100);
        app.drawShape(HEART, FOREGROUND, NONE, heartBounds, true);

        app.runMenuCommand("Delete"); // in the Layer Mask submenu
        keyboard.undoRedoUndo("Delete Layer Mask");

        app.runMenuCommand("Apply"); // in the Layer Mask submenu
        keyboard.undoRedo("Apply Layer Mask");
    }

    private void createEllipseSelection() {
        app.clickTool(Tools.ELLIPSE_SELECTION);
        pw.button("toPathButton").requireDisabled();

        int canvasWidth = INITIAL_WIDTH + 2 * EXTRA_WIDTH;
        int canvasHeight = INITIAL_HEIGHT + 2 * EXTRA_HEIGHT;
        EDT.assertCanvasSizeIs(canvasWidth, canvasHeight);

        mouse.updateCanvasBounds();
        int margin = 100;
        mouse.moveToCanvas(margin, margin);
        mouse.dragToCanvas(canvasWidth - margin, canvasHeight - margin);

        keyboard.undoRedo("Create Selection");
    }

    private void expandSelection() {
        app.runModifySelection(EXPAND, 75);
        app.runModifySelection(EXPAND, 75);
    }

    private void ellipseSelectionToPath() {
        app.clickTool(Tools.ELLIPSE_SELECTION);
        pw.button("toPathButton")
            .requireEnabled()
            .click();

        // the conversion switches to the Node tool
        waitUntil("active tool is NODE", 2, () -> EDT.isActiveTool(Tools.NODE));

        keyboard.undoRedo("Convert Selection to Path");
    }

    private void tracePath(BrushType brushType) {
        app.clickTool(Tools.BRUSH);
        pw.comboBox("typeCB").selectItem(brushType.toString());

        app.clickTool(Tools.NODE);
        pw.button("toSelectionButton").requireEnabled();

        pw.button("traceWithBrush")
            .requireEnabled()
            .click();
        keyboard.undoRedo("Brush Tool");
    }

    private void pathToSelection() {
        pw.button("toSelectionButton")
            .requireEnabled()
            .click();
        keyboard.undoRedo("Convert Path to Selection");
    }

    private void copySelection() {
        app.runMenuCommand("Copy Selection");
    }

    private void move(MoveMode moveMode, int dx, int dy) {
        app.clickTool(Tools.MOVE);
        pw.comboBox("modeSelector").selectItem(moveMode.toString());
        int startX = INITIAL_WIDTH / 2;
        int startY = INITIAL_HEIGHT / 2;
        mouse.moveToCanvas(startX, startY);
        mouse.dragToCanvas(startX + dx, startY + dy);

        keyboard.undoRedo(moveMode.getEditName());
    }

    private void pasteSelection() {
        app.runMenuCommand("Paste Selection");
        var dialog = app.findDialogByTitle("Existing Selection");
        findButtonByText(dialog, "Intersect").click();

        keyboard.undoRedo("Intersect Selection");
    }

    private void flipHorizontal(boolean entireComp) {
        String commandName = entireComp ? "comp_flip_hor" : "layer_flip_hor";
        app.runMenuCommandByName(commandName);
        keyboard.undoRedo("Flip Horizontal");
    }

    private void clearGuides() {
        app.runMenuCommand("Clear Guides");
        keyboard.undoRedo("Clear Guides");
    }

    private void convertLayerToSmartObject() {
        app.runMenuCommand("Convert Layer to Smart Object");
        keyboard.undoRedo("Convert to Smart Object");
    }

    private void finishTest(String refImgFileName) {
        EDT.assertActiveCompInvariants();
        EDT.assertNoModalDialogs();
        keyboard.assertModifiersReleased();
        app.verifyAndClearHistory();

        loadReferenceImage(refImgFileName);
    }

    private void loadReferenceImage(String fileName) {
        if (!loadedRefImages.add(fileName)) {
            return; // already opened by an earlier group setting
        }
        app.openFileWithDialog("Open...", referenceImagesDir, fileName);
    }

    private static void log(String msg) {
        System.out.println(msg);
    }

    static void main(String[] args) {
        if (args.length != 3) {
            throw new IllegalArgumentException(
                "Usage: WorkflowTest <referenceImagesDir> <testNr|all> <groupSetting|all>");
        }
        File referenceImagesDir = new File(args[0]);
        if (!referenceImagesDir.isDirectory()) {
            throw new IllegalArgumentException("Not a directory: " + referenceImagesDir);
        }
        String testsArg = args[1];
        String groupSettingsArg = args[2];

        System.out.println("WorkflowTest: started at " + AppRunner.getCurrentTimeHM());
        Utils.ensureAssertionsEnabled();
        FailOnThreadViolationRepaintManager.install();

        boolean experimentalWasEnabled = EDT.call(() -> Features.enableExperimental);
        // enable it before building the menus so that shortcuts work
        EDT.run(() -> Features.enableExperimental = true);

        try {
            new WorkflowTest(referenceImagesDir).run(testsArg, groupSettingsArg);
        } finally {
            if (!experimentalWasEnabled) {
                EDT.run(() -> Features.enableExperimental = false);
            }
        }

        log("WorkflowTest: finished at " + AppRunner.getCurrentTimeHM());
    }
}
