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
import pixelitor.gui.View;
import pixelitor.history.History;
import pixelitor.layers.ColorFillLayer;
import pixelitor.utils.Shapes;

import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.*;
import java.util.stream.Stream;

import static pixelitor.assertions.PixelitorAssertions.assertThat;
import static pixelitor.tools.pen.AnchorPointType.SYMMETRIC;

@DisplayName("Path tests")
@TestMethodOrder(MethodOrderer.Random.class)
class PathTest {
    private View view;
    private Composition comp;

    @BeforeAll
    static void beforeAllTests() {
        UnitTestEnv.init();
    }

    @BeforeEach
    void beforeEachTest() {
        // the layer type doesn't matter
        comp = TestComps.createComp("PathTest", ColorFillLayer.class);
        view = comp.getView(); // a mock view
        History.clear();
    }

    @Test
    @DisplayName("deleting anchor points")
    void deletingAnchorPoints() {
        var shape = new Rectangle(10, 10, 100, 100);
        Path path = Shapes.shapeToPath(shape, view);
        SubPath subpath = path.getActiveSubpath();
        assertThat(subpath).numAnchorsIs(4);

        subpath.getAnchor(3).delete(); // delete the last
        assertThat(subpath).numAnchorsIs(3);
        subpath.getAnchor(2).delete(); // delete the last again
        assertThat(subpath).numAnchorsIs(2);
        subpath.getAnchor(0).delete(); // delete the first
        assertThat(subpath)
            .numAnchorsIs(1)
            .firstAnchorIsAt(110, 10);
        subpath.getAnchor(0).delete(); // delete the only remaining anchor (first and last)
        assertThat(subpath).numAnchorsIs(0);
        History.assertNumEditsIs(4);

        // The undo replaces the subpath object in the path,
        // so the old subpath reference must not be used anymore.
        History.undo("Delete Anchor Point");
        assertThat(path.getActiveSubpath())
            .numAnchorsIs(1)
            .firstAnchorIsAt(110, 10);
        History.undo("Delete Anchor Point");
        assertThat(path.getActiveSubpath())
            .numAnchorsIs(2)
            .firstAnchorIsAt(10, 10);

        History.redo("Delete Anchor Point");
        History.redo("Delete Anchor Point");
        assertThat(path.getActiveSubpath()).numAnchorsIs(0);
    }

    static Stream<Shape> shapeProvider() {
        return Stream.of(
            new Rectangle(20, 20, 40, 10),
            new Ellipse2D.Double(20, 20, 40, 10),
            new Line2D.Double(20, 20, 40, 10)
        );
    }

    @ParameterizedTest(name = "shape-to-path round trip: {0}")
    @MethodSource("shapeProvider")
    void shapeToPathRoundTrip(Shape shape) {
        Path path = Shapes.shapeToPath(shape, view);

        assertThat(path)
            .isConsistent()
            .hasImShapeEqualTo(shape, 0.01);
    }

    @Test
    @DisplayName("deep copy is independent of the original")
    void deepCopyIsIndependent() {
        Path original = Shapes.shapeToPath(new Rectangle(10, 10, 100, 100), view);
        Path copy = original.deepCopy(comp);

        assertThat(copy)
            .isConsistent()
            .activeSubPathIs(copy.getSubPath(0))
            .hasImShapeEqualTo(original.toImageSpaceShape(), 0.01);
        assertThat(copy.getSubPath(0)).isNotSameAs(original.getSubPath(0));

        // moving an anchor of the copy must not affect the original
        copy.getSubPath(0).getAnchor(0).setLocation(50, 60);
        assertThat(copy.getSubPath(0)).firstAnchorIsAt(50, 60);
        assertThat(original.getSubPath(0)).firstAnchorIsAt(10, 10);
    }

    @Test
    @DisplayName("shape with multiple subpaths")
    void shapeWithMultipleSubPathsToPath() {
        var shape = new Path2D.Double();
        shape.append(new Rectangle(10, 10, 20, 20), false);
        shape.append(new Ellipse2D.Double(50, 10, 20, 20), false);

        Path path = Shapes.shapeToPath(shape, view);

        assertThat(path)
            .isConsistent()
            .numSubPathsIs(2)
            .activeSubPathIs(path.getSubPath(1))
            .hasImShapeEqualTo(shape, 0.01);
    }

    @Test
    @DisplayName("quadratic curve is converted to a cubic one")
    void quadCurveIsConvertedToCubic() {
        var quad = new QuadCurve2D.Double(0, 0, 30, 60, 60, 0);

        Path path = Shapes.shapeToPath(quad, view);

        SubPath subpath = path.getActiveSubpath();
        assertThat(subpath)
            .numAnchorsIs(2)
            .isNotClosed();
        // the cubic control points are 2/3 of the way from
        // the end points towards the quadratic control point
        assertThat(subpath.getAnchor(0))
            .isAt(0, 0)
            .hasCtrlOutAt(20, 40);
        assertThat(subpath.getAnchor(1))
            .isAt(60, 0)
            .hasCtrlInAt(40, 40);
    }

    @Test
    @DisplayName("retracting handles is undoable")
    void retractHandlesIsUndoable() {
        // an ellipse has curved segments, so its anchors have visible handles
        Path path = Shapes.shapeToPath(new Ellipse2D.Double(20, 20, 40, 10), view);
        SubPath subpath = path.getActiveSubpath();
        AnchorPoint anchor = subpath.getAnchor(0);
        Point2D origCtrlOut = anchor.ctrlOut.getCoLocationCopy();
        assertThat(anchor.ctrlOut).isNotRetracted();

        anchor.retractHandles();
        History.assertNumEditsIs(1);
        assertThat(anchor)
            .bothControlsAreRetracted()
            .typeIs(SYMMETRIC);

        // the undo swaps in a backup anchor, so the old reference is stale
        History.undo("Retract Handles");
        AnchorPoint restored = subpath.getAnchor(0);
        assertThat(restored)
            .isNotSameAs(anchor)
            .hasCtrlOutAt(origCtrlOut.getX(), origCtrlOut.getY());
        assertThat(restored.ctrlOut).isNotRetracted();

        History.redo("Retract Handles");
        assertThat(subpath.getAnchor(0))
            .isSameAs(anchor)
            .bothControlsAreRetracted();
    }

    @Test
    @DisplayName("imTransform is relative to the saved reference points")
    void imTransformIsRelativeToSavedRefPoints() {
        Path path = Shapes.shapeToPath(new Rectangle(10, 10, 100, 100), view);
        SubPath subpath = path.getActiveSubpath();
        assertThat(subpath).firstAnchorIsAt(10, 10);

        // the reference point of the first anchor is (10, 10)
        subpath.saveImTransformRefPoints();

        subpath.imTransform(AffineTransform.getTranslateInstance(20, 10));
        assertThat(subpath.getAnchor(0))
            .isAt(30, 20)
            .isAtIm(30, 20);

        // Not cumulative: this transform is applied to the reference
        // point, and not to the result of the previous transform.
        subpath.imTransform(AffineTransform.getTranslateInstance(10, 20));
        assertThat(subpath.getAnchor(0))
            .isAt(20, 30)
            .isAtIm(20, 30);

        // the other anchors are transformed as well: (110, 10) + (10, 20)
        assertThat(subpath.getAnchor(1))
            .isAt(120, 30)
            .isAtIm(120, 30);
    }
}
