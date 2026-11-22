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

import org.mockito.stubbing.Answer;
import pixelitor.gui.CompositionReplacedContext;
import pixelitor.gui.View;
import pixelitor.history.History;
import pixelitor.layers.Layer;
import pixelitor.layers.MaskViewMode;
import pixelitor.layers.TestLayers;

import javax.swing.*;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static pixelitor.assertions.PixelitorAssertions.assertThat;
import static pixelitor.layers.MaskInitMethod.REVEAL_ALL;
import static pixelitor.layers.MaskViewMode.NORMAL;

/**
 * Static utility methods for creating compositions and mocked views for the unit tests.
 */
public class TestComps {
    // default dimensions for test compositions
    public static final int WIDTH = 20;
    public static final int HEIGHT = 10;

    /**
     * Creates a composition with a layer of the given class.
     */
    public static Composition createComp(String name, Class<? extends Layer> layerClass) {
        return createComp(name, layerClass, WIDTH, HEIGHT);
    }

    public static Composition createComp(String name, Class<? extends Layer> layerClass, int width, int height) {
        Composition comp = createEmptyComp(name, width, height, true);
        Layer layer = TestLayers.createLayer(layerClass, comp);
        comp.addLayerWithoutUI(layer);
        return comp;
    }

    public static Composition createEmptyComp(String name) {
        return createEmptyComp(name, WIDTH, HEIGHT, true);
    }

    private static Composition createEmptyComp(String name, int width, int height, boolean addMockView) {
        var comp = Composition.createEmpty(width, height, ImageMode.RGB);
        comp.setName(name);
        comp.initDebugName();

        if (addMockView) {
            createMockViewFor(comp);
        }

        return comp;
    }

    public static Composition createComp(String name, int numLayers, boolean addMasks) {
        return createComp(name, numLayers, addMasks, true);
    }

    public static Composition createComp(String name, int numLayers, boolean addMasks, boolean addMockView) {
        assert numLayers >= 1;

        var comp = createEmptyComp(name, WIDTH, HEIGHT, addMockView);

        for (int i = 0; i < numLayers; i++) {
            var layer = TestLayers.createEmptyImageLayer(comp, comp.generateNewLayerName());
            comp.addLayerWithoutUI(layer);
            if (addMasks) {
                layer.addMask(REVEAL_ALL);
                History.undoRedo("Add Layer Mask");
            }
            if (i == numLayers - 1) {
                NORMAL.activateOn(layer);
                assert layer == comp.getActiveLayer();
            }
            assert layer == comp.getLayer(i);
        }

        assertThat(comp)
            .hasNumLayers(numLayers)
            .invariantsAreOK();

        comp.setDirty(false);

        return comp;
    }

    public static View createMockViewFor(Composition comp) {
        assert !comp.isOpen() : "comp already has a view";

        View view = createMockViewWithoutComp();

        // the view should be able to return the *new* composition
        // after a replaceComp call, so it delegates to a per-view reference
        var shownComp = new AtomicReference<>(comp);
        when(view.getComp()).thenAnswer(_ -> shownComp.get());
        when(view.getCanvas()).thenAnswer(_ -> shownComp.get().getCanvas());

        Answer<Void> onReplaceComp = invocation -> {
            Composition newComp = invocation.getArgument(0);
            Composition oldComp = shownComp.get();
            assert newComp != null;
            assert newComp != oldComp;
            assert newComp.getView() == null; // mirrors View.setComp
            shownComp.set(newComp);
            newComp.setView(view);
            oldComp.dispose(); // mirrors View.replaceComp
            newComp.addLayersToUI(); // mirrors View.replaceComp

            MaskViewMode targetMode = invocation.getArguments().length == 3
                ? invocation.getArgument(1)
                : view.getMaskViewMode();
            if (newComp.getActiveLayer() != null) {
                view.setMaskViewMode(targetMode, newComp.getActiveLayer());
            }

            assert view.checkInvariants();
            return null;
        };

        doAnswer(onReplaceComp).when(view).replaceComp(any(Composition.class));
        doAnswer(onReplaceComp).when(view).replaceComp(
            any(Composition.class), any(MaskViewMode.class), any(CompositionReplacedContext.class));

        comp.setView(view);
        assert view.checkInvariants();

        // set it to active only after the comp is set, because
        // the active view should return non-null in view.getComp()
        Views.setActiveView(view, false);
        assert Views.getActiveComp() == comp;

        return view;
    }

