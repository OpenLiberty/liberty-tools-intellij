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

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import io.openliberty.tools.intellij.LibertyModule;
import io.openliberty.tools.intellij.util.*;
import static io.openliberty.tools.intellij.util.Constants.ProjectType.*;
import static io.openliberty.tools.intellij.util.Constants.*;
import org.jetbrains.plugins.terminal.ShellTerminalWidget;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runs the dev mode start command on the corresponding Liberty module.
 */
public class LibertyDevStartAction extends LibertyGeneralAction {

    /**
     * Sockets holding OS-assigned debug ports reserved for modules started together in one batch.
     * The Liberty plugin binds a debug port (default 7777) on every start, so without distinct ports
     * the second and later modules fail with "Address already in use".
     */
    private final Map<LibertyModule, ServerSocket> debugPortReservations = new ConcurrentHashMap<>();

    /**
     * Returns the name of the action command being processed.
     *
     * @return The name of the action command being processed.
     */
    protected String getActionCommandName() {
        return LocalizedResourceUtil.getMessage("start.liberty.dev");
    }

    @Override
    protected ModuleStateFilter getExpectedModuleState() {
        return ModuleStateFilter.INACTIVE;
    }

    @Override
    protected boolean isMultiSelectSupported() {
        return true;
    }

    @Override
    protected void beforeExecuteTargets(List<LibertyModule> targetModules) {
        if (targetModules.size() < 2) {
            return;
        }
        for (LibertyModule module : targetModules) {
            // Modules started in debug mode already get their own debug port.
            if (module.isDebugMode()) {
                continue;
            }
            try {
                debugPortReservations.put(module, new ServerSocket(0));
            } catch (IOException e) {
                LOGGER.warn("Failed to reserve a debug port for " + module.getName() + ". Using the plugin default.", e);
            }
        }
    }

    /**
     * Releases the debug port reserved for the module, so that the Liberty server can bind it.
     *
     * @return the reserved port, or -1 if none was reserved
     */
    private int consumeDebugPortReservation(LibertyModule libertyModule) {
        ServerSocket socket = debugPortReservations.remove(libertyModule);
        if (socket == null) {
            return -1;
        }
        int port = socket.getLocalPort();
        try {
            socket.close();
        } catch (IOException e) {
            LOGGER.debug("Failed to close the debug port reservation socket for " + libertyModule.getName(), e);
        }
        return port;
    }

    @Override
    protected void executeLibertyAction(LibertyModule libertyModule) {
        runInTerminal(libertyModule, false);
    }

