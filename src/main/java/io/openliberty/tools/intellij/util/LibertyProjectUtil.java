/*******************************************************************************
 * Copyright (c) 2020, 2026 IBM Corporation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package io.openliberty.tools.intellij.util;

import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.application.ApplicationInfo;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.terminal.JBTerminalWidget;
import com.intellij.terminal.ui.TerminalWidget;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentManager;
import com.sun.istack.Nullable;
import io.openliberty.tools.intellij.LibertyModule;
import io.openliberty.tools.intellij.LibertyModules;
import io.openliberty.tools.intellij.LibertyProjectSettings;
import org.jetbrains.plugins.terminal.ShellTerminalWidget;
import org.jetbrains.plugins.terminal.TerminalToolWindowManager;
import org.xml.sax.SAXException;

import javax.xml.parsers.ParserConfigurationException;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutionException;

public class LibertyProjectUtil {
    private static Logger LOGGER = Logger.getInstance(LibertyProjectUtil.class);

    /**
     * Directory names that are build-output folders and should never be scanned
     * for Liberty build files.  A build file found anywhere under a directory
     * with one of these names is considered a generated copy, not a source file.
     */
    private static final Set<String> EXCLUDED_DIR_NAMES = Set.of("target", "bin", "classes", "build");

    enum BuildFileFilter {
        ADDABLE {
            public boolean matches(Project project, BuildFile buildFile, VirtualFile virtualFile) {
                return !LIST.matches(project, buildFile, virtualFile);
            }
        },
        REMOVABLE {
            public boolean matches(Project project, BuildFile buildFile, VirtualFile virtualFile) {
                return isCustomLibertyProject(project, virtualFile) && !(buildFile.isValidBuildFile() || isLibertyProject(virtualFile));
            }
        },
        LIST {
            public boolean matches(Project project, BuildFile buildFile, VirtualFile virtualFile) {
                return buildFile.isValidBuildFile() || isLibertyProject(virtualFile) || isCustomLibertyProject(project, virtualFile);
            }
        };
        public abstract boolean matches(Project project, BuildFile buildFile, VirtualFile virtualFile);
    }

    /** REVISIT: In memory collection of Liberty projects but need to persist. **/
    private static final Set<String> customLibertyProjects = Collections.synchronizedSet(new HashSet<>());

    @Nullable
    public static Project getProject(DataContext context) {
        return CommonDataKeys.PROJECT.getData(context);
    }

    public static void addCustomLibertyProject(LibertyModule libertyModule) {
        final String path = libertyModule.getBuildFile().getPath();
        if (path != null) {
            final LibertyProjectSettings state = LibertyProjectSettings.getInstance(libertyModule.getProject());
            state.getCustomLibertyProjects().add(path);
            LibertyModules.getInstance().addLibertyModule(libertyModule);
        }
    }

    public static void removeCustomLibertyProject(LibertyModule libertyModule) {
        final LibertyProjectSettings state = LibertyProjectSettings.getInstance(libertyModule.getProject());
        state.getCustomLibertyProjects().remove(libertyModule.getBuildFile().getPath());
        LibertyModules.getInstance().removeLibertyModule(libertyModule);
    }

    public static boolean isCustomLibertyProject(Project project, VirtualFile buildFile) {
        final LibertyProjectSettings state = LibertyProjectSettings.getInstance(project);
        return state.getCustomLibertyProjects().contains(buildFile.getPath());
    }

    /**
     * Returns a list of valid Gradle build files in the project
     * @param project
     * @return ArrayList of BuildFiles
     */
    public static ArrayList<BuildFile> getGradleBuildFiles(Project project) throws IOException, SAXException, ParserConfigurationException {
        return getBuildFiles(project, Constants.ProjectType.LIBERTY_GRADLE_PROJECT, BuildFileFilter.LIST);
    }

    /**
     * Returns a list of valid Maven build files in the project
     * @param project
     * @return ArrayList of BuildFiles
     */
    public static ArrayList<BuildFile> getMavenBuildFiles(Project project) throws IOException, SAXException, ParserConfigurationException {
        return getBuildFiles(project, Constants.ProjectType.LIBERTY_MAVEN_PROJECT, BuildFileFilter.LIST);
    }

    /**
     * Returns a list of Gradle build files in the project that can be added as Liberty projects
     * @param project
     * @return ArrayList of BuildFiles
     */
    public static ArrayList<BuildFile> getAddableGradleBuildFiles(Project project) throws IOException, SAXException, ParserConfigurationException {
        return getBuildFiles(project, Constants.ProjectType.LIBERTY_GRADLE_PROJECT, BuildFileFilter.ADDABLE);
    }

    /**
     * Returns a list of Maven build files in the project that can be added as Liberty projects
     * @param project
     * @return ArrayList of BuildFiles
     */
    public static ArrayList<BuildFile> getAddableMavenBuildFiles(Project project) throws IOException, SAXException, ParserConfigurationException {
        return getBuildFiles(project, Constants.ProjectType.LIBERTY_MAVEN_PROJECT, BuildFileFilter.ADDABLE);
    }

    /**
     * Returns a list of Gradle build files in the project that can be removed as Liberty projects
     * @param project
     * @return ArrayList of BuildFiles
     */
    public static ArrayList<BuildFile> getRemovableGradleBuildFiles(Project project) throws IOException, SAXException, ParserConfigurationException {
        return getBuildFiles(project, Constants.ProjectType.LIBERTY_GRADLE_PROJECT, BuildFileFilter.REMOVABLE);
    }

    /**
     * Returns a list of Maven build files in the project that can be removed as Liberty projects
     * @param project
     * @return ArrayList of BuildFiles
     */
    public static ArrayList<BuildFile> getRemovableMavenBuildFiles(Project project) throws IOException, SAXException, ParserConfigurationException {
        return getBuildFiles(project, Constants.ProjectType.LIBERTY_MAVEN_PROJECT, BuildFileFilter.REMOVABLE);
    }

    /**
     * Get the Terminal widget for corresponding Liberty module
     *
     * @param project
     * @param libertyModule
     * @param createWidget  true if a new widget should be created
     * @return ShellTerminalWidget or null if it does not exist
     */
    public static ShellTerminalWidget getTerminalWidget(Project project, LibertyModule libertyModule, boolean createWidget,
                                                        TerminalToolWindowManager terminalToolWindowManager, ShellTerminalWidget widget) {
        // Set Terminal engine to CLASSIC
        if (widget == null && createWidget) {
            if (shouldForceClassicTerminal()) {
                try {
                    Class<?> optionsProviderClass = Class.forName("org.jetbrains.plugins.terminal.TerminalOptionsProvider");
                    Object optionsProviderInstance = optionsProviderClass
                            .getMethod("getInstance")
                            .invoke(null);

                    Class<?> terminalEngineClass = Class.forName("org.jetbrains.plugins.terminal.TerminalEngine");
                    Object classicEngine = Enum.valueOf((Class<Enum>) terminalEngineClass, "CLASSIC");
                    Method setEngineMethod = optionsProviderClass
                            .getMethod("setTerminalEngine", terminalEngineClass);
                    setEngineMethod.invoke(optionsProviderInstance, classicEngine);
                } catch (ClassNotFoundException | NoSuchMethodException |
                         IllegalAccessException | InvocationTargetException e) {
                    LOGGER.debug("Falling back to default terminal engine.", e);
                }
            }

            // create a new terminal tab
            ShellTerminalWidget newTerminal = ShellTerminalWidget.toShellJediTermWidgetOrThrow(
                    terminalToolWindowManager.createShellWidget(project.getBasePath(), libertyModule.getName(),
                            true, true));
            libertyModule.setShellWidget(newTerminal);
            return newTerminal;
        }
        return widget;
    }

    /**
     * Determines whether the IntelliJ terminal engine should be forced to "CLASSIC"
     * Return {@code true} for all IntelliJ versions starting with 2025.1.x,
     *          except for the explicitly excluded versions: 2025.1, 2025.1.1, 2025.1.1.1
     * Return {@code false} for all other versions (e.g., 2024.x and 2025.2+)
     *
     * @return {@code true} if the IDE version requires forcing the "CLASSIC"
     *          terminal engine; {@code false} otherwise.
     */
    private static boolean shouldForceClassicTerminal() {
        ApplicationInfo appInfo = ApplicationInfo.getInstance();
        String fullVersion = appInfo.getFullVersion();

        if (!fullVersion.startsWith("2025.1")) {
            return false;
        }

        // Explicitly exclude safe builds
        Set<String> excluded = Set.of("2025.1", "2025.1.1", "2025.1.1.1");
        return !excluded.contains(fullVersion);
    }

    public static void setFocusToWidget(Project project, ShellTerminalWidget widget) {
        TerminalToolWindowManager manager = TerminalToolWindowManager.getInstance(project);
        ToolWindow toolWindow = manager.getToolWindow();

        if (toolWindow != null && widget != null) {
            ContentManager contentManager = toolWindow.getContentManager();
            Content[] contents = contentManager.getContents();

            int index = 0;
            for (int i = 0; i < contents.length; i++) {
                if (contents[i].getPreferredFocusableComponent().equals(widget)) {
                    index = i;
                    break;
                }
            }
            if (contents.length > 0) {
                Content terminalContent = contents[index];
                contentManager.setSelectedContent(terminalContent);
                terminalContent.getComponent().requestFocus();
            }
        }
    }

    // Search the filename index to find valid build files (Maven and Gradle) for the current project
    private static ArrayList<BuildFile> getBuildFiles(Project project, Constants.ProjectType buildFileType, BuildFileFilter filter) {
        ArrayList<BuildFile> collectedBuildFiles = new ArrayList<BuildFile>();
        Collection<VirtualFile> indexedVFiles;
        if (buildFileType.equals(Constants.ProjectType.LIBERTY_MAVEN_PROJECT)) {
            indexedVFiles = readIndex(project, "pom.xml");
        } else {
            // Groovy and Kotlin DSL build files
            indexedVFiles = readIndex(project, "build.gradle");
            Collection<VirtualFile> kotlinVFiles = readIndex(project, "build.gradle.kts");
            if (kotlinVFiles != null && !kotlinVFiles.isEmpty()) {
                List<VirtualFile> all = new ArrayList<>(indexedVFiles != null ? indexedVFiles : List.of());
                all.addAll(kotlinVFiles);
                indexedVFiles = all;
            }
        }
        if (indexedVFiles != null) {
            for (VirtualFile vFile : indexedVFiles) {
                // Skip build files that live inside build-output directories (e.g. target/, build/)
                if (isBuildOutputFile(vFile)) {
                    continue;
                }
                try {
                    BuildFile buildFile;
                    if (buildFileType.equals(Constants.ProjectType.LIBERTY_MAVEN_PROJECT)) {
                        buildFile = LibertyMavenUtil.validPom(vFile);
                    } else {
                        buildFile = LibertyGradleUtil.validBuildGradle(vFile);
                    }
                    // check if valid pom.xml or build.gradle, or if part of Liberty project
                    if (filter.matches(project, buildFile, vFile)) {
                        if (!buildFile.isValidBuildFile() && isLibertyProject(vFile)) {
                            buildFile.validContainerVersion = true;
                        }
                        buildFile.setBuildFile(vFile);
                        buildFile.setProjectType(buildFileType);
                        collectedBuildFiles.add(buildFile);
                    }
                } catch (Exception e) {
                    LOGGER.error(String.format("Error parsing build file %s", vFile), e.getMessage());
                }
            }
        }
        return collectedBuildFiles;
    }

    /**
     * Returns every {@code pom.xml} in the project, excluding those inside build-output directories.
     * Unlike {@link #getMavenBuildFiles(Project)}, this is not limited to Liberty projects, so it can
     * be used to find aggregator POMs that do not configure the Liberty plugin.
     *
     * @param project the IntelliJ project
     * @return the matching POM files, or an empty list if the index could not be read
     */
    public static List<VirtualFile> getAllPomFiles(Project project) {
        List<VirtualFile> poms = new ArrayList<>();
        Collection<VirtualFile> indexedVFiles = readIndex(project, "pom.xml");
        if (indexedVFiles != null) {
            for (VirtualFile vFile : indexedVFiles) {
                if (!isBuildOutputFile(vFile)) {
                    poms.add(vFile);
                }
            }
        }
        return poms;
    }

    /**
     * Returns every {@code settings.gradle} and {@code settings.gradle.kts} in the project, excluding those
     * inside build-output directories. Used to find Gradle aggregators, which may not have a build file
     * or configure the Liberty plugin.
     *
     * @param project the IntelliJ project
     * @return the matching settings files, or an empty list if the index could not be read
     */
    public static List<VirtualFile> getAllGradleSettingsFiles(Project project) {
        List<VirtualFile> settingsFiles = new ArrayList<>();
        for (String name : new String[]{"settings.gradle", "settings.gradle.kts"}) {
            Collection<VirtualFile> indexedVFiles = readIndex(project, name);
            if (indexedVFiles != null) {
                for (VirtualFile vFile : indexedVFiles) {
                    if (!isBuildOutputFile(vFile)) {
                        settingsFiles.add(vFile);
                    }
                }
            }
        }
        return settingsFiles;
    }

    // Wrap the search for files in a runReadAction() to handle the read action required problem.
    // On the EDT, run it in an executeOnPooledThread() method to handle the slow operations on EDT issue.
    // On any other thread, run it directly: waiting on another pooled thread that needs its own read lock
    // can deadlock when the caller already holds a read lock and a write action is queued.
    private static Collection<VirtualFile> readIndex(Project project, String name) {
        Computable<Collection<VirtualFile>> virtualFilesComputation = () -> FilenameIndex.getVirtualFilesByName(name, GlobalSearchScope.projectScope(project));
        if (!ApplicationManager.getApplication().isDispatchThread()) {
            return ApplicationManager.getApplication().runReadAction(virtualFilesComputation);
        }
        try {
            Callable<Collection<VirtualFile>> readAction = () -> ApplicationManager.getApplication().runReadAction(virtualFilesComputation);
            Future<Collection<VirtualFile>> filesFuture = ApplicationManager.getApplication().executeOnPooledThread(readAction);
            return filesFuture.get();
        } catch (ExecutionException | InterruptedException e) {
            return null;
        }
    }

    /**
     * Returns {@code true} when the given build file resides inside a well-known
     * build-output or generated-sources directory ({@code target/}, {@code bin/},
     * {@code classes/}, {@code build/}).
     *
     * <p>Such files are generated copies of the original and must not be treated as
     * independent Liberty projects.</p>
     *
     * @param buildFile the virtual file to test
     * @return {@code true} if any ancestor directory of {@code buildFile} has a name
     *         listed in {@link #EXCLUDED_DIR_NAMES}
     */
    static boolean isBuildOutputFile(VirtualFile buildFile) {
        VirtualFile parent = buildFile.getParent();
        while (parent != null) {
            if (EXCLUDED_DIR_NAMES.contains(parent.getName())) {
                return true;
            }
            parent = parent.getParent();
        }
        return false;
    }

    /**
     * 
     * @param buildFile maven or gradle build file in the form of PsiFile
     * @return <code>true</code> if the project contains src/main/liberty/config/server.xml relative to the build file; <code>false</code> otherwise
     */
    private static boolean isLibertyProject(VirtualFile buildFile) {
        String rootDir = buildFile.getParent().getPath();
        return new File(rootDir, "src/main/liberty/config/server.xml").exists();
    }

    /**
     * Get the Terminal widget for the corresponding Liberty module. Will check if the Terminal widget
     * exists in the Terminal view.
     *
     * @param libertyModule
     * @param terminalToolWindowManager
     * @return ShellTerminalWidget or null if it does not exist
     */
    public static ShellTerminalWidget getTerminalWidget(LibertyModule libertyModule, TerminalToolWindowManager terminalToolWindowManager) {
        ShellTerminalWidget widget = libertyModule.getShellWidget();
        // check if widget exists in terminal view
        if (widget != null) {
            for (TerminalWidget terminalWidget : terminalToolWindowManager.getTerminalWidgets()) {
                JBTerminalWidget jbTerminalWidget = JBTerminalWidget.asJediTermWidget(terminalWidget);
                if (widget.equals(jbTerminalWidget)) {
                    return widget;
                }
            }
        }
        libertyModule.setShellWidget(null);
        return null;
    }

    public static String includeEscapeToString(String path) {
        return "\"" + path + "\"";
    }
}
