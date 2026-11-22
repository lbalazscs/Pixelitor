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
import org.junit.jupiter.params.provider.MethodSource;
import pixelitor.Composition;
import pixelitor.TestComps;
import pixelitor.UnitTestEnv;
import pixelitor.Views;
import pixelitor.gui.View;
import pixelitor.history.History;
import pixelitor.layers.ColorFillLayer;
import pixelitor.selection.SelectionActions;
import pixelitor.tools.Tools;
import pixelitor.utils.input.Modifiers;

import java.awt.Rectangle;
import java.util.stream.Stream;

import static pixelitor.HistoryHelper.*;
import static pixelitor.assertions.PixelitorAssertions.assertThat;
import static pixelitor.history.History.redo;
import static pixelitor.history.History.undo;
import static pixelitor.selection.ShapeCombinator.REPLACE;

@DisplayName("Path Tools tests")
@TestMethodOrder(MethodOrderer.Random.class)
class PathToolsTest {
    private View view;
    private Composition comp;

    @BeforeAll
    static void beforeAllTests() {
        UnitTestEnv.init();
    }

    @BeforeEach
    void beforeEachTest() {
        Tools.MouseDispatcher.resetMouseState();
        Tools.setActiveTool(Tools.PEN);

        // the layer type doesn't matter
        comp = TestComps.createComp("PathToolsTest", ColorFillLayer.class, 300, 300);

        view = comp.getView(); // a mock view

        // The pen tool is a singleton that keeps its state between the tests.
        // It is already the active tool here, so the activation methods
        // are called explicitly to re-initialize it for the new view.
        Tools.PEN.reset();
        Tools.PEN.activate();
        Tools.PEN.toolActivated(view);

        assertThat(Tools.PEN)
            .isActive()
            .pathActionAreNotEnabled();
        assertThat(comp).hasNoPath();

        History.clear();
    }

    private static Stream<PathTool> pathTools() {
        return Stream.of(Tools.PEN, Tools.NODE, Tools.TRANSFORM_PATH);
    }

    @ParameterizedTest
    @MethodSource("pathTools")
    @DisplayName("convert path to selection")
    void convertPathToSelection(PathTool tool) {
        createSimpleClosedPathInPenTool();
        tool.activate();
        assertThat(tool).isActive();

        PathActions.convertToSelection();
        assertThat(Tools.FREEHAND_SELECTION).isActive();
        assertThat(comp).hasSelection();

        undo("Convert Path to Selection");
        assertThat(tool).isActive();
        assertThat(comp)
            .hasPath()
            .doesNotHaveSelection();

        redo("Convert Path to Selection");
        assertThat(Tools.FREEHAND_SELECTION).isActive();
        assertThat(comp)
            .hasNoPath()
            .hasSelection();
    }

    @Test
    @DisplayName("convert selection to path")
    void convertSelectionToPath() {
        Tools.setActiveTool(Tools.RECTANGLE_SELECTION);
        assertThat(Tools.RECTANGLE_SELECTION)
            .isActive()
            .combinatorIs(REPLACE);

        // create a rectangular selection from (100, 100) to (200, 200)
        press(100, 100);
        drag(150, 150);
        release(200, 200);
        assertThat(comp)
            .hasSelection()
            .hasNoPath();

        SelectionActions.getConvertToPath().actionPerformed(null);
        assertThat(Tools.NODE).isActive();
        assertThat(comp)
            .doesNotHaveSelection()
            .hasPath();
        assertThat(comp.getActivePath().getImBounds())
            .isEqualTo(new Rectangle(100, 100, 100, 100));

        undo("Convert Selection to Path");
        assertThat(Tools.FREEHAND_SELECTION).isActive(); // current behavior, not the tool used for the selection
        assertThat(comp)
            .hasSelection()
            .hasNoPath();

        redo("Convert Selection to Path");
        assertThat(Tools.NODE).isActive();
        assertThat(comp)
            .doesNotHaveSelection()
            .hasPath();
    }

    @Test
    @DisplayName("undo a node tool edit while the pen tool is active")
    void undoNodeToolEditWhilePenToolIsActive() {
        // create a 2-point path in the pen tool
        Tools.PEN.activate();
        click(100, 100);
        click(200, 100);

        SubPath subpath = comp.getActivePath().getActiveSubpath();
        assertThat(subpath).numAnchorsIs(2).isNotClosed();
        AnchorPoint firstAnchor = subpath.getAnchor(0);
        assertThat(firstAnchor).isAt(100, 100);

        // switch to the node tool and drag the first anchor downwards
        Tools.NODE.activate();
        assertThat(Tools.NODE).isActive();
        assertThat(comp).hasPath();
        press(100, 100);
        release(100, 200);
        assertThat(firstAnchor).isAt(100, 200);

        // switch back to the pen tool and undo the move
        Tools.PEN.activate();
        assertThat(comp).hasPath();
        assertThat(firstAnchor).isAt(100, 200);
        undo("Move Anchor Point");
        assertThat(firstAnchor).isAt(100, 100);

        // the unfinished subpath can still be continued
        click(300, 100);
        assertThat(subpath)
            .numAnchorsIs(3)
            .isNotFinished();
        assertThat(subpath.getAnchor(2)).isAt(300, 100);
        assertThat(firstAnchor).isAt(100, 100);
    }