    protected void runInTerminal(LibertyModule libertyModule, boolean runInContainer) {
        // Always release the reservation, even if the start is abandoned below.
        int reservedDebugPort = consumeDebugPortReservation(libertyModule);
        Project project = libertyModule.getProject();
        VirtualFile buildFile = libertyModule.getBuildFile();
        Constants.ProjectType projectType = libertyModule.getProjectType();
        ShellTerminalWidget widget = getTerminalWidgetWithFocus(true, project, buildFile, getActionCommandName());
        if (widget == null) {
            return;
        }

        String startCmd;
        int debugPort = -1;
        DebugModeHandler debugHandler = new DebugModeHandler();
        String buildSettingsCmd;
        try {
            // Submodules run from the aggregator/root project, so resolve the wrapper from there
            LibertyModule parentModule = libertyModule.getParentModule();
            VirtualFile settingsBuildFile = parentModule != null && parentModule.getBuildFile() != null ? parentModule.getBuildFile() : buildFile;
            if(projectType.equals(LIBERTY_MAVEN_PROJECT)) {
                buildSettingsCmd = LibertyMavenUtil.getMavenSettingsCmd(project, settingsBuildFile);
            } else {
                buildSettingsCmd = LibertyGradleUtil.getGradleSettingsCmd(project, settingsBuildFile);
            }
        } catch (LibertyException ex) {
            // in this case, the settings specified to mvn or gradle are invalid and an error was launched by getMavenSettingsCmd or getGradleSettingsCmd.
            // Log a warning because a Logger.error creates an entry on "IDE Internal Errors", which we do not want.
            LOGGER.warn(ex.getMessage());
            notifyError(ex.getTranslatedMessage(), project);
            return;
        }

        // For Maven multi-module projects, append the module selector (-pl :artifactId -am) and
        // run from the aggregator directory. For all other cases, behaviour is unchanged.
        String mavenModuleArgs = projectType.equals(LIBERTY_MAVEN_PROJECT)
                ? LibertyMavenUtil.getMavenModuleArgs(libertyModule) : "";

        // Handle Liberty Explorer (dashboard) Start action
        // Also handle Start... action when LibertyRunConfiguration calls this
        // For Gradle submodules the task is qualified with the project path (e.g. :war:libertyDev).
        String gradleStartCmd = " " + LibertyGradleUtil.getGradleTask(libertyModule, LIBERTY_GRADLE_START_CMD.trim()) + " ";
        String gradleStartContainerCmd = " " + LibertyGradleUtil.getGradleTask(libertyModule, LIBERTY_GRADLE_START_CONTAINER_CMD.trim()) + " ";
        String start = buildSettingsCmd + (projectType.equals(LIBERTY_MAVEN_PROJECT) ? LIBERTY_MAVEN_START_CMD : gradleStartCmd) + mavenModuleArgs;
        String startInContainer = buildSettingsCmd + (projectType.equals(LIBERTY_MAVEN_PROJECT) ? LIBERTY_MAVEN_START_CONTAINER_CMD : gradleStartContainerCmd) + mavenModuleArgs;
        if (runInContainer) {
            startCmd = startInContainer;
        } else if (libertyModule.isCustom()) {
            startCmd = libertyModule.runInContainer() ? startInContainer : start;
            startCmd += " " + libertyModule.getCustomStartParams();
        } else {
            startCmd = start;
        }
        if (libertyModule.isDebugMode()) {
            try {
                String debugParam = projectType.equals(LIBERTY_MAVEN_PROJECT) ? LIBERTY_MAVEN_DEBUG_PARAM : LIBERTY_GRADLE_DEBUG_PARAM;
                debugPort = debugHandler.getDebugPort(libertyModule);
                String debugStr = debugParam + debugPort;
                // do not append if debug port is already specified as part of start command
                if (!startCmd.contains(debugStr)) {
                    startCmd += " " + debugParam + debugPort;
                }
            } catch (IOException e) {
                String msg = LocalizedResourceUtil.getMessage("liberty.debug.port.unresolved", getActionCommandName(), project.getName());
                notifyError(msg, project);
                LOGGER.error(msg);
            }
        } else if (reservedDebugPort != -1) {
            String debugParam = projectType.equals(LIBERTY_MAVEN_PROJECT) ? LIBERTY_MAVEN_DEBUG_PARAM : LIBERTY_GRADLE_DEBUG_PARAM;
            // do not append if a debug port is already specified as part of the start command
            if (!startCmd.contains(debugParam)) {
                startCmd += " " + debugParam + reservedDebugPort;
            }
        }

        // Do not use the custom parameters in the future unless we get here via the run configuration dialog
        libertyModule.setUseCustom(false);
        // For Maven submodules, cd to the aggregator directory; for all others use the module's own directory.
        String executionDir;
        if (projectType.equals(LIBERTY_MAVEN_PROJECT)) {
            executionDir = LibertyMavenUtil.getMavenExecutionDir(libertyModule);
            if (executionDir == null) {
                String msg = String.format("Unable to %s: could not determine the execution directory for %s.",
                        getActionCommandName(), libertyModule.getName());
                notifyError(msg, project);
                LOGGER.error(msg);
                return;
            }
        } else {
            executionDir = LibertyGradleUtil.getGradleExecutionDir(libertyModule);
        }
        String cdToProjectCmd = "cd \"" + executionDir + "\"";
        // Start watching before the command is sent so the terminal baseline excludes output of previous runs
        LibertyTerminalOutputWatcher.watchStart(libertyModule, widget);
        LibertyActionUtil.executeCommand(widget, cdToProjectCmd, startCmd);
        if (libertyModule.isDebugMode() && debugPort != -1) {
            // Create remote configuration to attach debugger
            debugHandler.createAndRunDebugConfiguration(libertyModule, debugPort);
            libertyModule.setDebugMode(false);
        }
    }
}