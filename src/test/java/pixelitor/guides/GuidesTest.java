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


package pixelitor.guides;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pixelitor.Composition;
import pixelitor.HistoryHelper;
import pixelitor.TestComps;
import pixelitor.UnitTestEnv;
import pixelitor.compactions.FlipDirection;
import pixelitor.compactions.Outsets;
import pixelitor.compactions.QuadrantAngle;
import pixelitor.gui.View;
import pixelitor.history.History;

import java.awt.Rectangle;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static pixelitor.assertions.PixelitorAssertions.assertThat;

@DisplayName("Guides tests")
@TestMethodOrder(MethodOrderer.Random.class)
class GuidesTest {
    private Guides guides;
    private View view;
    private Composition comp;

    @BeforeAll
    static void beforeAllTests() {
        UnitTestEnv.init(true);
    }

    @BeforeEach
    void beforeEachTest() {
        comp = TestComps.createComp("GuidesTest", 1, false);
        assertTrue(comp.getCanvas().hasImSize(20, 10),
            "enlarge/crop calculations assume a 20x10 canvas");
        guides = new Guides();
        view = comp.getView();
        History.clear();
    }

    @AfterEach
    void afterEachTest() {
        HistoryHelper.verifyAndClearHistory();
    }

    @Test
    @DisplayName("add horizontal lines")
    void addHorizontal() {
        guides.addHorizontal(0.25);
        guides.addHorizontal(0.75);

        assertThat(guides).hasOnlyHorizontals(0.25, 0.75);
    }

    @Test
    @DisplayName("add vertical lines")
    void addVertical() {
        guides.addVertical(0.33);
        guides.addVertical(0.66);

        assertThat(guides).hasOnlyVerticals(0.33, 0.66);
    }

    @Test
    @DisplayName("add grid")
    void addGrid() {
        guides.addGrid(2, 4);

        assertThat(guides)
            .hasHorizontals(0.5)
            .hasVerticals(0.25, 0.5, 0.75);
    }

    @Test
    @DisplayName("add 1x1 grid adds no lines")
    void addGridSingleDivision() {
        guides.addGrid(1, 1);

        assertThat(guides).isEmpty();
    }

    @ParameterizedTest(name = "flip {0}")
    @CsvSource({
        "HORIZONTAL, 0.4, 0.75",
        "VERTICAL,   0.6, 0.25"
    })
    @DisplayName("flip")
    void copyFlipped(FlipDirection direction, double expectedHor, double expectedVer) {
        guides.addHorizontal(0.4);
        guides.addVertical(0.25);

        Guides flipped = guides.copyFlipped(direction, view);

        assertThat(flipped)
            .hasHorizontals(expectedHor)
            .hasVerticals(expectedVer);
    }

    @ParameterizedTest(name = "rotate {0}")
    @CsvSource({
        // 90°:  h -> 1 - h (ver), v -> v (hor)
        "ANGLE_90,  0.4, 0.8",
        // 180°: h -> 1 - h (hor), v -> 1 - v (ver)
        "ANGLE_180, 0.8, 0.6",
        // 270°: h -> h (ver),     v -> 1 - v (hor)
        "ANGLE_270, 0.6, 0.2"
    })
    @DisplayName("rotate")
    void copyRotated(QuadrantAngle angle, double expectedHor, double expectedVer) {
        guides.addHorizontal(0.2);
        guides.addVertical(0.4);

        Guides rotated = guides.copyRotated(angle, view);

        assertThat(rotated)
            .hasHorizontals(expectedHor)
            .hasVerticals(expectedVer);
    }

    @Test
    @DisplayName("copy")
    void copy() {
        guides.addHorizontal(0.2);
        guides.addVertical(0.4);

        Guides copied = guides.copy(view);
        // modifying either instance after copying must not affect the other
        guides.addHorizontal(0.8);
        copied.addVertical(0.9);

        assertThat(copied)
            .isNotSameAs(guides)
            .hasHorizontals(0.2)
            .hasVerticals(0.4, 0.9);
        assertThat(guides)
            .hasHorizontals(0.2, 0.8)
            .hasVerticals(0.4);
    }

