package dev.mckafei.obf;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSeparator;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import javax.swing.TransferHandler;
import javax.swing.filechooser.FileNameExtensionFilter;

final class ObfuscatorGui extends JFrame {
    private final JTextField inputField = new JTextField();
    private final JTextField outputField = new JTextField();
    private final JTextField mappingField = new JTextField();
    private final DefaultListModel<String> auxiliaryJarsModel = new DefaultListModel<>();
    private final JList<String> auxiliaryJarsList = new JList<>(auxiliaryJarsModel);
    private final JTextField seedField = new JTextField("1337");
    private final JComboBox<NameMode> nameModeBox = new JComboBox<>(NameMode.values());
    private final JComboBox<ObfuscationProfile> profileBox = new JComboBox<>(ObfuscationProfile.values());
    private final JComboBox<ContractVerificationMode> contractVerificationBox =
            new JComboBox<>(ContractVerificationMode.values());
    private final JCheckBox renamePackagesBox = new JCheckBox("混淆包名", true);
    private final JCheckBox renameClassesBox = new JCheckBox("混淆类名", true);
    private final JCheckBox renameMembersBox = new JCheckBox("混淆字段和方法", true);
    private final JCheckBox encryptStringsBox = new JCheckBox("加密字符串", true);
    private final JCheckBox stripDebugBox = new JCheckBox("移除调试信息", true);
    private final JCheckBox conservativeMixinBox = new JCheckBox("Mixin保守规则", false);
    private final JCheckBox conservativeExternalBox = new JCheckBox("外部保守规则", false);
    private final JTextField rulePresetField = new JTextField();
    private final JTextArea packagePrefixRulesArea = new JTextArea(3, 20);
    private final JTextArea keepRulesArea = new JTextArea(5, 20);
    private final JTextArea logArea = new JTextArea(10, 40);
    private final JButton runButton = new JButton("开始混淆");

