/*******************************************************************************
 * Copyright (c) 2026 IBM Corporation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package io.openliberty.tools.intellij.actions;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.DoubleClickListener;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import io.openliberty.tools.intellij.LibertyModule;
import io.openliberty.tools.intellij.LibertyPluginIcons;
import io.openliberty.tools.intellij.util.Constants;
import io.openliberty.tools.intellij.util.LocalizedResourceUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import java.awt.*;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.*;
import java.util.List;

/**
 * A selection dialog for choosing Liberty sub-modules under an aggregator/parent project.
 *
 * <p>When multi-selection capable actions are selected (such as Start, Start in Container,
 * Stop, and Run Tests), the dialog displays a checkbox list with "Select All" and
 * "Deselect All" buttons, allowing the user to pick one or more modules.</p>
 *
 * <p>When single-selection capable actions are selected (such as Start..., Debug...,
 * and Open Test Report), the dialog displays a plain single-selection list.</p>
 *
 * <p>Both modes include live filtering and an OK button that is disabled when nothing is selected.</p>
 */
public class LibertyModuleSelectionDialog extends DialogWrapper {

    private final String message;
    private final List<LibertyModule> candidates;
    private final boolean multiSelect;

    private final Set<LibertyModule> checkedModules = new LinkedHashSet<>();
    private List<LibertyModule> result = Collections.emptyList();

    private SearchTextField searchTextField;
    private DefaultListModel<LibertyModule> listModel;
    private JBList<LibertyModule> moduleList;

    public LibertyModuleSelectionDialog(@Nullable Project project,
                                        @NotNull String title,
                                        @NotNull String message,
                                        @NotNull List<LibertyModule> candidates,
                                        boolean multiSelect) {
        this(project, title, message, candidates, multiSelect, Collections.emptyList());
    }

    public LibertyModuleSelectionDialog(@Nullable Project project,
                                        @NotNull String title,
                                        @NotNull String message,
                                        @NotNull List<LibertyModule> candidates,
                                        boolean multiSelect,
                                        @Nullable List<String> initialSelections) {
        super(project, true);
        this.message = message;
        this.candidates = new ArrayList<>(candidates);
        this.multiSelect = multiSelect;

        if (multiSelect && initialSelections != null) {
            for (LibertyModule candidate : this.candidates) {
                if (initialSelections.contains(candidate.getName())) {
                    this.checkedModules.add(candidate);
                }
            }
        }

        setTitle(title);
        setResizable(true);
        init();
        updateOkButton();
    }

    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setPreferredSize(new Dimension(480, 420));

        // Top section: description message and search filter
        JPanel topPanel = new JPanel(new BorderLayout(0, 6));
        JLabel msgLabel = new JLabel("<html>" + message + "</html>");
        msgLabel.setBorder(new EmptyBorder(0, 0, 4, 0));
        topPanel.add(msgLabel, BorderLayout.NORTH);

