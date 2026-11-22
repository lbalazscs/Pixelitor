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

package pixelitor.tools.selection;

import pixelitor.Composition;
import pixelitor.Invariants;
import pixelitor.filters.gui.RangeParam;
import pixelitor.filters.gui.UserPreset;
import pixelitor.gui.utils.SliderSpinner;
import pixelitor.selection.SelectionType;
import pixelitor.tools.ToolIcons;
import pixelitor.tools.Tools;
import pixelitor.tools.util.OverlayType;
import pixelitor.tools.util.PMouseEvent;
import pixelitor.utils.Cursors;
import pixelitor.utils.FloodFill;
import pixelitor.utils.ImageUtils;
import pixelitor.utils.Messages;

import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.ResourceBundle;
import java.util.function.Consumer;

import static pixelitor.gui.utils.SliderSpinner.LabelPosition.WEST;

/**
 * A tool that creates selections based on color similarity by clicking.
 */
public class MagicWandSelectionTool extends AbstractSelectionTool {
    private static final String PRESET_KEY_TOLERANCE = "Tolerance";
    private static final int DEFAULT_TOLERANCE = 20;

    // direction bitmask constants
    private static final int DIR_RIGHT = 1;
    private static final int DIR_DOWN = 1 << 1;
    private static final int DIR_LEFT = 1 << 2;
    private static final int DIR_UP = 1 << 3;

    private final RangeParam toleranceParam = new RangeParam("Tolerance", 0, DEFAULT_TOLERANCE, 255);
    private final SliderSpinner toleranceSlider = new SliderSpinner(toleranceParam, WEST, false);

    public MagicWandSelectionTool() {
        super("Magic Wand Selection", 'W',
            "<b>click</b> on the area you want to select. " +
                "<b>right-click</b> to cancel the selection.",
            Cursors.DEFAULT, false);
        repositionOnSpace = false;
        pixelSnapping = false;
    }

    @Override
    public void initSettingsPanel(ResourceBundle resources) {
        super.initSettingsPanel(resources);

        settingsPanel.add(toleranceSlider);
    }

    @Override
    protected void dragStarted(PMouseEvent e) {
        // ignored, magic wand is click-based
    }

    @Override
    protected void ongoingDrag(PMouseEvent e) {
        // ignored, magic wand is click-based
    }

    @Override
    protected void dragFinished(PMouseEvent e) {
        // ignored, magic wand is click-based
    }

    @Override
    public void mouseClicked(PMouseEvent e) {
        Composition comp = e.getComp();

        if (e.isRight()) {
            // right-click always deselects
            cancelAndDeselect(comp);
            return;
        }
        if (e.getClickCount() != 1) {
            return; // ignore the later clicks of a multi-click
        }

        initSession(e, SelectionType.MAGIC_WAND);
        try {
            // calculate the selection shape based on the click event
            selectionSession.updateFromEvent(e);
            // combine the new shape with any existing selection
            selectionSession.commit();
        } catch (Exception ex) {
            // the finally block restores the state from before the click
            Messages.showException(ex);
        } finally {
            // clean up the session and combinator
            discardSelectionSession();
        }

        assert !comp.getSelectionState().hasDraftSelection();
        assert Invariants.selectionShapeIsNotEmpty(comp.getSelection()) : "selection is empty";
        assert Invariants.selectionIsInsideCanvas(comp) : "selection is outside";
    }

    @Override
    protected OverlayType getOverlayType() {
        // no overlay needed for a click-based tool
        return OverlayType.NONE;
    }

    public int getTolerance() {
        return toleranceParam.getValue();
    }

    @Override
    public void saveStateTo(UserPreset preset) {
        super.saveStateTo(preset);

        preset.putInt(PRESET_KEY_TOLERANCE, getTolerance());
    }

    @Override
    public void loadUserPreset(UserPreset preset) {
        super.loadUserPreset(preset);

        toleranceParam.setValue(preset.getInt(PRESET_KEY_TOLERANCE, DEFAULT_TOLERANCE));
    }

    /**
     * Creates a selection shape based on color similarity using a flood-fill algorithm.
     */
    public static Path2D createSelectionShape(PMouseEvent e) {
        // this implementation is based on the algorithm described at
        // https://losingfight.com/blog/2007/08/28/how-to-implement-a-magic-wand-tool/
        Composition comp = e.getComp();
        // the magic wand operates on the canvas-sized composite image
        BufferedImage image = comp.getCompositeImage();

        int width = image.getWidth();
        int height = image.getHeight();

        int seedX = (int) Math.floor(e.getImX());
        int seedY = (int) Math.floor(e.getImY());

        // return an empty shape if the click is outside the canvas bounds
        if (seedX < 0 || seedX >= width || seedY < 0 || seedY >= height) {
            return new Path2D.Double();
        }

        int[] pixels = ImageUtils.getPixels(image);
        int tolerance = Tools.MAGIC_WAND.getTolerance();

        // select pixels using flood-fill
        boolean[] mask = new boolean[width * height];
        FloodFill.floodFill(pixels, width, height, seedX, seedY, tolerance,
            // mark the pixels in the segment as true in the mask
            (segY, segX1, segX2) -> {
                int offset = segY * width;
                for (int i = segX1; i <= segX2; i++) {
                    mask[offset + i] = true;
                }
            });

        return convertMaskToPath(mask, width, height);
    }

