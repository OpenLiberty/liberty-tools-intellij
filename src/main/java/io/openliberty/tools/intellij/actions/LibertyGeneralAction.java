/*******************************************************************************
 * Copyright (c) 2020, 2026 IBM Corporation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package io.openliberty.tools.intellij.actions;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import io.openliberty.tools.intellij.LibertyModule;
import io.openliberty.tools.intellij.LibertyModules;
import io.openliberty.tools.intellij.LibertyPluginIcons;
import io.openliberty.tools.intellij.util.Constants;
import io.openliberty.tools.intellij.util.LibertyProjectUtil;
import io.openliberty.tools.intellij.util.LocalizedResourceUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.plugins.terminal.ShellTerminalWidget;
import org.jetbrains.plugins.terminal.TerminalToolWindowManager;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

public abstract class LibertyGeneralAction extends AnAction {
    protected static final Logger LOGGER = Logger.getInstance(LibertyGeneralAction.class);

    public enum ModuleStateFilter {
        ALL,
        ACTIVE,
        INACTIVE
    }

    private static final Map<String, List<String>> lastSelections = new ConcurrentHashMap<>();

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        // Schedule actions on the event dispatching thread.
        // See: https://plugins.jetbrains.com/docs/intellij/basic-action-system.html#principal-implementation-overrides.
        return ActionUpdateThread.EDT;
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        String actionCmd = getActionCommandName();
        Project project = e.getProject();
        if (project == null) {
            // TODO prompt user to select project
            String msg = LocalizedResourceUtil.getMessage("liberty.project.does.not.resolve", actionCmd);
            notifyError(msg, project);
            LOGGER.warn(msg);
            return;
        }

        // Obtain the liberty module associated to the current action.
        LibertyModule libertyModule = null;
        //Using DataKey instead of a string because the getData(String) method is deprecated
        // and does not work as expected in IntelliJ 2024.2 and later versions.
        // This ensures compatibility and proper retrieval of the build file across all supported versions.
        VirtualFile buildFile = e.getDataContext().getData(Constants.LIBERTY_BUILD_FILE_DATAKEY);
        if (buildFile != null) {
            // The action is being driven from the project drop-down tree menu or from the project context menu.
            libertyModule = LibertyModules.getInstance().getLibertyModule(buildFile);
        } else {
            // The action is being driven from the shift-shift dialog.
            List<LibertyModule> libertyModules = LibertyModules.getInstance().getLibertyModules(project, getSupportedProjectTypes());
            if (!libertyModules.isEmpty()) {
                if (libertyModules.size() == 1) {
                    libertyModule = libertyModules.get(0);
                } else {
                    // projectNames can contain entries that are of the same name if there are two
                    // or more projects found using the same name but differentiated by existing in separate
                    // project folders.
                    final String[] projectNames = toProjectNames(libertyModules);

                    // tooltip strings will appear when user hovers over one of the projects in the dialog list
                    // they will display the fully qualified path to the build file so that users can
                    // differentiate in the case of same named application names in the chooser list
                    final String[] projectNamesTooltips = toProjectNamesTooltips(libertyModules);

                    // Create a Chooser Dialog for multiple projects. User can select which one they
                    // are interested in from list
                    LibertyProjectChooserDialog libertyChooserDiag = new LibertyProjectChooserDialog(
                            project,
                            LocalizedResourceUtil.getMessage("liberty.project.file.selection.dialog.message", actionCmd),
                            LocalizedResourceUtil.getMessage("liberty.project.file.selection.dialog.title"),
                            LibertyPluginIcons.libertyIcon_40,
                            projectNames,
                            projectNamesTooltips,
                            projectNames[0]);
                    libertyChooserDiag.show();
                    final int ret = libertyChooserDiag.getSelectedIndex();

                    if (ret >= 0 && ret < libertyModules.size()) {
                        libertyModule = libertyModules.get(ret);
                    } else {
                        // The user pressed cancel on the dialog. No need to show an error message.
                        return;
                    }
                }
            }
        }

        // If the module associated with this action could not be found, deliver error message.
        if (libertyModule == null) {
            String msg = LocalizedResourceUtil.getMessage("liberty.build.file.does.not.resolve", actionCmd, project.getName());
            notifyError(msg, project);
            LOGGER.warn(msg);
            return;
        }

        List<LibertyModule> targetModules = resolveCommandTargets(project, libertyModule, getExpectedModuleState(), isMultiSelectSupported(), actionCmd);
        if (targetModules.isEmpty()) {
            return;
        }

        for (LibertyModule targetModule : targetModules) {
            Constants.ProjectType targetProjectType = targetModule.getProjectType();
            if (targetProjectType == null) {
                String msg = LocalizedResourceUtil.getMessage("liberty.project.type.invalid", actionCmd, targetModule.getName());
                notifyError(msg, project);
                LOGGER.warn(msg);
                continue;
            }
            executeLibertyAction(targetModule);
        }
    }

    /**
     * Resolves the target module or modules for this action.
     *
     * <p>For non-aggregator projects or actions that allow direct targets, the project itself
     * is returned as a single-element list without showing any dialog.</p>
     *
     * <p>For aggregator projects with exactly one eligible child, that child is returned
     * directly without showing any dialog.</p>
     *
     * <p>For aggregator projects with multiple eligible children, a selection dialog is shown.</p>
     *
     * @param project             current project
     * @param projectModel        the module on which the action was invoked
     * @param expectedModuleState state filter applied to candidate child modules
     * @param multiSelect         true to allow selecting multiple modules; false for single selection
     * @param actionCmd           action command name for dialog title and messages
     * @return list of resolved target modules, or empty list if cancelled / none qualify
     */
    public List<LibertyModule> resolveCommandTargets(Project project, LibertyModule projectModel,
                                                     ModuleStateFilter expectedModuleState,
                                                     boolean multiSelect, String actionCmd) {
        if (!projectModel.isParentOfLibertyModule() || isDirectTargetAllowed()) {
            return Collections.singletonList(projectModel);
        }

        List<LibertyModule> allLibertyChildren = findLibertyDescendants(projectModel);

        final List<LibertyModule> childModules;
        if (expectedModuleState == ModuleStateFilter.ACTIVE) {
            List<LibertyModule> activeChildren = new ArrayList<>();
            for (LibertyModule child : allLibertyChildren) {
                if (isModuleRunning(child)) {
                    activeChildren.add(child);
                }
            }
            if (!allLibertyChildren.isEmpty() && activeChildren.isEmpty()) {
                String msg = LocalizedResourceUtil.getMessage("no.active.liberty.modules.found", actionCmd, projectModel.getName());
                notifyError(msg, project);
                LOGGER.warn(msg);
                return Collections.emptyList();
            }
            childModules = activeChildren;
        } else if (expectedModuleState == ModuleStateFilter.INACTIVE) {
            List<LibertyModule> inactiveChildren = new ArrayList<>();
            for (LibertyModule child : allLibertyChildren) {
                if (!isModuleRunning(child)) {
                    inactiveChildren.add(child);
                }
            }
            if (!allLibertyChildren.isEmpty() && inactiveChildren.isEmpty()) {
                String msg = LocalizedResourceUtil.getMessage("no.inactive.liberty.modules.found", actionCmd, projectModel.getName());
                notifyError(msg, project);
                LOGGER.warn(msg);
                return Collections.emptyList();
            }
            childModules = inactiveChildren;
        } else {
            childModules = new ArrayList<>(allLibertyChildren);
        }

        if (childModules.isEmpty()) {
            String msg = LocalizedResourceUtil.getMessage("no.liberty.modules.found", actionCmd, projectModel.getName());
            notifyError(msg, project);
            LOGGER.warn(msg);
            return Collections.emptyList();
        }

        childModules.sort(Comparator.comparing(LibertyModule::getName));

        if (childModules.size() == 1) {
            return childModules;
        }

        String dialogMessage = multiSelect
                ? LocalizedResourceUtil.getMessage("select.modules.description")
                : LocalizedResourceUtil.getMessage("select.module.description");

        String aggregatorKey = projectModel.getBuildFile() != null ? projectModel.getBuildFile().getPath() : projectModel.getName();
        List<String> savedNames = multiSelect ? lastSelections.getOrDefault(aggregatorKey, Collections.emptyList()) : Collections.emptyList();

        LibertyModuleSelectionDialog dialog = new LibertyModuleSelectionDialog(project, actionCmd, dialogMessage, childModules, multiSelect, savedNames);
        if (dialog.showAndGet()) {
            List<LibertyModule> selected = dialog.getSelectedModules();
            if (multiSelect && !selected.isEmpty()) {
                List<String> confirmedNames = selected.stream().map(LibertyModule::getName).toList();
                lastSelections.put(aggregatorKey, confirmedNames);
            }
            return selected;
        }

        return Collections.emptyList();
    }

    /**
     * Resolves single target module for viewing test reports under an aggregator project.
     *
     * @param project      current project
     * @param projectModel the module on which the action was invoked
     * @param actionCmd    action command name
     * @param reportFilter predicate to test if a module has the required test report
     * @return list of resolved target modules, or empty list if cancelled / none qualify
     */
    protected List<LibertyModule> resolveTestReportTargets(Project project, LibertyModule projectModel,
                                                          String actionCmd, Predicate<LibertyModule> reportFilter) {
        if (!projectModel.isParentOfLibertyModule()) {
            return Collections.singletonList(projectModel);
        }

        List<LibertyModule> allLibertyChildren = findLibertyDescendants(projectModel);
        List<LibertyModule> childrenWithReports = allLibertyChildren.stream()
                .filter(reportFilter)
                .sorted(Comparator.comparing(LibertyModule::getName))
                .toList();

        if (childrenWithReports.isEmpty()) {
            String msg = LocalizedResourceUtil.getMessage("no.test.reports.found", actionCmd, projectModel.getName());
            notifyError(msg, project);
            LOGGER.warn(msg);
            return Collections.emptyList();
        }

        if (childrenWithReports.size() == 1) {
            return childrenWithReports;
        }

        String dialogMessage = LocalizedResourceUtil.getMessage("select.module.for.test.report.description");
        LibertyModuleSelectionDialog dialog = new LibertyModuleSelectionDialog(project, actionCmd, dialogMessage, childrenWithReports, false);
        if (dialog.showAndGet()) {
            return dialog.getSelectedModules();
        }
        return Collections.emptyList();
    }

    /**
     * Collects all leaf Liberty descendant modules under the given module hierarchy.
     */
    public static List<LibertyModule> findLibertyDescendants(LibertyModule module) {
        List<LibertyModule> descendants = new ArrayList<>();
        collectLibertyDescendants(module, descendants);
        return descendants;
    }

    private static void collectLibertyDescendants(LibertyModule module, List<LibertyModule> result) {
        for (LibertyModule child : module.getChildLibertyModules()) {
            if (child.isParentOfLibertyModule()) {
                collectLibertyDescendants(child, result);
            } else {
                result.add(child);
            }
        }
    }

    /**
     * Checks whether the given Liberty module is currently running.
     */
    public static boolean isModuleRunning(LibertyModule module) {
        if (module.getAppState() == LibertyModule.AppState.RUNNING || module.getAppState() == LibertyModule.AppState.STARTING) {
            return true;
        }
        Project project = module.getProject();
        if (project != null && !project.isDisposed()) {
            TerminalToolWindowManager mgr = TerminalToolWindowManager.getInstance(project);
            ShellTerminalWidget widget = LibertyProjectUtil.getTerminalWidget(module, mgr);
            if (widget != null) {
                try {
                    return computeOffEdt(widget::hasRunningCommands);
                } catch (Exception e) {
                    LOGGER.debug(e);
                }
            }
        }
        return false;
    }

    /**
     * Returns the expected module state filter for candidate modules.
     */
    protected ModuleStateFilter getExpectedModuleState() {
        return ModuleStateFilter.ALL;
    }

    /**
     * Returns whether this action supports selecting multiple modules in multi-module mode.
     */
    protected boolean isMultiSelectSupported() {
        return false;
    }

    /**
     * Returns whether this action directly applies to aggregator modules without prompting for children.
     */
    protected boolean isDirectTargetAllowed() {
        return false;
    }

    /* Returns project type(s) applicable to this action. */
    protected List<Constants.ProjectType> getSupportedProjectTypes() {
        return Arrays.asList(Constants.ProjectType.LIBERTY_MAVEN_PROJECT, Constants.ProjectType.LIBERTY_GRADLE_PROJECT);
    }

    protected final String[] toProjectNames(@NotNull List<LibertyModule> list) {
        return toArray(list, item -> {
            // We need a differentiator for the Shift-Shift Dialog Chooser in the event two projects have the
            // same name. get the build dir name where the build file resides to be that differentiator.
            String parentFolderName = item.getBuildFile().getParent().getName();

            // Use the parent folder name as a differentiator - add it to the string entry as
            // part of the project name
            // Entry in list will be of the form: "<app-name> : <buildfile parent folder>"
            return item.getName() + ": " + parentFolderName;
        });
    }

    protected final String[] toProjectNamesTooltips(@NotNull List<LibertyModule> list) {
        return toArray(list, item -> String.valueOf(item.getBuildFile().toNioPath()));
    }

    private String[] toArray(@NotNull List<LibertyModule> list, @NotNull Function<LibertyModule, String> mapper) {
        return list.stream().map(mapper).toArray(String[]::new);
    }

    /**
     * Displays error message dialog to user
     *
     * @param errMsg
     */
    protected void notifyError(String errMsg, Project project) {
        Notification notif = new Notification(Constants.LIBERTY_DEV_DASHBOARD_ID,
                LocalizedResourceUtil.getMessage("liberty.action.cannot.start"), errMsg, NotificationType.WARNING);
        notif.setIcon(LibertyPluginIcons.libertyIcon);
        Notifications.Bus.notify(notif, project);
    }

    /**
     * Returns the Terminal widget for the corresponding Liberty module
     *
     * @param createWidget create Terminal widget if it does not already exist
     * @return ShellTerminalWidget
     */
    protected ShellTerminalWidget getTerminalWidgetWithFocus(boolean createWidget, Project project, VirtualFile buildFile, String actionCmd) {
        LibertyModule libertyModule = LibertyModules.getInstance().getLibertyModule(buildFile);
        TerminalToolWindowManager terminalToolWindowManager = TerminalToolWindowManager.getInstance(project);
        // look for existing terminal tab
        ShellTerminalWidget existingWidget = LibertyProjectUtil.getTerminalWidget(libertyModule, terminalToolWindowManager);
        // look for creating new terminal tab
        ShellTerminalWidget widget = LibertyProjectUtil.getTerminalWidget(project, libertyModule, createWidget, terminalToolWindowManager, existingWidget);
        // Set Focus to existing terminal widget
        LibertyProjectUtil.setFocusToWidget(project, existingWidget);

        // Shows error for actions where terminal widget does not exist or action requires a terminal to already exist and expects "Start" to be running
        // hasRunningCommands() must not be called from the EDT (asserted since IntelliJ 2026.1)
        if (widget == null || (!createWidget && !computeOffEdt(widget::hasRunningCommands))) {
            String msg;
            if (createWidget) {
                msg = LocalizedResourceUtil.getMessage("liberty.terminal.cannot.resolve", actionCmd, project.getName());
            } else {
                msg = LocalizedResourceUtil.getMessage("liberty.dev.not.started.notification.content", actionCmd, project.getName(), System.lineSeparator());
            }
            notifyError(msg, project);
            LOGGER.warn(msg);
            return null;
        }
        return widget;
    }

    /**
     * Processes the action associated with the specified Liberty module.
     *
     * @param libertyModule The Liberty module object on which the action is processed.
     */
    protected abstract void executeLibertyAction(LibertyModule libertyModule);

    /**
     * Returns the name of the action command being processed.
     *
     * @return The string representation of the action command being processed.
     */
    protected abstract String getActionCommandName();

    /**
     * Runs the given supplier on a pooled thread and blocks for the result.
     * Use this to call APIs that assert they must not be called from the EDT.
     *
     * Method assisted by IBM Bob
     */
    public static <T> T computeOffEdt(Supplier<T> supplier) {
        Future<T> future = ApplicationManager.getApplication().executeOnPooledThread(supplier::get);
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProcessCanceledException(e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            throw new RuntimeException(cause != null ? cause : e);
        }
    }
}
