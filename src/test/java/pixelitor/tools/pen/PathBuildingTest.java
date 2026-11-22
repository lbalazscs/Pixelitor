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

package pixelitor.tools.pen;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import pixelitor.Composition;
import pixelitor.TestComps;
import pixelitor.UnitTestEnv;
import pixelitor.gui.View;
import pixelitor.history.History;
import pixelitor.layers.ColorFillLayer;
import pixelitor.tools.Tools;
import pixelitor.utils.input.Modifiers;

import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.util.Arrays;
import java.util.stream.Stream;

import static org.mockito.Mockito.mock;
import static pixelitor.HistoryHelper.assertHistoryEditsAre;
import static pixelitor.assertions.PixelitorAssertions.assertThat;
import static pixelitor.tools.pen.AnchorPointType.CUSP;
import static pixelitor.tools.pen.AnchorPointType.SYMMETRIC;
import static pixelitor.tools.pen.BuildState.*;

@DisplayName("Pen Tool: path building tests")
@TestMethodOrder(MethodOrderer.Random.class)
class PathBuildingTest {
    private View view;
    private Composition comp;

    private Graphics2D g;
    private PenTool penTool;

    // the "expected build state" when there is no path at all
    private static final BuildState NO_PATH = null;

    // Used to move the mouse to a new location after each undo/redo,
    // to check that the undo/redo left a good state.
    private int mouseMoveCounter;

    private record UndoRedoStep(String editName,
                                BuildState stateAfterUndo,
                                BuildState stateAfterRedo) {
    }

    enum CtrlOrAlt {
        CTRL(Modifiers.CTRL),
        ALT(Modifiers.ALT);

        final Modifiers modifiers;

        CtrlOrAlt(Modifiers modifiers) {
            this.modifiers = modifiers;
        }
    }

    /**
     * How the 3-point subpath is ended: by Ctrl-clicking
     * somewhere (OPEN) or by clicking on the first anchor (CLOSED).
     */
    enum Ending {
        OPEN("Finish Subpath"),
        CLOSED("Close Subpath");

        // the name of the history edit created by ending the subpath
        final String lastEditName;

        Ending(String lastEditName) {
            this.lastEditName = lastEditName;
        }
    }

    /**
     * Whether the anchors have dragged-out handles or not.
     */
    enum Curvature {STRAIGHT, CURVED}

    @BeforeAll
    static void beforeAllTests() {
        UnitTestEnv.init();
        Tools.setActiveTool(Tools.PEN);
    }

    @BeforeEach
    void beforeEachTest() {
        // the layer type doesn't matter
        comp = TestComps.createComp("PathBuildingTest", ColorFillLayer.class);

        view = comp.getView(); // a mock view
        g = mock(Graphics2D.class);

        penTool = Tools.PEN;

        // reset the state between the tests
        Tools.PEN.removePath(true);
        History.clear();

        assertThat(Tools.PEN).isActive();
        assertThat(comp).hasNoPath();
    }