    /**
     * Converts a boolean pixel mask into a vector path that outlines the selected areas.
     */
    private static Path2D convertMaskToPath(boolean[] mask, int width, int height) {
        // Each pixel-grid vertex has at most one outgoing directed edge per cardinal direction.
        // Edges are oriented clockwise around selected pixels (keeping the selected pixel on the right),
        // which makes outer boundaries clockwise and inner holes counter-clockwise for WIND_NON_ZERO.
        int stride = width + 1;
        byte[] outgoing = new byte[stride * (height + 1)];

        // phase 1: record all directed boundary edges
        for (int y = 0; y < height; y++) {
            int rowOffset = y * width;
            for (int x = 0; x < width; x++) {
                if (mask[rowOffset + x]) {
                    // top edge: (x, y) -> (x + 1, y)
                    if (y == 0 || !mask[rowOffset - width + x]) {
                        outgoing[y * stride + x] |= DIR_RIGHT;
                    }
                    // right edge: (x + 1, y) -> (x + 1, y + 1)
                    if (x == width - 1 || !mask[rowOffset + x + 1]) {
                        outgoing[y * stride + x + 1] |= DIR_DOWN;
                    }
                    // bottom edge: (x + 1, y + 1) -> (x, y + 1)
                    if (y == height - 1 || !mask[rowOffset + width + x]) {
                        outgoing[(y + 1) * stride + x + 1] |= DIR_LEFT;
                    }
                    // left edge: (x, y + 1) -> (x, y)
                    if (x == 0 || !mask[rowOffset + x - 1]) {
                        outgoing[(y + 1) * stride + x] |= DIR_UP;
                    }
                }
            }
        }

        // phase 2: trace closed contours, skipping collinear intermediate vertices
        Path2D path = new Path2D.Double();
        for (int startY = 0; startY <= height; startY++) {
            for (int startX = 0; startX <= width; startX++) {
                int startIdx = startY * stride + startX;
                int startEdges = outgoing[startIdx];
                if (startEdges == 0) {
                    continue;
                }

                // In row-major order, any remaining start vertex has a single outgoing edge
                // (either RIGHT for an outer contour or DOWN for a hole) and is a 90-degree corner.
                assert startEdges == DIR_RIGHT || startEdges == DIR_DOWN;
                outgoing[startIdx] = 0;

                path.moveTo(startX, startY);
                int prevDir = startEdges;
                int x = startX + stepX(prevDir);
                int y = startY + stepY(prevDir);

                while (x != startX || y != startY) {
                    int idx = y * stride + x;
                    int avail = outgoing[idx];
                    assert avail != 0;

                    int nextDir;
                    if ((avail & (avail - 1)) == 0) {
                        // common case: single outgoing edge
                        nextDir = avail;
                    } else {
                        // diagonal checkerboard vertex (2 outgoing edges): turn left to keep
                        // unselected holes separated from each other and from the outer boundary
                        nextDir = turnLeft(prevDir);
                        assert (avail & nextDir) != 0;
                    }

                    outgoing[idx] &= ~nextDir;
                    if (nextDir != prevDir) {
                        path.lineTo(x, y);
                        prevDir = nextDir;
                    }
                    x += stepX(nextDir);
                    y += stepY(nextDir);
                }

                path.closePath();
            }
        }
        return path;
    }

    private static int stepX(int dir) {
        return switch (dir) {
            case DIR_RIGHT -> 1;
            case DIR_LEFT -> -1;
            default -> 0;
        };
    }

    private static int stepY(int dir) {
        return switch (dir) {
            case DIR_DOWN -> 1;
            case DIR_UP -> -1;
            default -> 0;
        };
    }

    private static int turnLeft(int dir) {
        return switch (dir) {
            case DIR_RIGHT -> DIR_UP;
            case DIR_UP -> DIR_LEFT;
            case DIR_LEFT -> DIR_DOWN;
            case DIR_DOWN -> DIR_RIGHT;
            default -> throw new IllegalArgumentException("dir = " + dir);
        };
    }

    @Override
    public Consumer<Graphics2D> createIconPainter() {
        return ToolIcons::paintMagicWandSelectionIcon;
    }

    @Override
    public boolean checkInvariants() {
        super.checkInvariants();

        if (selectionSession != null) {
            throw new AssertionError("selectionSession must be null outside of mouseClicked");
        }

        return true;
    }
}
