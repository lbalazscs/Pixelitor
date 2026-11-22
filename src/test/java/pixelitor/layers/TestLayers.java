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

import org.jdesktop.swingx.painter.AbstractLayoutPainter;
import pixelitor.Composition;
import pixelitor.TestComps;
import pixelitor.filters.Filter;
import pixelitor.filters.Invert;
import pixelitor.filters.painters.AreaEffects;
import pixelitor.filters.painters.TextSettings;
import pixelitor.gui.utils.MlpAlignmentSelector;
import pixelitor.tools.gradient.Gradient;
import pixelitor.tools.gradient.GradientColorType;
import pixelitor.tools.gradient.GradientType;
import pixelitor.tools.util.Drag;

import java.awt.Color;
import java.awt.Font;
import java.awt.MultipleGradientPaint;
import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Static utility methods for creating layers in unit tests.
 */
public class TestLayers {
    public static final String DEFAULT_LAYER_NAME = "layer 1";

    private static final Map<Class<? extends Layer>, BiFunction<Composition, String, ? extends Layer>>
        LAYER_FACTORIES = Map.of(
        ImageLayer.class, TestLayers::createEmptyImageLayer,
        TextLayer.class, TestLayers::createTextLayer,
        AdjustmentLayer.class, (c, n) -> createAdjustmentLayer(c, n, new Invert()),
        ColorFillLayer.class, (c, n) -> createColorFillLayer(c, Color.WHITE, n),
        GradientFillLayer.class, TestLayers::createGradientFillLayer,
        ShapesLayer.class, TestLayers::createEmptyShapesLayer,
        SmartObject.class, TestLayers::createSmartObject,
        SmartFilter.class, TestLayers::createSmartFilter,
        LayerGroup.class, TestLayers::createLayerGroup);

    public static Layer createLayer(Class<? extends Layer> layerClass, Composition comp) {
        var factory = LAYER_FACTORIES.get(layerClass);
        if (factory == null) {
            throw new IllegalArgumentException("no test factory for " + layerClass.getSimpleName());
        }
        Layer layer = factory.apply(comp, DEFAULT_LAYER_NAME);

        assert layerClass.isInstance(layer);
        assert layer.getComp() == comp;
        assert layer.hasUI();

        return layer;
    }

    public static ImageLayer createEmptyImageLayer(Composition comp, String name) {
        return withUI(ImageLayer.createEmpty(comp, name));
    }

    public static ImageLayer createImageLayer(Composition comp, BufferedImage img, String name) {
        return withUI(new ImageLayer(comp, img, name));
    }

    public static TextLayer createTextLayer(Composition comp, String name) {
        // ensure that the font is not too big for the tiny test layer
        Font font = new Font(Font.SANS_SERIF, Font.PLAIN, 10);
        TextSettings settings = new TextSettings(
            "test", font, Color.WHITE, new AreaEffects(),
            AbstractLayoutPainter.HorizontalAlignment.CENTER, AbstractLayoutPainter.VerticalAlignment.CENTER,
            MlpAlignmentSelector.LEFT, false, 0, 1, 1, 1, 0, 0);

        return withUI(new TextLayer(comp, name, settings));
    }

    public static AdjustmentLayer createAdjustmentLayer(Composition comp, String name, Filter filter) {
        return withUI(new AdjustmentLayer(comp, name, filter));
    }

    private static SmartObject createSmartObject(Composition comp, String name) {
        // like in the app, the content comp is not open in its own view
        Composition content = TestComps.createComp(comp.getName() + " Content", 1, false, false);
        SmartObject so = new SmartObject(comp, content);
        so.setName(name, false);
        so.createUI();
        return so;
    }

    public static ColorFillLayer createColorFillLayer(Composition comp, Color color, String name) {
        return withUI(new ColorFillLayer(comp, name, color));
    }

    private static GradientFillLayer createGradientFillLayer(Composition comp, String name) {
        GradientFillLayer layer = new GradientFillLayer(comp, name);
        layer.setGradient(createGradient(), false);
        layer.createUI();
        return layer;
    }

    private static Gradient createGradient() {
        return new Gradient(new Drag(0, 0, 1, 1), GradientType.LINEAR, MultipleGradientPaint.CycleMethod.NO_CYCLE, GradientColorType.FG_TO_BG, false, BlendingMode.NORMAL, 1.0f);
    }

    private static LayerGroup createLayerGroup(Composition comp, String name) {
        return withUI(new LayerGroup(comp, name));
    }

    private static SmartFilter createSmartFilter(Composition comp, String name) {
        SmartObject so = createSmartObject(comp, "smart object");
        SmartFilter smartFilter = new SmartFilter(new Invert(), comp, so);
        so.addSmartFilter(smartFilter, false, false);
        smartFilter.setName(name, false);
        return withUI(smartFilter);
    }

    public static ShapesLayer createEmptyShapesLayer(Composition comp, String name) {
        return withUI(new ShapesLayer(comp, name));
    }

    private static <L extends Layer> L withUI(L layer) {
        layer.createUI();
        return layer;
    }
}