    @Test
    @DisplayName("copy with null view")
    void copyWithNullView() {
        guides.addHorizontal(0.3);
        guides.addVertical(0.7);

        Guides copied = guides.copy(null);

        assertThat(copied)
            .isNotSameAs(guides)
            .hasHorizontals(0.3)
            .hasVerticals(0.7);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "asymmetric,        3, 12, 7, 8, 0.25, 0.325",
        "horizontally only, 0, 20, 0, 0, 0.2,  0.125",
        "vertically only,   5,  0, 5, 0, 0.35, 0.25",
        "zero outsets,      0,  0, 0, 0, 0.2,  0.25"
    })
    @DisplayName("enlarge canvas")
    void copyEnlarged(String caseName, int top, int right, int bottom, int left,
                      double expectedHor, double expectedVer) {
        guides.addHorizontal(0.2); // y = 2 in 10px height
        guides.addVertical(0.25);  // x = 5 in 20px width

        var enlargement = new Outsets(top, right, bottom, left);
        Guides enlarged = guides.copyEnlarged(enlargement, view, comp.getCanvas());

        assertThat(enlarged)
            .hasHorizontals(expectedHor)
            .hasVerticals(expectedVer);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "general crop,        2, 1, 10,  5, 0.6, 0.8",
        "guide on crop edge, 10, 4, 10,  6, 0.0, 0.0",
        "vertically only,     0, 2, 20,  5, 0.4, 0.5",
        "full canvas,         0, 0, 20, 10, 0.4, 0.5"
    })
    @DisplayName("crop canvas")
    void copyCropped(String caseName, int x, int y, int width, int height,
                     double expectedHor, double expectedVer) {
        guides.addHorizontal(0.4); // y = 4 in 10px height
        guides.addVertical(0.5);   // x = 10 in 20px width

        var cropRect = new Rectangle(x, y, width, height);
        Guides cropped = guides.copyCropped(cropRect, view, comp.getCanvas());

        assertThat(cropped)
            .hasHorizontals(expectedHor)
            .hasVerticals(expectedVer);
    }

    @Test
    @DisplayName("builder preview and reset")
    void builderPreviewAndReset() {
        guides.addHorizontal(0.2);
        comp.setGuides(guides);

        var builder = new Guides.Builder(view, false);
        builder.build(true, g -> g.addVertical(0.5));

        assertThat(comp.getGuides())
            .isNotSameAs(guides)
            .hasHorizontals(0.2)
            .hasVerticals(0.5);
        assertThat(guides).hasOnlyHorizontals(0.2);
        HistoryHelper.assertNoEditWasAdded();

        builder.resetOrigGuides();

        assertThat(comp.getGuides())
            .isSameAs(guides)
            .hasOnlyHorizontals(0.2);
        HistoryHelper.assertNoEditWasAdded();
    }

    @Test
    @DisplayName("builder reset restores null when no original guides existed")
    void builderResetWhenNoOrigGuides() {
        var builder = new Guides.Builder(view, false);
        builder.build(true, g -> g.addHorizontal(0.5));

        assertThat(comp.getGuides()).hasOnlyHorizontals(0.5);
        HistoryHelper.assertNoEditWasAdded();

        builder.resetOrigGuides();

        assertThat(comp.getGuides()).isNull();
        HistoryHelper.assertNoEditWasAdded();
    }

    @Test
    @DisplayName("builder commit creates guides with undo/redo")
    void builderCommitCreateGuides() {
        var builder = new Guides.Builder(view, false);
        builder.build(false, g -> {
            g.addHorizontal(0.3);
            g.addVertical(0.7);
        });

        HistoryHelper.verifyUndoRedo(
            "Create Guides",
            () -> assertThat(comp.getGuides()).isNull(),
            () -> assertThat(comp.getGuides())
                .hasHorizontals(0.3)
                .hasVerticals(0.7)
        );
    }

    @Test
    @DisplayName("builder commit keeps existing guides when clearByDefault is false")
    void builderCommitKeepExisting() {
        guides.addHorizontal(0.2);
        comp.setGuides(guides);

        var builder = new Guides.Builder(view, false);
        builder.build(false, g -> g.addVertical(0.5));

        HistoryHelper.verifyUndoRedo(
            "Change Guides",
            () -> assertThat(comp.getGuides())
                .isSameAs(guides)
                .hasOnlyHorizontals(0.2),
            () -> assertThat(comp.getGuides())
                .isNotSameAs(guides)
                .hasHorizontals(0.2)
                .hasVerticals(0.5)
        );
    }

    @Test
    @DisplayName("builder commit clears existing guides when clearByDefault is true")
    void builderCommitClearExisting() {
        guides.addHorizontal(0.2);
        comp.setGuides(guides);

        var builder = new Guides.Builder(view, true);
        builder.build(false, g -> g.addVertical(0.5));

        HistoryHelper.verifyUndoRedo(
            "Change Guides",
            () -> assertThat(comp.getGuides())
                .isSameAs(guides)
                .hasOnlyHorizontals(0.2),
            () -> assertThat(comp.getGuides())
                .isNotSameAs(guides)
                .hasOnlyVerticals(0.5)
        );
    }
}