    static Stream<Arguments> threePointSubPathVariants() {
        return Stream.of(Ending.values()).flatMap(ending ->
            Stream.of(Curvature.values())
                .map(curvature -> Arguments.of(ending, curvature)));
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("threePointSubPathVariants")
    @DisplayName("building, undoing and redoing a 3-point subpath")
    void threePointSubPath(Ending ending, Curvature curvature) {
        SubPath subPath = build3PointSubPath(ending, curvature, 100, 100);
        undoRedo3PointSubpath(subPath, ending);
    }

    @Test
    @DisplayName("multiple subpaths")
    void multipleSubPaths() {
        build3PointSubPath(Ending.OPEN, Curvature.STRAIGHT, 100, 100);
        build3PointSubPath(Ending.CLOSED, Curvature.CURVED, 300, 100);
        undoRedoMultipleSubpaths();
    }

    @Test
    @DisplayName("undo after mouse press")
    void undoAfterMousePressed() {
        press(100, 100, DRAGGING_OUT_CONTROL);
        Path path = comp.getActivePath();
        assertThat(path.getActiveSubpath()).numAnchorsIs(1);

        undo("Subpath Start", null);
        assertThat(comp).hasNoPath();

        drag(110, 100, null);

        // dragging state because the mouse is down
        redo("Subpath Start", DRAGGING_OUT_CONTROL);
        assertThat(comp).activePathIs(path);

        undo("Subpath Start", null);
        assertThat(comp).hasNoPath();

        // the difference is that this time the mouse is released after the undo
        release(100, 100, null);

        // moving state because the mouse is up
        redo("Subpath Start", MOVING_TO_NEXT_ANCHOR);
        assertThat(comp).activePathIs(path);
    }

    @Test
    @DisplayName("undo after mouse click")
    void undoAfterMouseClicked() {
        click(100, 100);

        Path path = comp.getActivePath();
        assertThat(path.getActiveSubpath()).numAnchorsIs(1);

        undo("Subpath Start", null);
        assertThat(comp).hasNoPath();

        move(110, 100, null);

        // moving state because the mouse is up
        redo("Subpath Start", MOVING_TO_NEXT_ANCHOR);
        assertThat(comp).activePathIs(path);

        undo("Subpath Start", null);
        assertThat(comp).hasNoPath();

        // a mouse press would start a new path
    }

    /**
     * "The Bezier Game" at https://bezier.method.ac/ has this
     * challenge where a heart shape is built using only two anchor points.
     * The handles are broken twice with Alt while building the shape.
     */
    @Test
    @DisplayName("two-point heart")
    void buildingTwoPointHeart() {
        // press at the first anchor point
        press(100, 100, DRAGGING_OUT_CONTROL);
        Path path = comp.getActivePath();
        SubPath subpath = path.getActiveSubpath();
        assertThat(subpath).numAnchorsIs(1);
        AnchorPoint firstAnchor = subpath.getAnchor(0);
        assertThat(firstAnchor)
            .typeIs(SYMMETRIC)
            .isAt(100, 100);
        dragOutThenBreakOutHandle(firstAnchor, 100, 100, 50);

        // move to the second anchor point and press to fix it
        move(100, 200, MOVING_TO_NEXT_ANCHOR);
        press(100, 200, DRAGGING_OUT_CONTROL);
        assertThat(subpath).numAnchorsIs(2);
        AnchorPoint secondAnchor = subpath.getAnchor(1);
        assertThat(secondAnchor)
            .typeIs(SYMMETRIC)
            .isAt(100, 200);
        dragOutThenBreakOutHandle(secondAnchor, 100, 200, -50);

        // move back to the first anchor point and press to close
        move(100, 100, MOVING_TO_NEXT_ANCHOR);
        press(100, 100, IDLE);
        assertThat(subpath)
            .numAnchorsIs(2)
            .isClosed()
            .isFinished();

        // releasing should not change anything
        release(100, 100, IDLE);
        assertThat(subpath)
            .numAnchorsIs(2)
            .isClosed()
            .isFinished()
            .isConsistent();
        assertThat(path)
            .numSubPathsIs(1)
            .activeSubPathIs(subpath)
            .isConsistent();

        // the resulting heart shape
        var heart = new Path2D.Double();
        heart.moveTo(100, 100);
        heart.curveTo(150, 50, 150, 150, 100, 200);
        heart.curveTo(50, 150, 50, 50, 100, 100);
        heart.closePath();
        assertThat(path).hasImShapeEqualTo(heart, 0.01);
    }

    /**
     * Continues the drag started by pressing at the anchor's location (x, y):
     * drags out symmetric handles in the opposite direction of the desired "in"
     * handle ("out" at x + dx, y + 50), then Alt-drags the "out" handle up to
     * (x + dx, y - 50), which breaks the handles: the "in" handle must stay at
     * (x - dx, y - 50).
     */
    private void dragOutThenBreakOutHandle(AnchorPoint anchor, int x, int y, int dx) {
        drag(x + dx / 2, y + 25, DRAGGING_OUT_CONTROL);
        drag(x + dx, y + 50, DRAGGING_OUT_CONTROL);
        assertThat(anchor)
            .hasCtrlOutAt(x + dx, y + 50)
            .hasCtrlInAt(x - dx, y - 50);

        // alt-drag the "out" handle to its place
        altDrag(x + dx, y - 25, DRAGGING_OUT_CONTROL);
        assertThat(anchor).typeIs(CUSP);
        altDrag(x + dx, y - 50, DRAGGING_OUT_CONTROL);
        release(x + dx, y - 50, MOVING_TO_NEXT_ANCHOR);
        assertThat(anchor)
            .hasCtrlOutAt(x + dx, y - 50)
            // since alt breaks the handles, the "in" handle is not supposed to move
            .hasCtrlInAt(x - dx, y - 50);
    }

    // The previous "heart with two anchors" test only
    // broke the currently dragged handles by alt-dragging.
    // This one tests breaking old handles.
    @Test
    @DisplayName("breaking old handles with Alt")
    void breakingOldHandlesWithAlt() {
        // add the first anchor point
        press(100, 100, DRAGGING_OUT_CONTROL);
        Path path = comp.getActivePath();
        SubPath subpath = path.getActiveSubpath();
        assertThat(subpath).numAnchorsIs(1);
        AnchorPoint firstAnchor = subpath.getAnchor(0);

        // drag out its handles
        drag(120, 100, DRAGGING_OUT_CONTROL);
        drag(140, 100, DRAGGING_OUT_CONTROL);
        release(150, 100, MOVING_TO_NEXT_ANCHOR);
        assertThat(firstAnchor)
            .hasCtrlOutAt(150, 100)
            .hasCtrlInAt(50, 100);

        // create a second point by clicking
        move(175, 100, MOVING_TO_NEXT_ANCHOR);
        click(200, 100);
        assertThat(subpath).numAnchorsIs(2);

        // alt-move back to the out control of the first point
        move(175, 100, MOVING_TO_NEXT_ANCHOR);
        altMove(165, 100, MOVE_EDITING_PREVIOUS);
        // getting close now, the out control should activate
        altMove(151, 100, MOVE_EDITING_PREVIOUS);
        assertThat(firstAnchor.ctrlOut)
            .isAt(150, 100)
            .isActive();

        // drag it downwards
        altPress(151, 100, DRAG_EDITING_PREVIOUS);
        drag(151, 150, DRAG_EDITING_PREVIOUS);
        release(151, 200, MOVING_TO_NEXT_ANCHOR);
        // check that the out handle was moved
        assertThat(firstAnchor.ctrlOut)
            .isAt(150, 200)
            .isActive();
        // check that the in handle was NOT moved
        assertThat(firstAnchor.ctrlIn)
            .isAt(50, 100)
            .isNotActive();

        // Move the mouse away. The out control should deactivate
        move(150, 150, MOVING_TO_NEXT_ANCHOR);
        assertThat(firstAnchor.ctrlOut)
            .isAt(150, 200)
            .isNotActive();
    }

    @ParameterizedTest(name = "{0} toggles the move-editing state")
    @EnumSource(CtrlOrAlt.class)
    void modifierKeyTogglesMoveEditingState(CtrlOrAlt modifier) {
        click(100, 100);

        move(125, 100, MOVING_TO_NEXT_ANCHOR);
        // pressing the modifier stops the rubber band...
        move(150, 100, MOVE_EDITING_PREVIOUS, modifier.modifiers);
        // ...and releasing it resumes normal path building
        move(175, 100, MOVING_TO_NEXT_ANCHOR);
    }

    /**
     * Ctrl-drag moves a previous anchor. Alt-drag on a previous anchor
     * (rather than on a handle) drags out new, symmetric handles.
     */
    @ParameterizedTest(name = "{0}-drag on a previous anchor")
    @EnumSource(CtrlOrAlt.class)
    void modifierDragOnPreviousAnchor(CtrlOrAlt modifier) {
        SubPath subpath = buildUnfinishedHorizontalSubPath();
        AnchorPoint secondAnchor = subpath.getAnchor(1);
        Modifiers mod = modifier.modifiers;

        // move back towards the second anchor: it activates when the mouse is close
        move(275, 100, MOVING_TO_NEXT_ANCHOR);
        move(250, 100, MOVING_TO_NEXT_ANCHOR);
        move(202, 100, MOVE_EDITING_PREVIOUS, mod);
        assertEditedPointIsActive(secondAnchor, modifier, 200, 100);

        // even closer, but without the modifier: nothing should be active
        move(201, 100, MOVING_TO_NEXT_ANCHOR);
        assertThat(secondAnchor).isNotActive();
        assertThat(secondAnchor.ctrlOut).isNotActive();

        // press on the second anchor...
        press(200, 100, DRAG_EDITING_PREVIOUS, mod);
        assertEditedPointIsActive(secondAnchor, modifier, 200, 100);
        // ...and drag it downwards
        drag(200, 150, DRAG_EDITING_PREVIOUS);
        assertEditedPointIsActive(secondAnchor, modifier, 200, 150);
        release(200, 200, MOVING_TO_NEXT_ANCHOR);

        switch (modifier) {
            case CTRL -> assertThat(secondAnchor).isAt(200, 200).isActive();
            case ALT -> {
                assertThat(secondAnchor.ctrlOut).isAt(200, 200).isActive();
                // the in handle moved up symmetrically, the anchor itself didn't move
                assertThat(secondAnchor)
                    .isAt(200, 100)
                    .hasCtrlInAt(200, 0);
            }
        }

        // move away: the point should deactivate
        move(150, 100, MOVING_TO_NEXT_ANCHOR);
        assertThat(secondAnchor).isNotActive();
        assertThat(secondAnchor.ctrlOut).isNotActive();
    }

    @Test
    @DisplayName("Ctrl-drag on an anchor of a finished subpath")
    void ctrlDragOnAnchorOfFinishedSubPath() {
        SubPath subpath = buildUnfinishedHorizontalSubPath();
        AnchorPoint firstAnchor = subpath.getAnchor(0);

        // ctrl-click between the anchors to finish the subpath without closing it
        ctrlClick(150, 100, IDLE);
        assertThat(subpath)
            .numAnchorsIs(3)
            .isNotClosed()
            .isFinished();

        move(120, 100, IDLE);
        // ctrl-press on the first anchor...
        ctrlPress(100, 100, DRAG_EDITING_PREVIOUS);
        // ...and drag it downwards
        drag(100, 150, DRAG_EDITING_PREVIOUS);
        release(100, 200, IDLE);
        assertThat(firstAnchor).isAt(100, 200);
    }

    /**
     * Builds an unfinished subpath of straight segments with anchors at x = 100, 200 and 300.
     */
    private SubPath buildUnfinishedHorizontalSubPath() {
        click(100, 100);
        click(200, 100);
        click(300, 100);

        SubPath subpath = comp.getActivePath().getActiveSubpath();
        assertThat(subpath)
            .numAnchorsIs(3)
            .isNotClosed()
            .isNotFinished();
        return subpath;
    }

    /**
     * Ctrl activates the anchor itself, Alt activates its out handle.
     */
    private static void assertEditedPointIsActive(AnchorPoint anchor, CtrlOrAlt modifier,
                                                  double x, double y) {
        switch (modifier) {
            case CTRL -> assertThat(anchor).isActive().isAt(x, y);
            case ALT -> assertThat(anchor.ctrlOut).isActive().isAt(x, y);
        }
        assertThat(anchor).typeIs(SYMMETRIC);
    }

    @Test
    @DisplayName("moving point follows the mouse after undoing the closing of a subpath")
    void movingPointFollowsMouseAfterUndoingClose() {
        SubPath subPath = build3PointSubPath(Ending.CLOSED, Curvature.CURVED, 100, 100);

        // move the mouse away before undoing
        move(142, 42, IDLE);

        undo("Close Subpath", MOVING_TO_NEXT_ANCHOR);

        assertThat(subPath.getMovingPoint()).isAt(142, 42);
    }

    @Test
    @DisplayName("constrained straight path")
    void constrainedStraightPath() {
        click(100, 100);
        shiftClick(300, 110);

        Path path = comp.getActivePath();
        assertThat(path)
            .isNotNull()
            .numSubPathsIs(1)
            .isConsistent();
        SubPath subpath = path.getActiveSubpath();
        assertThat(subpath)
            .isNotFinished()
            .numAnchorsIs(2);
        AnchorPoint secondAnchor = subpath.getAnchor(1);

        // Not at 300, 110 because it is constrained.
        // The controls should remain retracted because it was a click.
        assertThat(secondAnchor)
            .isAt(300, 100)
            .bothControlsAreRetracted();

        undo("Add Anchor Point", MOVING_TO_NEXT_ANCHOR);
        undo("Subpath Start", null);
        redo("Subpath Start", MOVING_TO_NEXT_ANCHOR);
        redo("Add Anchor Point", MOVING_TO_NEXT_ANCHOR);

        // expect the constrained position
        assertThat(secondAnchor)
            .isAt(300, 100)
            .bothControlsAreRetracted();

        // ctrl-click to finish
        ctrlClick(314, 314, IDLE);
        assertThat(subpath)
            .isFinished()
            .numAnchorsIs(2);

        // Start a new subpath with shift-click.
        // As this is the first point on the subpath, it should not be constrained.
        shiftClick(511, 111);
        assertThat(path)
            .isNotNull()
            .numSubPathsIs(2)
            .isConsistent();
        SubPath newSubPath = path.getActiveSubpath();
        assertThat(newSubPath)
            .isNotFinished()
            .numAnchorsIs(1)
            .firstAnchorIsAt(511, 111);
    }

    @Test
    @DisplayName("constrained curved path")
    void constrainedCurvedPath() {
        // Start a new curve with shift-press.
        // As this is the first point on the subpath, it should not be constrained.
        shiftPress(314, 314, DRAGGING_OUT_CONTROL);

        // Shift-drag the out control to the right
        // The control should be constrained relative to the anchor.
        shiftDrag(330, 317, DRAGGING_OUT_CONTROL);
        shiftDrag(350, 318, DRAGGING_OUT_CONTROL);
        shiftRelease(350, 318, MOVING_TO_NEXT_ANCHOR);

        // Check the results so far
        Path path = comp.getActivePath();
        assertThat(path)
            .isNotNull()
            .numSubPathsIs(1)
            .isConsistent();
        SubPath subpath = path.getActiveSubpath();
        assertThat(subpath)
            .isNotFinished()
            .numAnchorsIs(1);
        AnchorPoint firstAnchor = subpath.getAnchor(0);
        assertThat(firstAnchor)
            .isAt(314, 314)
            .hasCtrlOutAt(350, 314); // constrained horizontally

        // shift-move the moving point and check that it is constrained
        // relative to the first anchor point (and not relative to its
        // out control, where the mouse was released)
        shiftMove(316, 500, MOVING_TO_NEXT_ANCHOR);
        assertThat(subpath).hasMovingPointAt(314, 500);

        // shift-press and check that the constraining is still OK
        shiftPress(316, 510, DRAGGING_OUT_CONTROL);
        assertThat(subpath)
            .hasNoMovingPoint()
            .isNotFinished()
            .numAnchorsIs(2);
        AnchorPoint secondAnchor = subpath.getAnchor(1);
        assertThat(secondAnchor).isAt(314, 510);
    }

    @Test
    @DisplayName("starting with Shift-click")
    void startingWithShiftClick() {
        // starting with shift-click should not cause any exceptions,
        // even tough the last relative coordinates are not yet initialized
        shiftClick(456, 654);

        Path path = comp.getActivePath();
        assertThat(path.getActiveSubpath())
            .isNotFinished()
            .numAnchorsIs(1)
            .firstAnchorIsAt(456, 654);
    }

    private SubPath build3PointSubPath(Ending ending, Curvature curvature,
                                       int startX, int startY) {
        // first anchor: the out handle goes to the upper right
        placeAnchor(startX, startY, curvature, 40, -40);
        SubPath subpath = comp.getActivePath().getActiveSubpath();
        assertThat(subpath).numAnchorsIs(1);

        // move towards the second anchor, then place it
        move(startX + 80, startY, MOVING_TO_NEXT_ANCHOR);
        move(startX + 90, startY, MOVING_TO_NEXT_ANCHOR);
        placeAnchor(startX + 100, startY, curvature, 30, 30);
        assertThat(subpath).numAnchorsIs(2);

        // move towards the third anchor, then place it
        move(startX + 70, startY + 100, MOVING_TO_NEXT_ANCHOR);
        move(startX + 60, startY + 100, MOVING_TO_NEXT_ANCHOR);
        placeAnchor(startX + 50, startY + 100, curvature, -40, 0);
        assertThat(subpath).numAnchorsIs(3);

        switch (ending) {
            // a point far away from all handles
            case OPEN -> finishWithCtrlClick(subpath, startX + 92, startY + 142);
            case CLOSED -> closeByClickingFirstAnchor(subpath, startX, startY);
        }
        assertThat(subpath).numAnchorsIs(3);
        return subpath;
    }

    /**
     * Places a new anchor by pressing at (x, y). If the curvature is CURVED, the
     * out handle is dragged by (handleDx, handleDy) before the mouse is released.
     */
    private void placeAnchor(int x, int y, Curvature curvature,
                             int handleDx, int handleDy) {
        press(x, y, DRAGGING_OUT_CONTROL);

        SubPath subpath = comp.getActivePath().getActiveSubpath();
        AnchorPoint anchor = subpath.getLastAnchor();
        int numAnchors = subpath.getNumAnchors();
        assertThat(anchor)
            .isAt(x, y)
            .isAtIm(x, y);

        switch (curvature) {
            case CURVED -> {
                drag(x + handleDx / 3, y + handleDy / 3, DRAGGING_OUT_CONTROL);
                drag(x + 2 * handleDx / 3, y + 2 * handleDy / 3, DRAGGING_OUT_CONTROL);
                // dragging out handles must not add anchors
                assertThat(subpath).numAnchorsIs(numAnchors);

                // the release sets the final position of the handle
                release(x + handleDx, y + handleDy, MOVING_TO_NEXT_ANCHOR);
                assertThat(anchor.ctrlOut)
                    .isAt(x + handleDx, y + handleDy)
                    .isAtIm(x + handleDx, y + handleDy)
                    .isNotRetracted();
                assertThat(anchor.ctrlIn).isNotRetracted();
            }
            case STRAIGHT -> {
                // release at the click location: the handles stay retracted
                release(x, y, MOVING_TO_NEXT_ANCHOR);
                assertThat(anchor).bothControlsAreRetracted();
            }
        }
        assertThat(subpath).numAnchorsIs(numAnchors);
    }

    private void finishWithCtrlClick(SubPath subpath, int x, int y) {
        // a Ctrl-click that is not on any handle finishes the subpath without closing it
        ctrlClick(x, y, IDLE);
        assertThat(subpath)
            .isConsistent()
            .isNotClosed()
            .isFinished()
            .firstAnchorIsNotActive();
    }

    private void closeByClickingFirstAnchor(SubPath subpath, int firstX, int firstY) {
        // the first anchor activates only when the mouse gets close to it
        move(firstX, firstY + 20, MOVING_TO_NEXT_ANCHOR);
        assertThat(subpath)
            .isNotClosed()
            .firstAnchorIsNotActive();
        move(firstX, firstY + 3, MOVING_TO_NEXT_ANCHOR);
        assertThat(subpath)
            .isNotClosed()
            .isNotFinished()
            .firstAnchorIsActive();

        // clicking on the active first anchor closes the subpath
        press(firstX, firstY, IDLE);
        assertThat(subpath)
            .isConsistent()
            .isClosed()
            .isFinished()
            .firstAnchorIsNotActive();
        release(firstX, firstY, IDLE);
    }

    private void undoRedo3PointSubpath(SubPath subPath, Ending ending) {
        String lastEdit = ending.lastEditName;
        assertHistoryEditsAre(
            "Subpath Start",
            "Add Anchor Point",
            "Add Anchor Point",
            lastEdit);
        assertFinished(subPath, ending);
        move(0, 0, IDLE);

        // undo everything, moving the mouse after each step
        undo(lastEdit, MOVING_TO_NEXT_ANCHOR);
        assertThat(subPath).isNotClosed().isNotFinished().numAnchorsIs(3);
        moveToNewLocation(MOVING_TO_NEXT_ANCHOR);

        undo("Add Anchor Point", MOVING_TO_NEXT_ANCHOR);
        assertThat(subPath).numAnchorsIs(2);
        moveToNewLocation(MOVING_TO_NEXT_ANCHOR);

        undo("Add Anchor Point", MOVING_TO_NEXT_ANCHOR);
        assertThat(subPath).isNotClosed().isNotFinished().numAnchorsIs(1);
        moveToNewLocation(MOVING_TO_NEXT_ANCHOR);

        undo("Subpath Start", NO_PATH);
        assertThat(comp).hasNoPath();
        // the subpath object itself is untouched, it was just removed from the path
        assertThat(subPath).numAnchorsIs(1);
        moveToNewLocation(NO_PATH);

        // redo everything, moving the mouse after each step
        redo("Subpath Start", MOVING_TO_NEXT_ANCHOR);
        assertThat(subPath).numAnchorsIs(1);
        moveToNewLocation(MOVING_TO_NEXT_ANCHOR);

        redo("Add Anchor Point", MOVING_TO_NEXT_ANCHOR);
        assertThat(subPath).numAnchorsIs(2);
        moveToNewLocation(MOVING_TO_NEXT_ANCHOR);

        redo("Add Anchor Point", MOVING_TO_NEXT_ANCHOR);
        assertThat(subPath).isNotClosed().isNotFinished().numAnchorsIs(3);
        moveToNewLocation(MOVING_TO_NEXT_ANCHOR);

        redo(lastEdit, IDLE);
        assertFinished(subPath, ending);
        assertThat(subPath).numAnchorsIs(3);
        moveToNewLocation(IDLE);
    }

    private static void assertFinished(SubPath subPath, Ending ending) {
        assertThat(subPath).isFinished();
        if (ending == Ending.CLOSED) {
            assertThat(subPath).isClosed();
        } else {
            assertThat(subPath).isNotClosed();
        }
    }

    private void undoRedoMultipleSubpaths() {
        undoAndRedoAll(
            new UndoRedoStep("Subpath Start", NO_PATH, MOVING_TO_NEXT_ANCHOR),
            new UndoRedoStep("Add Anchor Point", MOVING_TO_NEXT_ANCHOR, MOVING_TO_NEXT_ANCHOR),
            new UndoRedoStep("Add Anchor Point", MOVING_TO_NEXT_ANCHOR, MOVING_TO_NEXT_ANCHOR),
            new UndoRedoStep("Finish Subpath", MOVING_TO_NEXT_ANCHOR, IDLE),
            // undoing the start of the second subpath leaves the first one finished
            new UndoRedoStep("Subpath Start", IDLE, MOVING_TO_NEXT_ANCHOR),
            new UndoRedoStep("Add Anchor Point", MOVING_TO_NEXT_ANCHOR, MOVING_TO_NEXT_ANCHOR),
            new UndoRedoStep("Add Anchor Point", MOVING_TO_NEXT_ANCHOR, MOVING_TO_NEXT_ANCHOR),
            new UndoRedoStep("Close Subpath", MOVING_TO_NEXT_ANCHOR, IDLE));
    }

    /**
     * Verifies that the history contains exactly the given edits, then undoes
     * all of them (last first) and redoes all of them, checking the build state
     * and moving the mouse after every step.
     */
    private void undoAndRedoAll(UndoRedoStep... steps) {
        String[] editNames = Arrays.stream(steps)
            .map(UndoRedoStep::editName)
            .toArray(String[]::new);
        assertHistoryEditsAre(editNames);

        for (int i = steps.length - 1; i >= 0; i--) {
            BuildState state = steps[i].stateAfterUndo();
            undo(steps[i].editName(), state);
            moveToNewLocation(state);
        }
        for (UndoRedoStep step : steps) {
            redo(step.editName(), step.stateAfterRedo());
            moveToNewLocation(step.stateAfterRedo());
        }
    }

    private void undo(String edit, BuildState state) {
        History.undo(edit);
        checkState(state);
    }

    private void redo(String edit, BuildState state) {
        History.redo(edit);
        checkState(state);
    }

    private void press(int x, int y, BuildState state) {
        press(x, y, state, Modifiers.NONE);
    }

    private void ctrlPress(int x, int y, BuildState state) {
        press(x, y, state, Modifiers.CTRL);
    }

    private void altPress(int x, int y, BuildState state) {
        press(x, y, state, Modifiers.ALT);
    }

    private void shiftPress(int x, int y, BuildState state) {
        press(x, y, state, Modifiers.SHIFT);
    }

    private void press(int x, int y, BuildState state, Modifiers modifiers) {
        // go through the event dispatcher
        // because the undo uses its "mouseDown" state
        modifiers.dispatchPressedEvent(x, y, view);
        checkState(state);
        penTool.paintOverCanvas(g, comp);
    }

    private void click(int x, int y) {
        press(x, y, DRAGGING_OUT_CONTROL);
        release(x, y, MOVING_TO_NEXT_ANCHOR);
    }

    private void shiftClick(int x, int y) {
        shiftPress(x, y, DRAGGING_OUT_CONTROL);
        shiftRelease(x, y, MOVING_TO_NEXT_ANCHOR);
    }

    private void ctrlClick(int x, int y, BuildState state) {
        ctrlPress(x, y, state);
        ctrlRelease(x, y, state);
    }

    private void drag(int x, int y, BuildState state) {
        drag(x, y, state, Modifiers.NONE);
    }

    private void altDrag(int x, int y, BuildState state) {
        drag(x, y, state, Modifiers.ALT);
    }

    private void shiftDrag(int x, int y, BuildState state) {
        drag(x, y, state, Modifiers.SHIFT);
    }

    private void drag(int x, int y, BuildState state, Modifiers modifiers) {
        modifiers.dispatchDraggedEvent(x, y, view);
        checkState(state);
        penTool.paintOverCanvas(g, comp);
    }

    private void release(int x, int y, BuildState state) {
        release(x, y, state, Modifiers.NONE);
    }

    private void shiftRelease(int x, int y, BuildState state) {
        release(x, y, state, Modifiers.SHIFT);
    }

    private void ctrlRelease(int x, int y, BuildState state) {
        release(x, y, state, Modifiers.CTRL);
    }

    private void release(int x, int y, BuildState state, Modifiers modifiers) {
        modifiers.dispatchReleasedEvent(x, y, view);
        checkState(state);
        penTool.paintOverCanvas(g, comp);
    }

    private void move(int x, int y, BuildState state) {
        move(x, y, state, Modifiers.NONE);
    }

    private void ctrlMove(int x, int y, BuildState state) {
        move(x, y, state, Modifiers.CTRL);
    }

    private void altMove(int x, int y, BuildState state) {
        move(x, y, state, Modifiers.ALT);
    }

    private void shiftMove(int x, int y, BuildState state) {
        move(x, y, state, Modifiers.SHIFT);
    }

    private void move(int x, int y, BuildState state, Modifiers modifiers) {
        modifiers.dispatchMoveEvent(x, y, view);
        checkState(state);
        penTool.paintOverCanvas(g, comp);
    }

    private void checkState(BuildState expected) {
        Path path = comp.getActivePath();
        if (expected == null) {
            assertThat(path).isNull();
        } else {
            assertThat(penTool.getBuildState()).isEqualTo(expected);
        }
    }

    private void moveToNewLocation(BuildState expectedState) {
        mouseMoveCounter++;
        move(mouseMoveCounter, mouseMoveCounter, expectedState);
    }
}
