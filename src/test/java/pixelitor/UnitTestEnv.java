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

import pixelitor.colors.FgBgColorSelector;
import pixelitor.colors.FgBgColors;
import pixelitor.gui.AppPanel;
import pixelitor.history.History;
import pixelitor.layers.Layer;
import pixelitor.layers.TestLayerUI;
import pixelitor.tools.Tools;
import pixelitor.tools.gui.ToolSettingsPanelContainer;
import pixelitor.utils.*;

import java.awt.Color;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class UnitTestEnv {

    public static void init() {
        init(false);
    }

    /**
     * Configures the application for unit testing.
     */
    public static void init(boolean checkHistory) {
        HistoryHelper.initHistoryChecker(checkHistory);
        clearViews();

        if (AppMode.isUnitTesting()) {
            return; // already in unit testing mode
        }
        AppMode.setUnitTestingMode();

        Utils.ensureAssertionsEnabled();
        FontNames.preloadUnitTestFontNames();

        Language.setActive(Language.ENGLISH);
        Messages.setHandler(new TestMessageHandler());

        // make sure that the active tool is not null
        Tools.setActiveTool(Tools.BRUSH);

        History.setUndoLevels(15);

        Layer.uiFactory = TestLayerUI::new;
        AppPanel.TOOL_SETTINGS.setComponent(mock(ToolSettingsPanelContainer.class));
        setupMockFgBgSelector();
    }

    // clear views set by previous tests
    private static void clearViews() {
        if (Texts.getResources() == null) {
            Texts.init(); // needed for the static initialization of Views
        }
        Views.clear();
    }

    private static void setupMockFgBgSelector() {
        var fgBgColorSelector = mock(FgBgColorSelector.class);
        when(fgBgColorSelector.getFgColor()).thenReturn(Color.BLACK);
        when(fgBgColorSelector.getBgColor()).thenReturn(Color.WHITE);
        FgBgColors.setSelector(fgBgColorSelector);
    }
}
