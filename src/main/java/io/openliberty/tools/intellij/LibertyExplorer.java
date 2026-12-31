/*******************************************************************************
 * Copyright (c) 2020, 2026 IBM Corporation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package io.openliberty.tools.intellij;

import com.intellij.ide.DataManager;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.actionSystem.ex.ActionUtil;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.SimpleToolWindowPanel;
import com.intellij.openapi.util.Computable;
import com.intellij.ui.DoubleClickListener;
import com.intellij.ui.PopupHandler;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.treeStructure.Tree;
import io.openliberty.tools.intellij.actions.LibertyGeneralAction;
import io.openliberty.tools.intellij.actions.LibertyToolbarActionGroup;
import com.intellij.util.messages.MessageBusConnection;
import io.openliberty.tools.intellij.util.*;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

public class LibertyExplorer extends SimpleToolWindowPanel {
    private final static Logger LOGGER = Logger.getInstance(LibertyExplorer.class);

    public LibertyExplorer(@NotNull Project project) {
        super(true, true);
        //NOTE: To address the "Slow operations are prohibited on EDT" Exception (https://github.com/OpenLiberty/liberty-tools-intellij/issues/674), we have implemented the workaround outlined in the document (https://plugins.jetbrains.com/docs/intellij/general-threading-rules.html).
        // We have now moved the method "buildTree(project, getBackground())" to a background thread. To pass control from a background thread to the Event Dispatch Thread (EDT), UI operations are now included within the method "ApplicationManager.getApplication().invokeLater()".
        ModalityState modalityState = getModalityState();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            // build tree (Read operations need to be wrapped in a read action)
            Tree tree = ApplicationManager.getApplication().runReadAction((Computable<Tree>) () -> buildTree(project, getBackground()));

            if (tree != null) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    JBScrollPane scrollPane = new JBScrollPane(tree);
                    scrollPane.setName(Constants.LIBERTY_SCROLL_PANE);
                    this.setContent(scrollPane);
                }, modalityState);
            } else {
                ApplicationManager.getApplication().invokeLater(() -> {
                    JBTextArea jbTextArea = new JBTextArea(LocalizedResourceUtil.getMessage("no.liberty.projects.detected"));
                    jbTextArea.setEditable(false);
                    jbTextArea.setBackground(getBackground());
                    jbTextArea.setLineWrap(true);

                    this.setContent(jbTextArea);
                }, modalityState);
            }

            ApplicationManager.getApplication().invokeLater(() -> {
                ActionToolbar actionToolbar = buildActionToolbar(tree);
                this.setToolbar(actionToolbar.getComponent());
            }, modalityState);
        });
    }

    private ModalityState getModalityState() {
        return ModalityState.nonModal();
    }

    public static ActionToolbar buildActionToolbar(Tree tree) {
        // create ActionToolBar
        final ActionManager actionManager = ActionManager.getInstance();
        LibertyToolbarActionGroup libertyActionGroup = new LibertyToolbarActionGroup(tree);

        ActionToolbar actionToolbar = actionManager.createActionToolbar(ActionPlaces.TOOLBAR, libertyActionGroup, true);
        actionToolbar.setTargetComponent(tree);
        actionToolbar.setOrientation(SwingConstants.HORIZONTAL);
        actionToolbar.setShowSeparatorTitles(true);
        actionToolbar.getComponent().setName(Constants.LIBERTY_ACTION_TOOLBAR);
        return actionToolbar;
    }

    /**
     * Builds the Liberty Tools Dashboard tree
     *
     * @param project         current project
     * @param backgroundColor
     * @return Tree object of all valid Liberty Gradle and Liberty Maven projects
     */
    public static Tree buildTree(Project project, Color backgroundColor) {
        LibertyModules libertyModules = LibertyModules.getInstance().scanLibertyModules(project);
        // This singleton may contain entries from old projects if you close a project and open another
        if (libertyModules.getTopLevelLibertyModules(project).isEmpty()) {
            return null;
        }
        DefaultMutableTreeNode top = new DefaultMutableTreeNode("Root node");
        HashMap<String, ArrayList<Object>> projectMap = new HashMap<>();

        for (LibertyModule libertyModule : libertyModules.getTopLevelLibertyModules(project)) {
            LibertyModuleNode node = new LibertyModuleNode(libertyModule);
            top.add(node);
            populateModuleNode(node, projectMap);
        }

        Tree tree = new Tree(top);
        tree.setName(Constants.LIBERTY_TREE);
        tree.setRootVisible(false);
        TreeDataProvider treeDataProvider = new TreeDataProvider();
        UiDataProvider.wrapComponent(tree, treeDataProvider);
        tree.putClientProperty(Constants.LIBERTY_TREE_DATA_PROVIDER_KEY, treeDataProvider);

        treeDataProvider.setProjectMap(projectMap);

        tree.addTreeSelectionListener(e -> {
            Object node = e.getPath().getLastPathComponent();
            if (node instanceof LibertyModuleNode libertyNode) {
                // open build file
                FileEditorManager.getInstance(project).openTextEditor(new OpenFileDescriptor(project, libertyNode.getFilePath()), true);
                treeDataProvider.saveData(libertyNode.getFilePath(), libertyNode.getName(), libertyNode.getProjectType());
            } else if (node instanceof LibertyActionNode) {
                DefaultMutableTreeNode treeNode = (DefaultMutableTreeNode) node;
                LibertyModuleNode parentNode = (LibertyModuleNode) treeNode.getParent();
                treeDataProvider.saveData(parentNode.getFilePath(), parentNode.getName(), parentNode.getProjectType());
            }
        });

        tree.addMouseListener(new PopupHandler() {
            @Override
            public void invokePopup(Component comp, int x, int y) {
                final TreePath path = tree.getSelectionPath();
                if (path != null) {
                    Object node = path.getLastPathComponent();
                    if (node instanceof LibertyModuleNode libertyNode) {
                        final DefaultActionGroup group = new DefaultActionGroup();
                        if (libertyNode.getProjectType().equals(Constants.ProjectType.LIBERTY_MAVEN_PROJECT)) {
                            AnAction viewPomXml = ActionManager.getInstance().getAction(Constants.VIEW_POM_XML_ACTION_ID);
                            group.add(viewPomXml);
                            AnAction viewIntegrationReport = ActionManager.getInstance().getAction(Constants.VIEW_INTEGRATION_TEST_REPORT_ACTION_ID);
                            group.add(viewIntegrationReport);
                            AnAction viewUnitTestReport = ActionManager.getInstance().getAction(Constants.VIEW_UNIT_TEST_REPORT_ACTION_ID);
                            group.add(viewUnitTestReport);
                            group.addSeparator();
                        } else {
                            AnAction viewGradleConfig = ActionManager.getInstance().getAction(Constants.VIEW_GRADLE_CONFIG_ACTION_ID);
                            group.add(viewGradleConfig);
                            AnAction viewTestReport = ActionManager.getInstance().getAction(Constants.VIEW_GRADLE_TEST_REPORT_ACTION_ID);
                            group.add(viewTestReport);
                            group.addSeparator();
                        }
                        AnAction startAction = ActionManager.getInstance().getAction(Constants.LIBERTY_DEV_START_ACTION_ID);
                        group.add(startAction);
                        if (libertyNode.isValidContainerVersion()) {
                            AnAction customStartAction = ActionManager.getInstance().getAction(Constants.LIBERTY_DEV_START_CONTAINER_ACTION_ID);
                            group.add(customStartAction);
                        }
                        AnAction customStartAction = ActionManager.getInstance().getAction(Constants.LIBERTY_DEV_CUSTOM_START_ACTION_ID);
                        group.add(customStartAction);
                        AnAction stopAction = ActionManager.getInstance().getAction(Constants.LIBERTY_DEV_STOP_ACTION_ID);
                        group.add(stopAction);
                        AnAction runTestsAction = ActionManager.getInstance().getAction(Constants.LIBERTY_DEV_TESTS_ACTION_ID);
                        group.add(runTestsAction);

                        ActionPopupMenu menu = ActionManager.getInstance().createActionPopupMenu(ActionPlaces.TOOLWINDOW_POPUP, group);

                        menu.setDataContext(() -> SimpleDataContext.builder()
                                .add(CommonDataKeys.PROJECT, libertyNode.getProject())
                                .add(Constants.LIBERTY_BUILD_FILE_DATAKEY, libertyNode.getFilePath()).build());

                        menu.getComponent().show(comp, x, y);
                    }
                }
            }
        });

        DoubleClickListener doubleClickListener = new DoubleClickListener() {
            @Override
            protected boolean onDoubleClick(MouseEvent event) {
                executeAction(tree);
                return false;
            }
        };
        doubleClickListener.installOn(tree);

        tree.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                    executeAction(tree);
                }
            }
        });

        // set tree icons and colours
        LibertyTreeRenderer libertyRenderer = new LibertyTreeRenderer(backgroundColor);
        tree.setCellRenderer(libertyRenderer);
        ToolTipManager.sharedInstance().registerComponent(tree);
        repaintOnStateChange(project, tree);
        return tree;
    }

    /**
     * Repaints the tree when a module changes state, so the state indicators and tooltips stay current.
     * The tree is only weakly referenced: once the tool window is refreshed and the old tree is
     * garbage collected, the subscription ends itself.
     */
    private static void repaintOnStateChange(Project project, Tree tree) {
        WeakReference<Tree> treeRef = new WeakReference<>(tree);
        // advances the spinner of the modules that are starting; only runs while one is starting
        Timer spinner = new Timer(200, null);
        spinner.addActionListener(e -> {
            Tree current = treeRef.get();
            if (current == null || project.isDisposed() || !isAnyModuleStarting(project)) {
                spinner.stop();
                return;
            }
            LibertyModuleStateIcon.advanceProgressFrame();
            current.repaint();
        });
        MessageBusConnection connection = project.getMessageBus().connect(LibertyToolPluginDisposable.getInstance(project));
        connection.subscribe(LibertyModuleStateListener.TOPIC, module -> {
            Tree current = treeRef.get();
            if (current == null) {
                connection.disconnect();
                return;
            }
            ApplicationManager.getApplication().invokeLater(() -> {
                current.repaint();
                if (!spinner.isRunning() && isAnyModuleStarting(project)) {
                    spinner.start();
                }
            }, ModalityState.any());
        });
    }

    private static boolean isAnyModuleStarting(Project project) {
        return LibertyModules.getInstance().getLibertyModules(project).stream()
                .anyMatch(m -> m.getAppState() == LibertyModule.AppState.STARTING);
    }

    /**
     * Recursively populates a Liberty module node in the dashboard tree.
     * If the module is an aggregator (parent of other Liberty modules), its child module nodes
     * are created, sorted alphabetically by name, and recursively populated under it.
     * Otherwise, dev mode action nodes (Start, Stop, Run tests, Test reports, etc.) are attached
     * directly to the leaf module node.
     *
     * @param moduleNode the tree node representing the Liberty module
     * @param projectMap map to store project build file and project type settings for action execution
     */
    private static void populateModuleNode(LibertyModuleNode moduleNode, HashMap<String, ArrayList<Object>> projectMap) {
        LibertyModule libertyModule = moduleNode.getLibertyModule();
        ArrayList<Object> settings = new ArrayList<>();
        settings.add(libertyModule.getBuildFile());
        settings.add(libertyModule.getProjectType());
        projectMap.put(libertyModule.getName(), settings);

        if (libertyModule.isParentOfLibertyModule()) {
            List<LibertyModule> childModules = new ArrayList<>(libertyModule.getChildLibertyModules());
            childModules.sort(Comparator.comparing(LibertyModule::getName));
            for (LibertyModule childModule : childModules) {
                LibertyModuleNode childNode = new LibertyModuleNode(childModule);
                moduleNode.add(childNode);
                populateModuleNode(childNode, projectMap);
            }
        } else {
            // ordered to align with IntelliJ's right-click menu
            moduleNode.add(new LibertyActionNode(Constants.LIBERTY_DEV_START, libertyModule));
            boolean validContainerVersion = libertyModule.isValidContainerVersion();
            if (validContainerVersion) {
                moduleNode.add(new LibertyActionNode(Constants.LIBERTY_DEV_START_CONTAINER, libertyModule));
            }
            moduleNode.add(new LibertyActionNode(Constants.LIBERTY_DEV_CUSTOM_START, libertyModule));
            moduleNode.add(new LibertyActionNode(Constants.LIBERTY_DEV_STOP, libertyModule));
            moduleNode.add(new LibertyActionNode(Constants.LIBERTY_DEV_TESTS, libertyModule));
            if (libertyModule.getProjectType().equals(Constants.ProjectType.LIBERTY_MAVEN_PROJECT)) {
                moduleNode.add(new LibertyActionNode(Constants.VIEW_INTEGRATION_TEST_REPORT, libertyModule));
                moduleNode.add(new LibertyActionNode(Constants.VIEW_UNIT_TEST_REPORT, libertyModule));
            } else {
                moduleNode.add(new LibertyActionNode(Constants.VIEW_GRADLE_TEST_REPORT, libertyModule));
            }
        }
    }

    static class LibertyTreeRenderer extends DefaultTreeCellRenderer {
        public LibertyTreeRenderer(Color backgroundColor) {
            setBackgroundNonSelectionColor(backgroundColor);
        }

        public Component getTreeCellRendererComponent(
                JTree tree,
                Object value,
                boolean sel,
                boolean expanded,
                boolean leaf,
                int row,
                boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, sel, expanded, leaf, row, hasFocus);

            if (value instanceof LibertyActionNode) {
                setIcon(LibertyPluginIcons.IntelliJGear);
                return this;
            }

            // Every module shows its state. Only aggregator and standalone modules also show the
            // Maven or Gradle icon; child modules take the build type of their aggregator.
            if (value instanceof LibertyModuleNode moduleNode) {
                LibertyModule module = moduleNode.getLibertyModule();
                Icon buildIcon = null;
                if (module.getParentModule() == null) {
                    if (moduleNode.isGradleProjectType()) {
                        buildIcon = LibertyPluginIcons.gradleIcon;
                    } else if (moduleNode.isMavenProjectType()) {
                        buildIcon = LibertyPluginIcons.mavenIcon;
                    } else {
                        buildIcon = LibertyPluginIcons.libertyIcon;
                    }
                }
                setIcon(LibertyModuleStateIcon.getIcon(module, buildIcon));
                setToolTipText(LibertyModuleStateIcon.getTooltip(module));
            } else {
                setToolTipText(null);
            }

            return this;
        }
    }

    private static void executeAction(Tree tree) {
        final TreePath path = tree.getSelectionPath();
        Object node = (path != null) ? path.getLastPathComponent() : null;
        if (node instanceof LibertyActionNode) {
            ActionManager am = ActionManager.getInstance();
            String actionNodeName = ((LibertyActionNode) node).getName();
            LOGGER.debug("Selected: " + actionNodeName);

            // calls action on double click
            String actionId = Constants.FULL_ACTIONS_MAP.get(actionNodeName);
            if (actionId == null) {
                LOGGER.error("Could not find action ID for action name: " + actionNodeName);
            }
            LibertyGeneralAction action = (LibertyGeneralAction) am.getAction(actionId);
            if (action != null) {
                DataContext dataContext = buildDataContext(tree);
                AnActionEvent event = new AnActionEvent(dataContext,
                        new Presentation(), ActionPlaces.UNKNOWN, ActionUiKind.NONE, null,
                        0, am);
                ActionUtil.performActionDumbAwareWithCallbacks(action, event);
            }
        }
    }

    /**
     * Builds a DataContext for the given tree that includes data from the TreeDataProvider
     * stored as a client property. This is necessary because UiDataProvider.wrapComponent
     * is not resolved by DataManager.getDataContext(component).
     */
    public static DataContext buildDataContext(Tree tree) {
        TreeDataProvider provider = (TreeDataProvider) tree.getClientProperty(Constants.LIBERTY_TREE_DATA_PROVIDER_KEY);
        if (provider == null) {
            return DataManager.getInstance().getDataContext(tree);
        }
        return SimpleDataContext.builder()
                .setParent(DataManager.getInstance().getDataContext(tree))
                .add(Constants.LIBERTY_BUILD_FILE_DATAKEY, provider.currentFile)
                .add(Constants.LIBERTY_PROJECT_NAME, provider.projectName)
                .add(Constants.LIBERTY_PROJECT_TYPE, provider.projectType)
                .add(Constants.LIBERTY_PROJECT_MAP, provider.map)
                .build();
    }
}
