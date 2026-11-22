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

package pixelitor.filters.painters;

import org.jdesktop.swingx.VerticalLayout;
import pixelitor.Composition;
import pixelitor.filters.gui.*;
import pixelitor.gui.utils.*;
import pixelitor.layers.Filterable;
import pixelitor.layers.TextLayer;
import pixelitor.utils.FontNames;
import pixelitor.utils.Messages;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.function.Consumer;

import static java.awt.FlowLayout.LEFT;
import static javax.swing.BorderFactory.createTitledBorder;
import static pixelitor.filters.gui.TransparencyMode.MANUAL_ALPHA_ONLY;
import static pixelitor.gui.GUIText.CLOSE_DIALOG;

/**
 * Customization panel for the text filter and for text layers.
 */
public class TextSettingsPanel extends FilterGUI
    implements ParamAdjustmentListener, ActionListener, Consumer<TextSettings> {

    private static final int DEFAULT_TEXT_AREA_ROWS = 3;
    private static final int DEFAULT_TEXT_AREA_COLS = 20;
    private static final int DEFAULT_MAX_FONT_SIZE = 1000;

    private TextLayer textLayer; // null when used as a filter
    private FontInfo fontInfo;

    // stored here as long as the advanced dialog isn't created
    private double relLineHeight;
    private double scaleX;
    private double scaleY;
    private double shearX;
    private double shearY;

    private JTextArea textArea;
    private JComboBox<String> fontFamilyCB;
    private SliderSpinner fontSizeSlider;
    private AngleParam rotationParam;
    private JCheckBox boldCB;
    private JCheckBox italicCB;
    private ColorParam color;
    private EffectsPanel effectsPanel;
    private JComboBox<BoxAlignment> boxAlignmentCB;
    private JCheckBox watermarkCB;

    private JDialog advancedSettingsDialog;
    private AdvancedTextSettingsPanel advancedSettingsPanel;

    private boolean suppressGuiUpdates = false;
    private BoxAlignment lastBoxAlignment;

    // multiline/path alignment settings
    private boolean mlpAlignEnabled = true;
    private MlpAlignmentSelector mlpAlignmentSelector;
    private JLabel mlpAlignLabel;

    /**
     * Used for the text filter on images
     */
    public TextSettingsPanel(TextFilter textFilter, Filterable layer) {
        super(textFilter, layer);
        init(textFilter.getSettings(), layer.getComp());
        textFilter.setSettingsUiUpdater(this);
    }

    /**
     * Used for text layers
     */
    public TextSettingsPanel(TextLayer textLayer) {
        super(null, null);
        this.textLayer = textLayer;
        TextSettings settings = textLayer.getSettings();
        init(settings, textLayer.getComp());

        if (textArea.getText().equals(TextSettings.DEFAULT_TEXT)) {
            textArea.selectAll();
        }

        textLayer.setSettingsUiUpdater(this);
    }

    private void init(TextSettings settings, Composition comp) {
        createGUI(settings, comp);

        this.relLineHeight = settings.getRelLineHeight();
        this.scaleX = settings.getScaleX();
        this.scaleY = settings.getScaleY();
        this.shearX = settings.getShearX();
        this.shearY = settings.getShearY();
    }

    private void createGUI(TextSettings settings, Composition comp) {
        assert settings != null;
        setLayout(new VerticalLayout());

        add(createTextPanel(settings, comp));
        add(createFontPanel(settings));

        createEffectsPanel(settings);
        add(effectsPanel);

        add(createBottomPanel(settings));
    }

    private JPanel createTextPanel(TextSettings settings, Composition comp) {
        JPanel textPanel = new JPanel(new GridBagLayout());
        var gbh = new GridBagHelper(textPanel);

        createTextArea(settings);
        gbh.addLabelAndLastControl("Text:", textArea);

        color = new ColorParam("Color", settings.getColor(), MANUAL_ALPHA_ONLY);
        color.setAdjustmentListener(this);

        JPanel colorRotPanel = new JPanel(new BorderLayout(5, 0));
        JPanel colorPanel = new JPanel(new FlowLayout(LEFT, 0, 0));
        colorPanel.add(color.createGUI());
        colorPanel.add(new JLabel("     Rotation:"));
        colorRotPanel.add(colorPanel, BorderLayout.WEST);

        rotationParam = new AngleParam("", 0.0);
        rotationParam.setValue(settings.getRotation(), false);
        rotationParam.setAdjustmentListener(this);
        colorRotPanel.add(rotationParam.createGUI(), BorderLayout.CENTER);
        gbh.addLabelAndLastControl("Color:", colorRotPanel);

        JPanel alignPanel = new JPanel(new FlowLayout(LEFT));
        alignPanel.add(new JLabel("Box Alignment:"));

        boxAlignmentCB = new JComboBox<>(BoxAlignment.values());
        boxAlignmentCB.setName("alignmentCB");
        BoxAlignment alignment = settings.getAlignment();
        lastBoxAlignment = alignment;
        boxAlignmentCB.setSelectedItem(alignment);
        boxAlignmentCB.addActionListener(_ -> boxAlignmentChanged(comp));
        alignPanel.add(boxAlignmentCB);

        mlpAlignLabel = new JLabel("     Multiline/Path Alignment:");
        alignPanel.add(mlpAlignLabel);
        mlpAlignmentSelector = new MlpAlignmentSelector(settings.getMLPAlignment(), this);
        alignPanel.add(mlpAlignmentSelector);
        updateMlpAlignEnabled();

        gbh.addFullRow(alignPanel);

        return textPanel;
    }

    private void boxAlignmentChanged(Composition comp) {
        BoxAlignment selectedAlignment = getBoxAlignment();
        if (selectedAlignment == lastBoxAlignment) {
            return; // the programmatic revert below
        }

        if (selectedAlignment.isPath() && !comp.hasActivePath()) {
            String msg = "<html>There's no path in <b>\"" + comp.getName() + "\"</b>.<br>You can have text along a path after creating a path with the Pen Tool.";
            Messages.showError("No Path", msg, this);
            boxAlignmentCB.setSelectedItem(lastBoxAlignment);
            return;
        }

        lastBoxAlignment = selectedAlignment;
        updateMlpAlignEnabled();
        paramAdjusted();
    }

    private void createTextArea(TextSettings settings) {
        textArea = new JTextArea(settings.getText(), DEFAULT_TEXT_AREA_ROWS, DEFAULT_TEXT_AREA_COLS);
        textArea.setName("textArea");

        textArea.getDocument().addDocumentListener(
            new SimpleDocumentListener(_ -> textChanged()));
    }

    private void textChanged() {
        updateMlpAlignEnabled();
        paramAdjusted();
    }

    private void updateMlpAlignEnabled() {
        boolean mlpAlignEnabledNow = getBoxAlignment().isPath() || textArea.getText().contains("\n");
        if (mlpAlignEnabledNow != mlpAlignEnabled) {
            mlpAlignEnabled = mlpAlignEnabledNow;
            mlpAlignLabel.setEnabled(mlpAlignEnabled);
            mlpAlignmentSelector.setEnabled(mlpAlignEnabled);
        }
    }

    private JPanel createFontPanel(TextSettings settings) {
        JPanel fontPanel = new JPanel(new GridBagLayout());
        fontPanel.setBorder(createTitledBorder("Font"));

        var gbh = new GridBagHelper(fontPanel);

        int maxFontSize = DEFAULT_MAX_FONT_SIZE;
        Font font = settings.getFont();
        int defaultFontSize = font.getSize();
        if (maxFontSize < defaultFontSize) {
            // can get here if the canvas is downsized
            // after the text layer creation
            maxFontSize = defaultFontSize;
        }

        gbh.addLabel("Font Size:", 0, 0);

        RangeParam fontSizeParam = new RangeParam("", 1, defaultFontSize, maxFontSize);
        fontSizeSlider = SliderSpinner.from(fontSizeParam);
        fontSizeSlider.setName("fontSize");
        fontSizeParam.setAdjustmentListener(this);
        gbh.addLastControl(fontSizeSlider);

        gbh.addLabel("Font Type:", 0, 1);
        String[] availableFonts = FontNames.getAvailableFontNames();
        fontFamilyCB = new JComboBox<>(availableFonts);
        fontFamilyCB.setName("fontFamily");

        // it's important to use Font.getName(), and not Font.getFontName(),
        // otherwise it might not be in the combo box
        String fontName = font.getName();
        fontFamilyCB.setSelectedItem(fontName);

        fontFamilyCB.addActionListener(this);
        gbh.addLastControl(fontFamilyCB);

        boolean defaultBold = font.isBold();
        boolean defaultItalic = font.isItalic();
        fontInfo = new FontInfo(font);

        gbh.addLabel("Bold:", 0, 2);
        boldCB = createCheckBox("boldCB", gbh, defaultBold);

        gbh.addLabel("   Italic:", 2, 2);
        italicCB = createCheckBox("italicCB", gbh, defaultItalic);

        JButton showAdvancedSettingsButton = new JButton("Advanced...");
        showAdvancedSettingsButton.addActionListener(_ -> showAdvancedSettingsDialog());

        gbh.addLabel("      ", 4, 2);
        gbh.addControl(showAdvancedSettingsButton);

        return fontPanel;
    }

    private void showAdvancedSettingsDialog() {
        if (advancedSettingsDialog == null) {
            advancedSettingsPanel = new AdvancedTextSettingsPanel(
                this, fontInfo, relLineHeight, scaleX, scaleY, shearX, shearY);
            Window owner = SwingUtilities.getWindowAncestor(this);
            advancedSettingsDialog = new DialogBuilder()
                .owner(owner)
                .content(advancedSettingsPanel)
                .title("Advanced Text Settings")
                .noCancelButton()
                .okText(CLOSE_DIALOG)
                .build();
        }
        GUIUtils.showDialog(advancedSettingsDialog);
    }

    private JCheckBox createCheckBox(String name, GridBagHelper gbh, boolean selected) {
        JCheckBox cb = new JCheckBox("", selected);
        cb.setName(name);
        cb.addActionListener(this);
        gbh.addControl(cb);
        return cb;
    }

    private Font createFontFromUI() {
        String fontFamily = (String) fontFamilyCB.getSelectedItem();
        int size = fontSizeSlider.getValue();
        boolean bold = boldCB.isSelected();
        boolean italic = italicCB.isSelected();
        fontInfo = fontInfo.withBasic(fontFamily, size, bold, italic);

        if (advancedSettingsDialog != null) {
            fontInfo = advancedSettingsPanel.updateFontInfo(fontInfo);
        }

        return fontInfo.createFont();
    }

    private double getRelLineHeight() {
        if (advancedSettingsDialog != null) {
            return advancedSettingsPanel.getRelLineHeight();
        }
        return relLineHeight;
    }

    private double getScaleX() {
        if (advancedSettingsDialog != null) {
            return advancedSettingsPanel.getScaleX();
        }
        return scaleX;
    }

    private double getScaleY() {
        if (advancedSettingsDialog != null) {
            return advancedSettingsPanel.getScaleY();
        }
        return scaleY;
    }

    private double getShearX() {
        if (advancedSettingsDialog != null) {
            return advancedSettingsPanel.getShearX();
        }
        return shearX;
    }

    private double getShearY() {
        if (advancedSettingsDialog != null) {
            return advancedSettingsPanel.getShearY();
        }
        return shearY;
    }

    private void createEffectsPanel(TextSettings settings) {
        AreaEffects effects = settings.getEffects();
        effectsPanel = new EffectsPanel(effects);
        effectsPanel.setAdjustmentListener(this);
        effectsPanel.setBorder(createTitledBorder("Effects"));
    }

    private JPanel createBottomPanel(TextSettings settings) {
        JPanel p = new JPanel(new FlowLayout(LEFT, 5, 5));

        watermarkCB = new JCheckBox("Watermarking", settings.hasWatermark());
        watermarkCB.addActionListener(this);
        p.add(watermarkCB);

        return p;
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        paramAdjusted();
    }

    @Override
    public void paramAdjusted() {
        if (suppressGuiUpdates) {
            return;
        }

        applySettingsToTarget(createSettingsFromUI());
    }

    private TextSettings createSettingsFromUI() {
        AreaEffects effects = null;
        if (effectsPanel != null) {
            effects = effectsPanel.getEffects();
        }

        BoxAlignment alignment = getBoxAlignment();

        return new TextSettings(
            textArea.getText(),
            createFontFromUI(),
            color.getColor(),
            effects,
            alignment.getHorizontal(),
            alignment.getVertical(),
            mlpAlignmentSelector.getSelectedAlignment(),
            watermarkCB.isSelected(),
            rotationParam.getValueInRadians(),
            getRelLineHeight(),
            getScaleX(), getScaleY(),
            getShearX(), getShearY());
    }

    private BoxAlignment getBoxAlignment() {
        return (BoxAlignment) boxAlignmentCB.getSelectedItem();
    }

    private void applySettingsToTarget(TextSettings settings) {
        if (isUsingFilter()) {
            ((TextFilter) filter).setSettings(settings);
            startPreview(false);
        } else {
            assert textLayer != null;
            textLayer.applySettings(settings);
            textLayer.update();
        }
    }

    /**
     * Called when settings are loaded from outside the panel (e.g., presets).
     * Updates the GUI and also applies the settings to the layer or filter,
     * so callers must not apply them separately.
     */
    @Override
    public void accept(TextSettings settings) {
        try {
            suppressGuiUpdates = true;
            setUIFromSettings(settings);
        } finally {
            suppressGuiUpdates = false;
        }

        applySettingsToTarget(settings);
    }

    private void setUIFromSettings(TextSettings settings) {
        textArea.setText(settings.getText());
        color.setColor(settings.getColor(), false);
        rotationParam.setValue(settings.getRotation(), false);
        boxAlignmentCB.setSelectedItem(settings.getAlignment());
        mlpAlignmentSelector.setAlignment(settings.getMLPAlignment());
        updateMlpAlignEnabled();

        Font font = settings.getFont();
        fontSizeSlider.setValue(font.getSize());
        fontFamilyCB.setSelectedItem(font.getName());
        boldCB.setSelected(font.isBold());
        italicCB.setSelected(font.isItalic());

        // this stores the advanced settings
        fontInfo = new FontInfo(font);
        if (advancedSettingsPanel != null) {
            advancedSettingsPanel.setUIValues(
                fontInfo, settings.getRelLineHeight(),
                settings.getScaleX(), settings.getScaleY(),
                settings.getShearX(), settings.getShearY());
        } else {
            // if there is no advanced dialog, store the preset values for later
            relLineHeight = settings.getRelLineHeight();
            scaleX = settings.getScaleX();
            scaleY = settings.getScaleY();
            shearX = settings.getShearX();
            shearY = settings.getShearY();
        }

        effectsPanel.setEffects(settings.getEffects());
        watermarkCB.setSelected(settings.hasWatermark());
    }

    private boolean isUsingFilter() {
        return filter != null;
    }

    /**
     * Unregisters this panel from its layer or filter, so that
     * they don't keep the closed dialog alive.
     */
    @Override
    public void dispose() {
        super.dispose();
        if (isUsingFilter()) {
            ((TextFilter) filter).clearSettingsUiUpdater(this);
        } else if (textLayer != null) {
            textLayer.clearSettingsUiUpdater(this);
        }
    }
}