    private ObfuscatorGui() {
        super(BuildInfo.displayName() + " 混淆器");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(760, 560));
        setLocationByPlatform(true);
        setContentPane(createContent());
        wireEvents();
    }

    static void launch() {
        launch(List.of());
    }

    static void launch(List<Path> initialFiles) {
        if (GraphicsEnvironment.isHeadless()) {
            throw new IllegalStateException("当前环境没有可用的图形界面。");
        }
        List<Path> files = List.copyOf(initialFiles);

        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
                // Swing's cross-platform look and feel is acceptable as a fallback.
            }
            ObfuscatorGui gui = new ObfuscatorGui();
            gui.pack();
            if (!files.isEmpty()) {
                gui.handleDroppedPaths(files, DropTarget.AUTO);
            }
            gui.setVisible(true);
        });
    }

    private JPanel createContent() {
        JPanel root = new JPanel(new BorderLayout(12, 12));
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));

        JPanel header = new JPanel(new BorderLayout(12, 0));
        JLabel title = new JLabel(BuildInfo.displayName() + " 混淆器");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 20f));
        header.add(title, BorderLayout.WEST);
        JLabel slogan = new JLabel("手持两把锟斤拷，口中疾呼烫烫烫");
        slogan.setHorizontalAlignment(JLabel.RIGHT);
        slogan.setFont(slogan.getFont().deriveFont(Font.PLAIN, 14f));
        header.add(slogan, BorderLayout.EAST);
        root.add(header, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));
        root.add(form, BorderLayout.CENTER);

        int row = 0;
        addPathRow(form, row++, "输入 JAR", inputField, "选择...", this::chooseInputJar);
        addAuxiliaryJarRow(form, row++);
        addPathRow(form, row++, "输出 JAR", outputField, "选择...", this::chooseOutputJar);
        addPathRow(form, row++, "映射文件", mappingField, "选择...", this::chooseMappingFile);
        addSeparator(form, row++);
        addSeedAndModeRow(form, row++);
        addCheckboxRows(form, row++);
        addPackagePrefixRules(form, row++);
        addKeepRules(form, row++);
        addRulePresetRow(form, row++);
        addLogArea(form, row);

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        JButton clearButton = new JButton("清空日志");
        clearButton.addActionListener(e -> logArea.setText(""));
        footer.add(clearButton);
        footer.add(runButton);
        root.add(footer, BorderLayout.SOUTH);

        logArea.setEditable(false);
        logArea.setLineWrap(true);
        logArea.setWrapStyleWord(true);
        logArea.setBackground(new Color(250, 250, 250));
        packagePrefixRulesArea.setLineWrap(true);
        packagePrefixRulesArea.setWrapStyleWord(true);
        keepRulesArea.setLineWrap(true);
        keepRulesArea.setWrapStyleWord(true);
        inputField.setToolTipText("拖入 .jar 或 .jar.disabled 会自动识别为输入 JAR");
        auxiliaryJarsList.setToolTipText("拖入一个或多个附属 .jar，会和主 JAR 共用同一张映射表分别输出");
        outputField.setToolTipText("拖入 .jar 会设置为输出 JAR");
        mappingField.setToolTipText("拖入 .map 或 .txt 会设置为映射文件");
        packagePrefixRulesArea.setToolTipText("每行一条：keep com.example.api，或 com.example -> x.y.example");
        rulePresetField.setToolTipText("拖入 .txt、.rules 或 .keep 会作为自定义保护规则预设");
        nameModeBox.setSelectedItem(NameMode.MOJIBAKE);
        profileBox.setSelectedItem(ObfuscationProfile.CUSTOM);
        contractVerificationBox.setSelectedItem(ContractVerificationMode.REPORT);
        nameModeBox.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(
                    JList<?> list,
                    Object value,
                    int index,
                    boolean isSelected,
                    boolean cellHasFocus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(
                        list,
                        value,
                        index,
                        isSelected,
                        cellHasFocus);
                if (value instanceof NameMode mode) {
                    label.setText(nameModeText(mode));
                }
                return label;
            }
        });
        profileBox.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(
                    JList<?> list,
                    Object value,
                    int index,
                    boolean isSelected,
                    boolean cellHasFocus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(
                        list,
                        value,
                        index,
                        isSelected,
                        cellHasFocus);
                if (value instanceof ObfuscationProfile profile) {
                    label.setText(profile.cliName());
                }
                return label;
            }
        });
        contractVerificationBox.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(
                    JList<?> list,
                    Object value,
                    int index,
                    boolean isSelected,
                    boolean cellHasFocus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(
                        list,
                        value,
                        index,
                        isSelected,
                        cellHasFocus);
                if (value instanceof ContractVerificationMode mode) {
                    label.setText(mode.cliName());
                }
                return label;
            }
        });

        installFileDropHandlers(root);
        return root;
    }

    private void addPathRow(
            JPanel form,
            int row,
            String label,
            JTextField field,
            String buttonText,
            java.awt.event.ActionListener action) {
        GridBagConstraints c = baseConstraints(row);
        c.gridx = 0;
        c.weightx = 0;
        form.add(new JLabel(label), c);

        c = baseConstraints(row);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(field, c);

        c = baseConstraints(row);
        c.gridx = 2;
        c.weightx = 0;
        JButton button = new JButton(buttonText);
        button.addActionListener(action);
        form.add(button, c);
    }

    private void addAuxiliaryJarRow(JPanel form, int row) {
        GridBagConstraints c = baseConstraints(row);
        c.gridx = 0;
        c.anchor = GridBagConstraints.NORTHWEST;
        form.add(new JLabel("附属 JAR"), c);

        auxiliaryJarsList.setVisibleRowCount(3);
        JScrollPane scroll = new JScrollPane(auxiliaryJarsList);
        scroll.setPreferredSize(new Dimension(460, 72));

        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints inner = new GridBagConstraints();
        inner.gridx = 0;
        inner.gridy = 0;
        inner.weightx = 1;
        inner.fill = GridBagConstraints.BOTH;
        inner.insets = new Insets(0, 0, 0, 8);
        panel.add(scroll, inner);

        JPanel buttons = new JPanel(new GridBagLayout());
        JButton addButton = new JButton("选择...");
        addButton.addActionListener(this::chooseAuxiliaryJars);
        JButton removeButton = new JButton("移除");
        removeButton.addActionListener(e -> removeSelectedAuxiliaryJars());
        JButton clearButton = new JButton("清空");
        clearButton.addActionListener(e -> auxiliaryJarsModel.clear());
        addSmallButton(buttons, addButton, 0);
        addSmallButton(buttons, removeButton, 1);
        addSmallButton(buttons, clearButton, 2);

        inner = new GridBagConstraints();
        inner.gridx = 1;
        inner.gridy = 0;
        inner.fill = GridBagConstraints.VERTICAL;
        panel.add(buttons, inner);

        c = baseConstraints(row);
        c.gridx = 1;
        c.gridwidth = 2;
        c.weightx = 1;
        c.fill = GridBagConstraints.BOTH;
        form.add(panel, c);
    }

    private void addSmallButton(JPanel panel, JButton button, int row) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = row;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(row == 0 ? 0 : 4, 0, 0, 0);
        panel.add(button, c);
    }

    private void addSeedAndModeRow(JPanel form, int row) {
        GridBagConstraints c = baseConstraints(row);
        c.gridx = 0;
        form.add(new JLabel("随机种子"), c);

        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints inner = new GridBagConstraints();
        inner.gridx = 0;
        inner.gridy = 0;
        inner.weightx = 1;
        inner.fill = GridBagConstraints.HORIZONTAL;
        inner.insets = new Insets(0, 0, 0, 10);
        panel.add(seedField, inner);

        inner = new GridBagConstraints();
        inner.gridx = 1;
        inner.gridy = 0;
        inner.insets = new Insets(0, 0, 0, 6);
        panel.add(new JLabel("命名风格"), inner);

        inner = new GridBagConstraints();
        inner.gridx = 2;
        inner.gridy = 0;
        inner.insets = new Insets(0, 0, 0, 10);
        panel.add(nameModeBox, inner);

        inner = new GridBagConstraints();
        inner.gridx = 3;
        inner.gridy = 0;
        inner.insets = new Insets(0, 0, 0, 6);
        panel.add(new JLabel("Profile"), inner);

        inner = new GridBagConstraints();
        inner.gridx = 4;
        inner.gridy = 0;
        inner.insets = new Insets(0, 0, 0, 6);
        panel.add(profileBox, inner);

        inner = new GridBagConstraints();
        inner.gridx = 5;
        inner.gridy = 0;
        inner.insets = new Insets(0, 0, 0, 6);
        panel.add(new JLabel("Verify"), inner);

        inner = new GridBagConstraints();
        inner.gridx = 6;
        inner.gridy = 0;
        panel.add(contractVerificationBox, inner);

        c = baseConstraints(row);
        c.gridx = 1;
        c.gridwidth = 2;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(panel, c);
    }

    private void addCheckboxRows(JPanel form, int row) {
        GridBagConstraints c = baseConstraints(row);
        c.gridx = 0;
        form.add(new JLabel("混淆选项"), c);

        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0));
        panel.add(renameClassesBox);
        panel.add(renameMembersBox);
        panel.add(encryptStringsBox);
        panel.add(renamePackagesBox);
        panel.add(stripDebugBox);

        c = baseConstraints(row);
        c.gridx = 1;
        c.gridwidth = 2;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(panel, c);
    }

    private void addPackagePrefixRules(JPanel form, int row) {
        GridBagConstraints c = baseConstraints(row);
        c.gridx = 0;
        c.anchor = GridBagConstraints.NORTHWEST;
        form.add(new JLabel("包名前缀"), c);

        JScrollPane scroll = new JScrollPane(packagePrefixRulesArea);
        scroll.setPreferredSize(new Dimension(460, 72));

        c = baseConstraints(row);
        c.gridx = 1;
        c.gridwidth = 2;
        c.weightx = 1;
        c.fill = GridBagConstraints.BOTH;
        form.add(scroll, c);
    }

    private void addKeepRules(JPanel form, int row) {
        GridBagConstraints c = baseConstraints(row);
        c.gridx = 0;
        c.anchor = GridBagConstraints.NORTHWEST;
        form.add(new JLabel("保留规则"), c);

        JScrollPane scroll = new JScrollPane(keepRulesArea);
        scroll.setPreferredSize(new Dimension(460, 100));

        c = baseConstraints(row);
        c.gridx = 1;
        c.gridwidth = 2;
        c.weightx = 1;
        c.fill = GridBagConstraints.BOTH;
        form.add(scroll, c);
    }

    private void addRulePresetRow(JPanel form, int row) {
        GridBagConstraints c = baseConstraints(row);
        c.gridx = 0;
        form.add(new JLabel("规则预设"), c);

        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints inner = new GridBagConstraints();
        inner.gridx = 0;
        inner.gridy = 0;
        inner.insets = new Insets(0, 0, 0, 10);
        panel.add(conservativeMixinBox, inner);

        inner = new GridBagConstraints();
        inner.gridx = 1;
        inner.gridy = 0;
        inner.insets = new Insets(0, 0, 0, 10);
        panel.add(conservativeExternalBox, inner);

        inner = new GridBagConstraints();
        inner.gridx = 2;
        inner.gridy = 0;
        inner.insets = new Insets(0, 0, 0, 6);
        panel.add(new JLabel("自定义规则"), inner);

        inner = new GridBagConstraints();
        inner.gridx = 3;
        inner.gridy = 0;
        inner.weightx = 1;
        inner.fill = GridBagConstraints.HORIZONTAL;
        inner.insets = new Insets(0, 0, 0, 6);
        panel.add(rulePresetField, inner);

        inner = new GridBagConstraints();
        inner.gridx = 4;
        inner.gridy = 0;
        inner.insets = new Insets(0, 0, 0, 6);
        JButton chooseButton = new JButton("选择...");
        chooseButton.addActionListener(this::chooseRulePresetFile);
        panel.add(chooseButton, inner);

        inner = new GridBagConstraints();
        inner.gridx = 5;
        inner.gridy = 0;
        JButton exportButton = new JButton("导出规则");
        exportButton.addActionListener(this::exportCurrentProtectionRules);
        panel.add(exportButton, inner);

        c = baseConstraints(row);
        c.gridx = 1;
        c.gridwidth = 2;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(panel, c);
    }

    private void addLogArea(JPanel form, int row) {
        GridBagConstraints c = baseConstraints(row);
        c.gridx = 0;
        c.anchor = GridBagConstraints.NORTHWEST;
        form.add(new JLabel("日志"), c);

        JScrollPane scroll = new JScrollPane(logArea);
        scroll.setPreferredSize(new Dimension(460, 170));

        c = baseConstraints(row);
        c.gridx = 1;
        c.gridwidth = 2;
        c.weightx = 1;
        c.weighty = 1;
        c.fill = GridBagConstraints.BOTH;
        form.add(scroll, c);
    }

    private void addSeparator(JPanel form, int row) {
        GridBagConstraints c = baseConstraints(row);
        c.gridx = 0;
        c.gridwidth = 3;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(new JSeparator(), c);
    }

    private GridBagConstraints baseConstraints(int row) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row;
        c.insets = new Insets(5, 4, 5, 4);
        c.anchor = GridBagConstraints.WEST;
        return c;
    }

    private void wireEvents() {
        runButton.addActionListener(this::runObfuscation);
        profileBox.addActionListener(event -> {
            ObfuscationProfile profile = (ObfuscationProfile) profileBox.getSelectedItem();
            if (profile != null) {
                contractVerificationBox.setSelectedItem(ContractVerificationMode.defaultFor(profile));
            }
        });
    }

    private void installFileDropHandlers(JComponent root) {
        FileDropHandler autoHandler = new FileDropHandler(DropTarget.AUTO);
        installFileDropHandler(root, autoHandler);
        keepRulesArea.setTransferHandler(autoHandler);
        logArea.setTransferHandler(autoHandler);
        inputField.setTransferHandler(new FileDropHandler(DropTarget.INPUT));
        auxiliaryJarsList.setTransferHandler(new FileDropHandler(DropTarget.AUXILIARY));
        outputField.setTransferHandler(new FileDropHandler(DropTarget.OUTPUT));
        mappingField.setTransferHandler(new FileDropHandler(DropTarget.MAPPING));
        rulePresetField.setTransferHandler(new FileDropHandler(DropTarget.RULES));
    }

    private void installFileDropHandler(Component component, TransferHandler handler) {
        if (component instanceof JComponent swingComponent && swingComponent.getTransferHandler() == null) {
            swingComponent.setTransferHandler(handler);
        }
        if (component instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) {
                installFileDropHandler(child, handler);
            }
        }
    }

    private void chooseInputJar(ActionEvent event) {
        JFileChooser chooser = jarChooser(inputField.getText());
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            setInputJar(file.toPath(), false);
        }
    }

    private void chooseAuxiliaryJars(ActionEvent event) {
        JFileChooser chooser = jarChooser(inputField.getText());
        chooser.setMultiSelectionEnabled(true);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            List<Path> paths = new ArrayList<>();
            for (File file : chooser.getSelectedFiles()) {
                paths.add(file.toPath());
            }
            addAuxiliaryJars(paths);
        }
    }

    private void chooseOutputJar(ActionEvent event) {
        JFileChooser chooser = jarChooser(outputField.getText());
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            setOutputJar(ensureJarExtension(chooser.getSelectedFile()).toPath());
        }
    }

    private void chooseMappingFile(ActionEvent event) {
        JFileChooser chooser = textChooser(mappingField.getText());
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            setMappingFile(chooser.getSelectedFile().toPath());
        }
    }

    private void chooseRulePresetFile(ActionEvent event) {
        JFileChooser chooser = ruleChooser(rulePresetField.getText());
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            setRulePresetFile(chooser.getSelectedFile().toPath());
        }
    }

    private void exportCurrentProtectionRules(ActionEvent event) {
        JFileChooser chooser = ruleChooser(rulePresetField.getText());
        chooser.setSelectedFile(new File("kafuscator-protection-rules.txt"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }

        Path output = chooser.getSelectedFile().toPath();
        try {
            List<String> rules = collectProtectionRulesForExport();
            List<String> lines = new ArrayList<>();
            lines.add("# Kafuscator protection rules");
            lines.add("# One glob per line. Lines starting with # are ignored.");
            lines.add("# conservativeMixinRules=" + conservativeMixinBox.isSelected());
            lines.add("# conservativeExternalRules=" + conservativeExternalBox.isSelected());
            lines.addAll(rules);
            Files.write(output, lines, StandardCharsets.UTF_8);
            logArea.append("已导出保护规则：" + output + "\n");
        } catch (RuntimeException | IOException ex) {
            showError("导出保护规则失败：" + ex.getMessage());
        }
    }

    private JFileChooser jarChooser(String currentValue) {
        JFileChooser chooser = new JFileChooser(startDirectory(currentValue));
        chooser.setFileFilter(new FileNameExtensionFilter("JAR 文件 (*.jar)", "jar"));
        return chooser;
    }

    private JFileChooser textChooser(String currentValue) {
        JFileChooser chooser = new JFileChooser(startDirectory(currentValue));
        chooser.setFileFilter(new FileNameExtensionFilter("文本文件 (*.txt, *.map)", "txt", "map"));
        return chooser;
    }

    private JFileChooser ruleChooser(String currentValue) {
        JFileChooser chooser = new JFileChooser(startDirectory(currentValue));
        chooser.setFileFilter(new FileNameExtensionFilter("规则文件 (*.txt, *.rules, *.keep)", "txt", "rules", "keep"));
        return chooser;
    }

    private File startDirectory(String currentValue) {
        if (currentValue != null && !currentValue.isBlank()) {
            File file = new File(currentValue);
            File dir = file.isDirectory() ? file : file.getParentFile();
            if (dir != null && dir.isDirectory()) {
                return dir;
            }
        }
        return new File(System.getProperty("user.dir"));
    }

    private void setInputJar(Path input, boolean forceDefaults) {
        inputField.setText(input.toString());
        fillDefaultsFromInput(input, forceDefaults);
    }

    private void setOutputJar(Path output) {
        outputField.setText(output.toString());
        fillMappingFromOutput();
    }

    private void setMappingFile(Path mapping) {
        mappingField.setText(mapping.toString());
    }

    private void setRulePresetFile(Path rules) {
        rulePresetField.setText(rules.toString());
    }

    private void addAuxiliaryJars(List<Path> paths) {
        int added = 0;
        for (Path path : paths) {
            if (addAuxiliaryJar(path)) {
                added++;
            }
        }
        if (added > 0) {
            logArea.append("已加入附属 JAR：" + added + " 个\n");
        }
    }

    private boolean addAuxiliaryJar(Path path) {
        if (path == null) {
            return false;
        }
        Path normalized = path.toAbsolutePath().normalize();
        for (int i = 0; i < auxiliaryJarsModel.size(); i++) {
            Path existing = Path.of(auxiliaryJarsModel.get(i)).toAbsolutePath().normalize();
            if (existing.equals(normalized)) {
                return false;
            }
        }
        auxiliaryJarsModel.addElement(path.toString());
        return true;
    }

    private void removeSelectedAuxiliaryJars() {
        int[] selected = auxiliaryJarsList.getSelectedIndices();
        for (int i = selected.length - 1; i >= 0; i--) {
            auxiliaryJarsModel.remove(selected[i]);
        }
    }

    private void fillDefaultsFromInput(Path input, boolean forceDefaults) {
        if (!forceDefaults && !outputField.getText().isBlank()) {
            return;
        }

        Path output = Main.defaultOutputPath(input);
        outputField.setText(output.toString());
        if (forceDefaults || mappingField.getText().isBlank()) {
            mappingField.setText(Main.defaultMappingPath(output).toString());
        }
    }

    private void fillMappingFromOutput() {
        if (mappingField.getText().isBlank() && !outputField.getText().isBlank()) {
            mappingField.setText(Main.defaultMappingPath(Path.of(outputField.getText())).toString());
        }
    }

    private File ensureJarExtension(File file) {
        if (file.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return file;
        }
        return new File(file.getParentFile(), file.getName() + ".jar");
    }

    private boolean handleDroppedFiles(List<File> files, DropTarget target) {
        List<Path> paths = new ArrayList<>();
        for (File file : files) {
            if (file != null) {
                paths.add(file.toPath());
            }
        }
        return handleDroppedPaths(paths, target);
    }

    private boolean handleDroppedPaths(List<Path> paths, DropTarget target) {
        boolean handled = false;
        boolean inputSet = !inputField.getText().isBlank();
        boolean mappingSet = false;

        for (Path path : paths) {
            if (path == null) {
                continue;
            }

            if (isRulePath(path) && target == DropTarget.RULES) {
                setRulePresetFile(path);
                logArea.append("已识别保护规则文件：" + path + "\n");
                return true;
            }

            if (isJarPath(path) && target == DropTarget.AUXILIARY) {
                if (addAuxiliaryJar(path)) {
                    logArea.append("已加入附属 JAR：" + path + "\n");
                }
                handled = true;
                continue;
            }

            if (isJarPath(path) && target != DropTarget.MAPPING && target != DropTarget.RULES) {
                if (target == DropTarget.OUTPUT) {
                    setOutputJar(path);
                    logArea.append("已识别输出 JAR：  " + path + "\n");
                    return true;
                }
                if (target == DropTarget.INPUT) {
                    setInputJar(path, true);
                    logArea.append("已识别输入 JAR：  " + path + "\n");
                    return true;
                }
                if (!inputSet) {
                    setInputJar(path, true);
                    logArea.append("已识别输入 JAR：  " + path + "\n");
                    handled = true;
                    inputSet = true;
                } else {
                    if (addAuxiliaryJar(path)) {
                        logArea.append("已加入附属 JAR：" + path + "\n");
                    }
                    handled = true;
                }
            } else if (isMappingPath(path)
                    && target != DropTarget.INPUT
                    && target != DropTarget.AUXILIARY
                    && target != DropTarget.OUTPUT
                    && target != DropTarget.RULES) {
                if (target == DropTarget.MAPPING || !mappingSet) {
                    setMappingFile(path);
                    logArea.append("已识别映射文件：" + path + "\n");
                    handled = true;
                    mappingSet = true;
                }
            }
        }

        if (!handled) {
            logArea.append("拖拽文件未识别，请使用 .jar、.jar.disabled、.map 或 .txt。\n");
        }
        return handled;
    }

    private static boolean isJarPath(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".jar") || name.endsWith(".jar.disabled");
    }

    private static boolean isMappingPath(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".map") || name.endsWith(".map.txt") || name.endsWith(".txt");
    }

    private static boolean isRulePath(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".txt") || name.endsWith(".rules") || name.endsWith(".keep");
    }

    private void runObfuscation(ActionEvent event) {
        ObfuscatorConfig config;
        try {
            config = readConfig();
        } catch (RuntimeException ex) {
            showError(ex.getMessage());
            return;
        }

        runButton.setEnabled(false);
        logArea.append("开始混淆...\n");
        logArea.append("版本：  " + BuildInfo.displayVersion() + "\n");
        logArea.append("输入：  " + config.inputJar() + "\n");
        for (Path auxiliaryInput : config.auxiliaryInputJars()) {
            logArea.append("附属输入：" + auxiliaryInput + "\n");
            logArea.append("附属输出：" + Main.defaultOutputPath(auxiliaryInput) + "\n");
        }
        logArea.append("输出：  " + config.outputJar() + "\n");
        logArea.append("映射：  " + config.mappingFile() + "\n");
        logArea.append("Profile: " + config.profile().cliName() + "\n");
        logArea.append("Contract verification: " + config.contractVerification().cliName() + "\n");
        logArea.append("Mixin保守规则： " + (config.conservativeMixinRules() ? "启用" : "关闭") + "\n");
        logArea.append("外部保守规则： " + (config.conservativeExternalRules() ? "启用" : "关闭") + "\n");
        if (!config.packagePrefixRules().isEmpty()) {
            logArea.append("包名前缀规则：" + config.packagePrefixRules().size() + " 条\n");
        }
        if (!rulePresetField.getText().isBlank()) {
            logArea.append("自定义保护规则： " + rulePresetField.getText().trim() + "\n");
        }

        new SwingWorker<ObfuscationResult, Void>() {
            @Override
            protected ObfuscationResult doInBackground() throws Exception {
                return new JarObfuscator(config).run();
            }

            @Override
            protected void done() {
                runButton.setEnabled(true);
                try {
                    ObfuscationResult result = get();
                    logArea.append("完成。\n");
                    logArea.append("已混淆类：    " + result.renamedClasses() + "\n");
                    logArea.append("已混淆字段：  " + result.renamedFields() + "\n");
                    logArea.append("已混淆方法：  " + result.renamedMethods() + "\n");
                    logArea.append("已加密字符串：" + result.encryptedStrings() + "\n");
                    logArea.append("已混淆整数：  " + result.obfuscatedIntegers() + "\n");
                    logArea.append("已插入假分支：" + result.opaqueBranches() + "\n");
                    logArea.append("Risk classes: green=" + result.greenClasses()
                            + ", yellow=" + result.yellowClasses()
                            + ", red=" + result.redClasses() + "\n");
                    logArea.append("Risk methods: green=" + result.greenMethods()
                            + ", yellow=" + result.yellowMethods()
                            + ", red=" + result.redMethods() + "\n\n");
                    JOptionPane.showMessageDialog(
                            ObfuscatorGui.this,
                            "混淆完成。",
                            BuildInfo.displayName() + " 混淆器",
                            JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception ex) {
                    Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                    logArea.append("失败：" + cause.getMessage() + "\n\n");
                    showError(cause.getMessage());
                }
            }
        }.execute();
    }

    private ObfuscatorConfig readConfig() {
        Path input = requirePath(inputField, "输入 JAR");
        Path output = requirePath(outputField, "输出 JAR");
        Path mapping = mappingField.getText().isBlank()
                ? Main.defaultMappingPath(output)
                : Path.of(mappingField.getText().trim());
        long seed = parseSeed(seedField.getText().trim());
        List<Path> auxiliaryInputs = readAuxiliaryJars();
        List<PackagePrefixRule> packagePrefixRules = readPackagePrefixRules();
        ObfuscationProfile profile = (ObfuscationProfile) profileBox.getSelectedItem();
        ContractVerificationMode contractVerification =
                (ContractVerificationMode) contractVerificationBox.getSelectedItem();
        boolean renameClasses = renameClassesBox.isSelected();
        boolean renameMembers = renameMembersBox.isSelected();
        boolean encryptStrings = encryptStringsBox.isSelected();
        boolean stripDebug = stripDebugBox.isSelected();
        boolean renamePackages = renamePackagesBox.isSelected();
        NameMode nameMode = (NameMode) nameModeBox.getSelectedItem();
        if (profile != ObfuscationProfile.CUSTOM) {
            renameClasses = true;
            renameMembers = true;
            encryptStrings = true;
            stripDebug = true;
            renamePackages = true;
            nameMode = NameMode.MOJIBAKE;
        }

        if (!Files.isRegularFile(input)) {
            throw new IllegalArgumentException("输入 JAR 不存在：" + input);
        }
        if (input.toAbsolutePath().normalize().equals(output.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException("输出 JAR 不能和输入 JAR 相同。");
        }
        Path normalizedInput = input.toAbsolutePath().normalize();
        Set<Path> seenInputs = new LinkedHashSet<>();
        seenInputs.add(normalizedInput);
        for (Path auxiliaryInput : auxiliaryInputs) {
            if (!Files.isRegularFile(auxiliaryInput)) {
                throw new IllegalArgumentException("附属 JAR 不存在：" + auxiliaryInput);
            }
            if (!seenInputs.add(auxiliaryInput.toAbsolutePath().normalize())) {
                throw new IllegalArgumentException("附属 JAR 不能和主输入或其他附属重复：" + auxiliaryInput);
            }
        }

        return new ObfuscatorConfig(
                input,
                output,
                mapping,
                auxiliaryInputs,
                List.of(),
                seed,
                renameClasses,
                renameMembers,
                encryptStrings,
                stripDebug,
                renamePackages,
                nameMode,
                profile,
                contractVerification,
                conservativeMixinBox.isSelected(),
                conservativeExternalBox.isSelected(),
                packagePrefixRules,
                Map.of(),
                Map.of(),
                readKeepRules());
    }

    private List<PackagePrefixRule> readPackagePrefixRules() {
        List<PackagePrefixRule> rules = new ArrayList<>();
        for (String line : packagePrefixRulesArea.getText().split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            try {
                if (trimmed.startsWith("keep ")) {
                    rules.add(PackagePrefixRule.keep(trimmed.substring("keep ".length())));
                } else {
                    rules.add(parsePackagePrefixRedirect(trimmed));
                }
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("包名前缀规则无效：" + trimmed + "，" + ex.getMessage(), ex);
            }
        }
        return List.copyOf(rules);
    }

    private PackagePrefixRule parsePackagePrefixRedirect(String value) {
        int separator = value.indexOf('=');
        if (separator < 0) {
            separator = value.indexOf("->");
        }
        if (separator < 0) {
            return PackagePrefixRule.keep(value);
        }

        int separatorLength = value.startsWith("->", separator) ? 2 : 1;
        return PackagePrefixRule.redirect(
                value.substring(0, separator),
                value.substring(separator + separatorLength));
    }

    private List<Path> readAuxiliaryJars() {
        List<Path> paths = new ArrayList<>();
        for (int i = 0; i < auxiliaryJarsModel.size(); i++) {
            paths.add(Path.of(auxiliaryJarsModel.get(i)));
        }
        return List.copyOf(paths);
    }

    private Path requirePath(JTextField field, String label) {
        String value = field.getText().trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException(label + "不能为空。");
        }
        return Path.of(value);
    }

    private long parseSeed(String value) {
        if (value.isEmpty()) {
            return 0x4b41465553434cL;
        }
        try {
            if (value.toLowerCase(Locale.ROOT).startsWith("0x")) {
                return Long.parseUnsignedLong(value.substring(2), 16);
            }
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("随机种子必须是十进制数字，或 0x 开头的十六进制值。");
        }
    }

    private List<String> readKeepRules() {
        Set<String> rules = new LinkedHashSet<>();
        addRuleLines(rules, keepRulesArea.getText().split("\\R"));

        String preset = rulePresetField.getText().trim();
        if (!preset.isEmpty()) {
            Path presetPath = Path.of(preset);
            if (!Files.isRegularFile(presetPath)) {
                throw new IllegalArgumentException("自定义保护规则文件不存在：" + presetPath);
            }
            try {
                addRuleLines(rules, Files.readAllLines(presetPath, StandardCharsets.UTF_8));
            } catch (IOException ex) {
                throw new IllegalArgumentException("无法读取自定义保护规则文件：" + ex.getMessage(), ex);
            }
        }

        return List.copyOf(rules);
    }

    private List<String> collectProtectionRulesForExport() throws IOException {
        Set<String> rules = new LinkedHashSet<>(readKeepRules());
        if (conservativeMixinBox.isSelected()) {
            rules.addAll(JarObfuscator.conservativeMixinBaseKeepPatterns());
        }
        Path input = optionalInputJar();
        if (input != null && Files.isRegularFile(input)) {
            List<Path> inputs = new ArrayList<>();
            inputs.add(input);
            for (Path auxiliary : readAuxiliaryJars()) {
                if (Files.isRegularFile(auxiliary)) {
                    inputs.add(auxiliary);
                }
            }
            rules.addAll(JarObfuscator.previewImplicitKeepPatterns(inputs, conservativeMixinBox.isSelected()));
        }
        return List.copyOf(rules);
    }

    private void addRuleLines(Set<String> rules, Iterable<String> lines) {
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                rules.add(trimmed);
            }
        }
    }

    private void addRuleLines(Set<String> rules, String[] lines) {
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                rules.add(trimmed);
            }
        }
    }

    private Path optionalInputJar() {
        String value = inputField.getText().trim();
        return value.isEmpty() ? null : Path.of(value);
    }

    private void showError(String message) {
        JOptionPane.showMessageDialog(this, message, BuildInfo.displayName() + " 混淆器", JOptionPane.ERROR_MESSAGE);
    }

    private static String nameModeText(NameMode mode) {
        return switch (mode) {
            case MOJIBAKE -> "乱码中文";
            case ASCII -> "ASCII";
        };
    }

    private enum DropTarget {
        AUTO,
        INPUT,
        AUXILIARY,
        OUTPUT,
        MAPPING,
        RULES
    }

    private final class FileDropHandler extends TransferHandler {
        private final DropTarget target;

        private FileDropHandler(DropTarget target) {
            this.target = target;
        }

        @Override
        public boolean canImport(TransferSupport support) {
            if (!support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                return false;
            }
            if (support.isDrop()) {
                support.setDropAction(COPY);
            }
            return true;
        }

        @Override
        public boolean importData(TransferSupport support) {
            if (!canImport(support)) {
                return false;
            }

            Transferable transferable = support.getTransferable();
            try {
                List<?> dropped = (List<?>) transferable.getTransferData(DataFlavor.javaFileListFlavor);
                List<File> files = new ArrayList<>();
                for (Object item : dropped) {
                    if (item instanceof File file) {
                        files.add(file);
                    }
                }
                return handleDroppedFiles(files, target);
            } catch (Exception ex) {
                showError("无法读取拖拽文件：" + ex.getMessage());
                return false;
            }
        }
    }
}