    public static View createMockViewWithoutComp() {
        View view = mock(View.class);

        when(view.checkInvariants()).thenCallRealMethod();
        stubIdentityCoordinateSpace(view);
        stubMaskViewMode(view);

        doAnswer(invocation -> {
            List<Layer> layers = invocation.getArgument(0);
            layers.forEach(layer -> layer.forEachNestedLayer(Layer::createUI, false));
            return null;
        }).when(view).addAllLayerUIs(anyList());

        doAnswer(invocation -> {
            Layer layer = invocation.getArgument(0);
            layer.forEachNestedLayer(Layer::createUI, false);
            return null;
        }).when(view).addLayerUI(any(Layer.class), anyInt());

        when(view.getLocationOnScreen()).thenReturn(new Point(0, 0));

        Cursor cursor = Cursor.getDefaultCursor();
        when(view.getCursor()).thenReturn(cursor);

        JViewport parent = new JViewport();
        when(view.getParent()).thenReturn(parent);

        when(view.isMock()).thenReturn(true);

        return view;
    }

    private static void stubIdentityCoordinateSpace(View view) {
        when(view.getZoomScale()).thenReturn(1.0);
        when(view.getCanvasStartX()).thenReturn(0);
        when(view.getCanvasStartY()).thenReturn(0);

        when(view.getCanvasCoWidth()).thenAnswer(_ -> {
            var canvas = view.getCanvas();
            return canvas != null ? canvas.getWidth() : 0;
        });
        when(view.getCanvasCoHeight()).thenAnswer(_ -> {
            var canvas = view.getCanvas();
            return canvas != null ? canvas.getHeight() : 0;
        });
        when(view.getCanvasCoSize()).thenAnswer(_ ->
            new Dimension(view.getCanvasCoWidth(), view.getCanvasCoHeight()));
        when(view.getCanvasCoBounds()).thenAnswer(_ ->
            new Rectangle(0, 0, view.getCanvasCoWidth(), view.getCanvasCoHeight()));

        when(view.componentXToImageSpace(anyDouble())).then(returnsFirstArg());
        when(view.componentYToImageSpace(anyDouble())).then(returnsFirstArg());
        when(view.imageXToComponentSpace(anyDouble())).then(returnsFirstArg());
        when(view.imageYToComponentSpace(anyDouble())).then(returnsFirstArg());

        when(view.componentToImageSpace(any(Point2D.class))).then(returnsFirstArg());
        when(view.imageToComponentSpace(any(Point2D.class))).then(returnsFirstArg());
        when(view.componentToImageSpace(any(Rectangle2D.class))).then(returnsFirstArg());
        when(view.imageToComponentSpacePrecise(any(Rectangle2D.class))).then(returnsFirstArg());

        // can't just return the argument because this method returns
        // a Rectangle (a subclass) from a Rectangle2D (a superclass)
        when(view.imageToComponentSpace(any(Rectangle2D.class))).thenAnswer(invocation -> {
            Rectangle2D in = invocation.getArgument(0);
            return new Rectangle((int) in.getX(), (int) in.getY(), (int) in.getWidth(), (int) in.getHeight());
        });
    }

    private static void stubMaskViewMode(View view) {
        var maskViewMode = new AtomicReference<>(NORMAL);
        when(view.getMaskViewMode()).thenAnswer(_ -> maskViewMode.get());
        doAnswer(invocation -> {
            MaskViewMode mode = invocation.getArgument(0);
            Layer layer = invocation.getArgument(1);
            assert mode != null;
            assert layer.getComp() == view.getComp();
            assert layer.checkIsActive();
            assert mode.isApplicableTo(layer);

            maskViewMode.set(mode);
            layer.setEditingMask(mode.isEditingMask());
            return null;
        }).when(view).setMaskViewMode(any(MaskViewMode.class), any(Layer.class));
    }
}
