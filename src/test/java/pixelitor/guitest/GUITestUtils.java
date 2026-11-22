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

import org.assertj.swing.core.GenericTypeMatcher;
import org.assertj.swing.core.matcher.JButtonMatcher;
import org.assertj.swing.fixture.*;
import org.assertj.swing.timing.Condition;
import org.assertj.swing.timing.Pause;
import org.assertj.swing.timing.Timeout;
import pixelitor.utils.Rnd;

import javax.swing.*;
import java.awt.Component;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import static java.util.concurrent.TimeUnit.SECONDS;

/**
 * Static utility methods related to AssertJ-Swing
 */
public class GUITestUtils {
    private GUITestUtils() {
        // should not be instantiated
    }

    /**
     * Creates a component matcher from a predicate. The description
     * is used in the messages of failed lookups.
     */
    static <T extends Component> GenericTypeMatcher<T> matching(Class<T> type,
                                                                String description,
                                                                Predicate<? super T> condition) {
        return new GenericTypeMatcher<>(type) {
            @Override
            protected boolean isMatching(T component) {
                return condition.test(component);
            }

            @Override
            public String toString() {
                return description;
            }
        };
    }

    public static JButtonFixture findButtonByText(ComponentContainerFixture container, String text) {
        var matcher = JButtonMatcher.withText(text).andShowing();
        return container.button(matcher);
    }

    static JMenuItemFixture findPopupMenuItemByText(JPopupMenuFixture popupMenu,
                                                    String text,
                                                    boolean onlyIfVisible) {
        return popupMenu.menuItem(matching(JMenuItem.class,
            "popup menu item with text = " + text,
            menuItem -> (!onlyIfVisible || menuItem.isShowing())
                && text.equals(Objects.toString(menuItem.getText(), ""))));
    }

    static JButtonFixture findButtonByActionName(ComponentContainerFixture container,
                                                 String actionName) {
        return container.button(matching(JButton.class,
            "button with action name = " + actionName,
            button -> button.isShowing() && hasActionName(button, actionName)));
    }

    private static boolean hasActionName(JButton button, String actionName) {
        Action action = button.getAction();
        return action != null && actionName.equals(action.getValue(Action.NAME));
    }

    static JButtonFixture findButtonByToolTip(ComponentContainerFixture container,
                                              String toolTip) {
        return container.button(matching(JButton.class,
            "button with tooltip = " + toolTip,
            button -> button.isShowing()
                && toolTip.equals(Objects.toString(button.getToolTipText(), ""))));
    }

    static void slideRandomly(JSliderFixture slider) {
        JSlider target = slider.target();
        int min = target.getMinimum();
        int max = target.getMaximum();
        slider.slideTo(Rnd.intInRange(min, max));
    }

    public static boolean changeSelection(JComboBoxFixture combo, String newValue) {
        String prevValue = combo.selectedItem();
        if (!newValue.equals(prevValue)) {
            combo.selectItem(newValue);
            return true;
        }
        return false;
    }

    static void chooseRandomly(JComboBoxFixture combo) {
        String newValue = Rnd.chooseFrom(combo.contents());
        combo.selectItem(newValue);
    }

    public static boolean checkRandomly(JCheckBoxFixture checkBox) {
        boolean wasChecked = checkBox.target().isSelected();
        boolean willBeChecked = Rnd.nextBoolean();
        checkBox.check(willBeChecked);
        return wasChecked != willBeChecked;
    }

    static void clickRandomly(double p, JButtonFixture button) {
        Rnd.runWithProbability(button::click, p);
    }

    /**
     * Polls the condition until it becomes true, and fails with a
     * WaitTimedOutError if that doesn't happen within the timeout.
     * The condition runs on the calling (test) thread, so it must
     * use {@link EDT} to access any GUI state.
     */
    public static void waitUntil(String description, int timeoutSeconds, BooleanSupplier condition) {
        Pause.pause(new Condition(description) {
            @Override
            public boolean test() {
                return condition.getAsBoolean();
            }
        }, Timeout.timeout(timeoutSeconds, SECONDS));
    }
}