    @Test
    @DisplayName("undo pen tool edits while the node tool is active")
    void undoPenToolEditsWhileNodeToolIsActive() {
        SubPath subPath = createSimpleClosedPathInPenTool();

        // switch to the node tool and move the first anchor upwards
        Tools.NODE.activate();
        assertThat(comp).hasPath();
        AnchorPoint firstAnchor = subPath.getAnchor(0);
        assertThat(firstAnchor).isAt(100, 100);
        press(100, 100);
        release(100, 50);
        assertThat(firstAnchor).isAt(100, 50);

        assertHistoryEditsAre(
            "Subpath Start",
            "Add Anchor Point",
            "Add Anchor Point",
            "Close Subpath",
            "Move Anchor Point");

        // undo everything
        undoAll(
            "Move Anchor Point",
            "Close Subpath",
            "Add Anchor Point",
            "Add Anchor Point",
            "Subpath Start");
        assertThat(Tools.NODE).isActive();
        assertThat(comp).hasNoPath();

        // redo everything
        redo("Subpath Start");
        assertThat(Tools.NODE).isActive();
        assertThat(comp).hasPath();

        redoAll("Add Anchor Point", "Add Anchor Point");
        assertThat(subPath).isNotClosed();
        redo("Close Subpath");
        assertThat(subPath).isClosed();

        assertThat(firstAnchor).isAt(100, 100);
        redo("Move Anchor Point");
        assertThat(firstAnchor).isAt(100, 50);
    }

    @Test
    @DisplayName("delete subpath and path in node tool")
    void deleteSubPathAndPathInNodeTool() {
        // create a path with two subpaths
        Path path = new Path(comp, true);

        path.startNewSubpath(10, 20, view);
        SubPath subpath = path.getActiveSubpath();
        subpath.addAnchor(20, 10);
        subpath.finish(comp, false);

        path.startNewSubpath(100, 20, view);
        SubPath newSubpath = path.getActiveSubpath();
        newSubpath.addAnchor(100, 120);
        newSubpath.finish(comp, false);

        // there are no edits yet, because this was not created with the build API
        History.assertNumEditsIs(0);

        Tools.NODE.activate();

        assertThat(Tools.NODE).isActive();
        assertThat(comp).activePathIs(path);
        assertThat(path)
            .numSubPathsIs(2)
            .activeSubPathIs(newSubpath);

        newSubpath.delete();
        History.assertNumEditsIs(1);
        assertThat(path)
            .numSubPathsIs(1)
            .activeSubPathIs(subpath);
        assertThat(Tools.NODE)
            .isActive();

        // go to the pen tool and back to node - should have no effect
        Tools.PEN.activate();
        Tools.NODE.activate();

        undo("Delete Subpath");
        path = Views.getActivePath(); // path reference changed by undo

        assertThat(path).numSubPathsIs(2);

        redo("Delete Subpath");
        path = Views.getActivePath(); // path reference changed by redo
        assertThat(path)
            .numSubPathsIs(1)
            .activeSubPathIs(subpath);
        assertThat(Tools.NODE)
            .isActive();

        path.delete();
        History.assertNumEditsIs(2);
        assertThat(Tools.PEN).isActive();
        assertThat(comp).hasNoPath();

        undo("Delete Path");
        assertThat(Tools.NODE).isActive();
        assertThat(comp).activePathIs(path);

        redo("Delete Path");
        assertThat(Tools.PEN).isActive();
        assertThat(comp).hasNoPath();
    }

    @Test
    @DisplayName("undo/redo of a pen tool path updates the path actions")
    void undoRedoOfPenToolPathUpdatesPathActions() {
        SubPath subPath = createSimpleClosedPathInPenTool();
        Path path = comp.getActivePath();

        undoAll("Close Subpath", "Add Anchor Point", "Add Anchor Point", "Subpath Start");
        assertThat(comp).hasNoPath();
        assertThat(Tools.PEN).pathActionAreNotEnabled();

        redoAll("Subpath Start", "Add Anchor Point", "Add Anchor Point", "Close Subpath");
        assertThat(Tools.PEN)
            .isActive()
            .pathActionAreEnabled();
        assertThat(comp).activePathIs(path);
        // redo restores the original objects, not copies
        assertThat(path.getSubPath(0)).isSameAs(subPath);
        assertThat(subPath)
            .isClosed()
            .isFinished()
            .numAnchorsIs(3);
    }

    private SubPath createSimpleClosedPathInPenTool() {
        Tools.PEN.activate();
        assertThat(Tools.PEN)
            .isActive()
            .pathActionAreNotEnabled();
        assertThat(comp).hasNoPath();

        // a triangle
        click(100, 100);
        click(200, 100);
        click(100, 200);
        click(100, 100); // clicking on the first anchor closes the subpath

        assertThat(Tools.PEN)
            .isActive()
            .pathActionAreEnabled();
        assertThat(comp).hasPath();

        Path path = comp.getActivePath();
        assertThat(path).numSubPathsIs(1);

        SubPath subPath = path.getSubPath(0);
        assertThat(subPath)
            .isClosed()
            .isFinished()
            .numAnchorsIs(3);
        return subPath;
    }

    private void click(int x, int y) {
        press(x, y);
        release(x, y);
    }

    private void press(int x, int y) {
        Modifiers.NONE.dispatchPressedEvent(x, y, view);
    }

    private void drag(int x, int y) {
        Modifiers.NONE.dispatchDraggedEvent(x, y, view);
    }

    private void release(int x, int y) {
        Modifiers.NONE.dispatchReleasedEvent(x, y, view);
    }
}
