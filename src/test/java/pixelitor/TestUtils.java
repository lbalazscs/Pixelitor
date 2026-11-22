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

package pixelitor;

import org.junit.jupiter.params.provider.Arguments;
import pixelitor.compactions.Resize;
import pixelitor.history.History;
import pixelitor.tools.Tool;
import pixelitor.tools.gui.ToolSettingsPanel;
import pixelitor.tools.move.MoveMode;
import pixelitor.utils.ImageUtils;

import javax.swing.*;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.ResourceBundle;
import java.util.stream.Stream;

import static pixelitor.colors.Colors.toPackedArgb;

/**
 * Static utility methods for the unit tests.
 */
public class TestUtils {
    private TestUtils() {
    }

    public static BufferedImage createImage() {
        return new BufferedImage(TestComps.WIDTH, TestComps.HEIGHT, BufferedImage.TYPE_INT_ARGB);
    }

    public static Graphics2D createGraphics() {
        return createImage().createGraphics();
    }

    public static void move(Composition comp, int relX, int relY,
                            boolean makeDuplicateLayer) {
        MoveMode.MOVE_LAYER_ONLY.prepareMovement(comp, makeDuplicateLayer);
        MoveMode.MOVE_LAYER_ONLY.moveActiveContent(comp, relX, relY);
        MoveMode.MOVE_LAYER_ONLY.finalizeMovement(comp);

        History.undoRedo("Move Layer");
    }

    public static Composition resize(Composition comp, int targetWidth, int targetHeight) {
        assert comp.isOpen();
        return new Resize(targetWidth, targetHeight).process(comp).join();
    }

    public static void initToolSettings(Tool tool, ResourceBundle resources) throws InvocationTargetException, InterruptedException {
        if (!tool.hasSettingsPanel()) {
            tool.setSettingsPanel(new ToolSettingsPanel());
            SwingUtilities.invokeAndWait(() -> tool.initSettingsPanel(resources));
        }
    }

    public static BufferedImage create1x1Image(Color c) {
        return create1x1Image(c.getAlpha(), c.getRed(), c.getGreen(), c.getBlue());
    }

    public static BufferedImage create1x1Image(int a, int r, int g, int b) {
        BufferedImage img = ImageUtils.createSysCompatibleImage(1, 1);
        img.setRGB(0, 0, toPackedArgb(a, r, g, b));
        return img;
    }

    /**
     * Generates a stream of {@link Arguments} for every possible
     * combination of elements from the given lists.
     */
    public static Stream<Arguments> combinations(List<?>... lists) {
        Stream<List<Object>> product = Stream.of(List.of());
        for (List<?> list : lists) {
            product = product.flatMap(prefix -> list.stream().map(e -> {
                var extended = new ArrayList<>(prefix);
                extended.add(e);
                return extended;
            }));
        }
        return product.map(args -> Arguments.of(args.toArray()));
    }
}