        searchTextField = new SearchTextField();
        searchTextField.getTextEditor().getEmptyText().setText(LocalizedResourceUtil.getMessage("search.filter.hint"));
        searchTextField.addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                applyFilter(searchTextField.getText().trim());
            }
        });
        topPanel.add(searchTextField, BorderLayout.SOUTH);
        panel.add(topPanel, BorderLayout.NORTH);

        // Center section: list of candidate modules
        listModel = new DefaultListModel<>();
        for (LibertyModule candidate : candidates) {
            listModel.addElement(candidate);
        }

        moduleList = new JBList<>(listModel);

        if (multiSelect) {
            moduleList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
            moduleList.setCellRenderer(new MultiSelectCellRenderer());

            moduleList.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    int index = moduleList.locationToIndex(e.getPoint());
                    if (index >= 0 && index < listModel.getSize()) {
                        LibertyModule module = listModel.getElementAt(index);
                        toggleModuleCheck(module);
                    }
                }
            });

            moduleList.addKeyListener(new KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_SPACE) {
                        for (LibertyModule selected : moduleList.getSelectedValuesList()) {
                            toggleModuleCheck(selected);
                        }
                    }
                }
            });

            JBScrollPane scrollPane = new JBScrollPane(moduleList);
            panel.add(scrollPane, BorderLayout.CENTER);

            // Bottom button row: Select All / Deselect All
            JPanel buttonRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
            JButton selectAllBtn = new JButton(LocalizedResourceUtil.getMessage("checkbox.dialog.select.all"));
            selectAllBtn.addActionListener(e -> {
                for (int i = 0; i < listModel.getSize(); i++) {
                    checkedModules.add(listModel.getElementAt(i));
                }
                moduleList.repaint();
                updateOkButton();
            });

            JButton deselectAllBtn = new JButton(LocalizedResourceUtil.getMessage("checkbox.dialog.deselect.all"));
            deselectAllBtn.addActionListener(e -> {
                for (int i = 0; i < listModel.getSize(); i++) {
                    checkedModules.remove(listModel.getElementAt(i));
                }
                moduleList.repaint();
                updateOkButton();
            });

            buttonRow.add(selectAllBtn);
            buttonRow.add(deselectAllBtn);
            panel.add(buttonRow, BorderLayout.SOUTH);

        } else {
            moduleList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            moduleList.setCellRenderer(new SingleSelectCellRenderer());

            if (!listModel.isEmpty()) {
                moduleList.setSelectedIndex(0);
            }

            moduleList.addListSelectionListener(e -> updateOkButton());

            new DoubleClickListener() {
                @Override
                protected boolean onDoubleClick(@NotNull MouseEvent event) {
                    if (moduleList.getSelectedValue() != null) {
                        doOKAction();
                        return true;
                    }
                    return false;
                }
            }.installOn(moduleList);

            JBScrollPane scrollPane = new JBScrollPane(moduleList);
            panel.add(scrollPane, BorderLayout.CENTER);
        }

        return panel;
    }

    private void toggleModuleCheck(LibertyModule module) {
        if (checkedModules.contains(module)) {
            checkedModules.remove(module);
        } else {
            checkedModules.add(module);
        }
        moduleList.repaint();
        updateOkButton();
    }

    private void applyFilter(String filterText) {
        String filterLower = filterText.toLowerCase();
        List<LibertyModule> filtered = candidates.stream()
                .filter(m -> filterLower.isEmpty() || m.getName().toLowerCase().contains(filterLower))
                .toList();

        listModel.clear();
        for (LibertyModule module : filtered) {
            listModel.addElement(module);
        }
        if (!multiSelect && !listModel.isEmpty()) {
            moduleList.setSelectedIndex(0);
        }
        moduleList.repaint();
        updateOkButton();
    }

    private static Icon getModuleIcon(LibertyModule module) {
        if (module.getProjectType() != null) {
            if (module.getProjectType().equals(Constants.ProjectType.LIBERTY_MAVEN_PROJECT)) {
                return LibertyPluginIcons.mavenIcon;
            } else if (module.getProjectType().equals(Constants.ProjectType.LIBERTY_GRADLE_PROJECT)) {
                return LibertyPluginIcons.gradleIcon;
            }
        }
        return LibertyPluginIcons.libertyIcon;
    }

    private void updateOkButton() {
        if (multiSelect) {
            setOKActionEnabled(!checkedModules.isEmpty());
        } else {
            setOKActionEnabled(moduleList != null && moduleList.getSelectedValue() != null);
        }
    }

    @Override
    protected void doOKAction() {
        if (multiSelect) {
            result = candidates.stream()
                    .filter(checkedModules::contains)
                    .toList();
        } else {
            LibertyModule selected = moduleList.getSelectedValue();
            if (selected != null) {
                result = Collections.singletonList(selected);
            }
        }
        super.doOKAction();
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return searchTextField != null ? searchTextField.getTextEditor() : null;
    }

    /**
     * Returns the list of selected modules.
     *
     * @return unmodifiable list of selected {@link LibertyModule} instances.
     */
    public List<LibertyModule> getSelectedModules() {
        return Collections.unmodifiableList(result);
    }

    /**
     * Convenience method for single-select mode.
     *
     * @return the selected {@link LibertyModule}, or {@code null} if cancelled.
     */
    public @Nullable LibertyModule getFirstSelectedModule() {
        return result.isEmpty() ? null : result.get(0);
    }

    private class MultiSelectCellRenderer extends JPanel implements ListCellRenderer<LibertyModule> {
        private final JCheckBox checkBox = new JCheckBox();
        private final JLabel label = new JLabel();

        public MultiSelectCellRenderer() {
            super(new BorderLayout(6, 0));
            setOpaque(true);
            checkBox.setOpaque(false);
            label.setOpaque(false);
            add(checkBox, BorderLayout.WEST);
            add(label, BorderLayout.CENTER);
            setBorder(new EmptyBorder(2, 4, 2, 4));
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends LibertyModule> list, LibertyModule value, int index, boolean isSelected, boolean cellHasFocus) {
            if (isSelected) {
                setBackground(list.getSelectionBackground());
                setForeground(list.getSelectionForeground());
                label.setForeground(list.getSelectionForeground());
            } else {
                setBackground(list.getBackground());
                setForeground(list.getForeground());
                label.setForeground(list.getForeground());
            }

            if (value != null) {
                label.setText(value.getName());
                label.setIcon(getModuleIcon(value));
                if (value.getBuildFile() != null) {
                    setToolTipText(value.getBuildFile().getPath());
                }
                checkBox.setSelected(checkedModules.contains(value));
            }
            return this;
        }
    }

    private static class SingleSelectCellRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
            JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof LibertyModule module) {
                label.setText(module.getName());
                label.setIcon(getModuleIcon(module));
                if (module.getBuildFile() != null) {
                    label.setToolTipText(module.getBuildFile().getPath());
                }
            }
            return label;
        }
    }
}
