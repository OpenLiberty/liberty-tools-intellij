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

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.vfs.VirtualFile;
import io.openliberty.tools.intellij.LibertyModule;

import java.io.*;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.maven.artifact.versioning.ComparableVersion;
import org.jetbrains.plugins.gradle.settings.DistributionType;
import org.jetbrains.plugins.gradle.settings.GradleProjectSettings;
import org.jetbrains.plugins.gradle.settings.GradleSettings;

public class LibertyGradleUtil {
    private static Logger LOGGER = Logger.getInstance(LibertyGradleUtil.class);

    /**
     * Given the gradle build file get the project name
     * This method looks for a settings.gradle file in the same parent dir
     * If a settings.gradle file exists, use the rootProject.name attribute
     *
     * @param file build.gradle file
     * @return project name if it exists in a settings.gradle, null if not
     */
    public static String getProjectName(VirtualFile file) {
        VirtualFile parentFolder = file.getParent();
        // Groovy DSL first, then Kotlin DSL
        Path settingsPath = Paths.get(parentFolder.getPath(), "settings.gradle");
        if (!settingsPath.toFile().exists()) {
            settingsPath = Paths.get(parentFolder.getPath(), "settings.gradle.kts");
        }
        File settingsFile = settingsPath.toFile();
        if (settingsFile.exists()) {
            try {
                FileInputStream input = new FileInputStream(settingsFile);
                Properties prop = new Properties();
                prop.load(input);
                String name = prop.getProperty("rootProject.name");
                if (name != null) {
                    // return name without surrounding quotes
                    return name.replaceAll("^[\"']+|[\"']+$", "");
                }
            } catch (IOException e) {
                LOGGER.error(String.format("Could not read project name from file %s", settingsPath), e);
            }
        }
        return parentFolder.getName();
    }

    /**
     * Given a path return the String content of the file
     * @param path to file
     * @return content of file
     * @throws IOException
     */
    public static String fileToString(String path) throws IOException {
        FileInputStream in = null;
        try {
            in = new FileInputStream(path);
            BufferedReader br = new BufferedReader(new InputStreamReader(in));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
                sb.append('\n');
            }
            return sb.toString();
        } finally {
            if (in != null) {
                in.close();
            }
        }
    }

    /**
     * Check if a Gradle build file is using the liberty gradle plugin
     *
     * @param file build.gradle file
     * @return BuildFile, validBuildFile true if using the liberty gradle plugin,
     * validContainerVersion true if plugin version is valid for dev mode in containers
     * @throws IOException
     */
    public static BuildFile validBuildGradle(VirtualFile file) throws IOException {
            String buildFile = fileToString(file.getPath());
            if (buildFile.isEmpty()) { return (new BuildFile(false, false)); }

            // instead of iterating over capture groups in a plugin{}, search directly
            // look for our plugin not defined in a line comment. if defined, grab version # from Group 2
            String negativeLineCommentLookBehind = "(?<!//\\s{0,100})";
            // id 'io.openliberty.tools.gradle.Liberty' (Groovy) or id("io.openliberty.tools.gradle.Liberty") (Kotlin)
            String gradleLibertyPluginId = "id\\s*\\(?\\s*['\"]io\\.openliberty\\.tools\\.gradle\\.Liberty['\"]\\)?";
            String optionalVersion = "(\\s+version\\s+['\"](.*)['\"])?";
            Pattern gradleLibertyPluginIdPattern = Pattern.compile(negativeLineCommentLookBehind + gradleLibertyPluginId + optionalVersion);
            Matcher gradleLibertyPluginIdMatcher = gradleLibertyPluginIdPattern.matcher(buildFile);
            if (gradleLibertyPluginIdMatcher.find()) {
                if (gradleLibertyPluginIdMatcher.groupCount() < 2) {
                    // if version is not defined, assumes latest is pulled
                    return (new BuildFile(true, true));
                }
                ComparableVersion pluginVersion = new ComparableVersion(gradleLibertyPluginIdMatcher.group(2));
                ComparableVersion containerVersion = new ComparableVersion(Constants.LIBERTY_GRADLE_PLUGIN_CONTAINER_VERSION);
                return (new BuildFile(true, pluginVersion.compareTo(containerVersion) >= 0));
            }

            // check if "apply plugin: 'liberty'" is specified in the build.gradle
            boolean libertyPlugin = false;

            //TODO: filter out commented out lines in build.gradle
            // lookbehind for "apply plugin:", 0+ spaces, ' or ", "liberty"
            String applyPluginRegex = "(?<=apply plugin:)(\\s*)('|\")liberty";
            Pattern applyPluginPattern = Pattern.compile(applyPluginRegex);
            Matcher applyPluginMatcher = applyPluginPattern.matcher(buildFile);
            while (applyPluginMatcher.find()) {
                libertyPlugin = true;
            }

            if (libertyPlugin) {
                // check if group matches io.openliberty.tools and name matches liberty-gradle-plugin
                String regex = "(?<=dependencies)(\\s*\\{)([^\\}]+)(?=\\})";
                String regex2 = "(.*\\bio\\.openliberty\\.tools\\b.*)(.*\\bliberty-gradle-plugin\\b.*)";

                Pattern pattern = Pattern.compile(regex);
                Matcher matcher = pattern.matcher(buildFile);

                while (matcher.find()) {
                    String sub = buildFile.substring(matcher.start(), matcher.end());
                    Pattern pattern2 = Pattern.compile(regex2);
                    Matcher matcher2 = pattern2.matcher(sub);
                    while (matcher2.find()) {
                        String plugin = sub.substring(matcher2.start(), matcher2.end());
                        return (new BuildFile(true, containerVersion(plugin)));
                    }
                }
            }
        return (new BuildFile(false, false));
    }

    /**
     * Given the plugin object as a string, use a regex to
     * get the version.
     *
     * @param plugin plugin object as a string
     * @return true if liberty-gradle-plugin is compatible for dev mode with containers
     */
    private static boolean containerVersion(String plugin) {
        // get the version from the plugin
        String versionRegex = "(?<=:liberty-gradle-plugin:).*(?=\')";
        Pattern versionPattern = Pattern.compile(versionRegex);
        Matcher versionMatcher = versionPattern.matcher(plugin);
        while (versionMatcher.find()) {
            try {
                String version = plugin.substring(versionMatcher.start(), versionMatcher.end());
                ComparableVersion pluginVersion = new ComparableVersion(version);
                ComparableVersion containerVersion = new ComparableVersion(Constants.LIBERTY_GRADLE_PLUGIN_CONTAINER_VERSION);
                if (pluginVersion.compareTo(containerVersion) >= 0) {
                    return true;
                }
                return false;
            } catch (NullPointerException | ClassCastException e) {
                return false;
            }
        }
        return false;
    }

    /**
     * Returns the project-qualified task name for a Gradle submodule, e.g. {@code ":war:libertyDev"}, so that
     * the task can be run from the root project directory. For standalone or root modules the task name is
     * returned unchanged.
     *
     * <p>The Gradle project path is taken from the parent's {@code include(...)} entry that resolves to the
     * module's directory, so it stays correct when {@code projectDir} is remapped. If it cannot be found the
     * directory name is used.</p>
     *
     * @param libertyModule the Liberty module for which the command is being built
     * @param task          the unqualified task, e.g. {@code libertyDev}
     * @return the task to pass to Gradle
     */
    public static String getGradleTask(LibertyModule libertyModule, String task) {
        LibertyModule parent = libertyModule == null ? null : libertyModule.getParentModule();
        if (parent == null || libertyModule.getBuildFile() == null || libertyModule.getBuildFile().getParent() == null) {
            return task;
        }
        String moduleDir = canonicalPath(new File(libertyModule.getBuildFile().getParent().getPath()));
        String projectPath = libertyModule.getBuildFile().getParent().getName();
        if (parent.getBuildMetadata() instanceof GradleProjectMetadata) {
            for (java.util.Map.Entry<String, File> entry : ((GradleProjectMetadata) parent.getBuildMetadata()).getSubprojectDirs().entrySet()) {
                if (canonicalPath(entry.getValue()).equals(moduleDir)) {
                    projectPath = entry.getKey();
                    break;
                }
            }
        }
        return ":" + projectPath + ":" + task;
    }

    /**
     * Returns the directory from which Gradle should be run for the module: the parent's directory (the root
     * project, where {@code settings.gradle} lives) for a submodule, otherwise the module's own directory.
     *
     * @param libertyModule the Liberty module for which the command is being built
     * @return absolute path of the directory to {@code cd} into before running Gradle
     */
    public static String getGradleExecutionDir(LibertyModule libertyModule) {
        LibertyModule parent = libertyModule.getParentModule();
        VirtualFile buildFile = parent != null && parent.getBuildFile() != null ? parent.getBuildFile() : libertyModule.getBuildFile();
        return buildFile.getParent().getPath();
    }

    private static String canonicalPath(File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return file.getAbsolutePath();
        }
    }

    /**
     * Returns the Gradle executable to use in the given directory, or {@code null} if it cannot be determined.
     * Follows the same rules as {@link #getGradleSettingsCmd(Project, VirtualFile)} (wrapper, wrapper task, local
     * installation, bundled/default) but does not throw, so it is suitable for background metadata parsing.
     *
     * @param project the IntelliJ project
     * @param dir     the Gradle build directory
     * @return absolute path of the Gradle executable (or {@code "gradle"} for the default), or {@code null}
     */
    public static String getGradleExecutable(Project project, File dir) {
        try {
            GradleProjectSettings settings = findLinkedProjectSettings(project, dir.getPath());
            DistributionType distributionType = settings != null ? settings.getDistributionType() : null;
            String wrapperName = SystemInfo.isWindows ? "gradlew.bat" : "gradlew";
            File wrapper = new File(dir, wrapperName);
            if (settings == null || (distributionType != null && distributionType.isWrapped())) {
                if ((!wrapper.exists()) && settings != null) {
                    wrapper = new File(settings.getExternalProjectPath(), wrapperName);
                }
                return wrapper.exists() && wrapper.canExecute() ? wrapper.getAbsolutePath() : null;
            }
            if (DistributionType.LOCAL.equals(distributionType)) {
                String gradleHome = settings.getGradleHome();
                if (gradleHome == null) return null;
                File executable = new File(new File(gradleHome, "bin"), SystemInfo.isWindows ? "gradle.bat" : "gradle");
                return executable.exists() && executable.canExecute() ? executable.getAbsolutePath() : null;
            }
            return "gradle"; // default gradle
        } catch (Exception e) {
            LOGGER.warn("Could not resolve Gradle executable for project: " + project.getName(), e);
            return null;
        }
    }

    /**
     * Returns the Gradle project linked in IntelliJ at the given directory or, when there is none, at the
     * nearest ancestor directory. This covers an IDE project opened on a parent folder of the Gradle build,
     * where the linked path is above (or, for a root opened in a subfolder, not equal to) the build directory.
     */
    private static GradleProjectSettings findLinkedProjectSettings(Project project, String dir) {
        GradleSettings settings = GradleSettings.getInstance(project);
        for (File current = new File(dir); current != null; current = current.getParentFile()) {
            GradleProjectSettings linked = settings.getLinkedProjectSettings(current.getPath());
            if (linked != null) {
                return linked;
            }
        }
        return null;
    }

    /**
     * Get Gradle preferences from Build Tools in IntelliJ and return a command to execute or an exception
     *
     * @param project liberty project
     * @return String command to execute in the terminal or an exception to display
     * @throws LibertyException
     */
    public static String getGradleSettingsCmd(Project project, VirtualFile buildFile) throws LibertyException {
        String buildDir = buildFile.getParent().getPath();
        GradleProjectSettings gradleProjectSettings = findLinkedProjectSettings(project, buildDir);
        boolean wrapperInBuildDir = new File(buildDir, SystemInfo.isWindows ? "gradlew.bat" : "gradlew").exists();
        if (gradleProjectSettings == null && wrapperInBuildDir) {
            // Gradle is not linked at or above this directory, but the build has a wrapper, so use it.
            return getLocalGradleWrapperPath(buildDir);
        }
        if (gradleProjectSettings == null) {
            String translatedMessage = LocalizedResourceUtil.getMessage("gradle.settings.is.null");
            throw new LibertyException("Could not execute action because there is an error with Gradle configuration. Make sure to configure a valid path for Gradle inside IntelliJ Gradle preferences.", translatedMessage);
        }
        DistributionType distributionType = gradleProjectSettings.getDistributionType(); // null is treated as the default
        if (distributionType != null && distributionType.isWrapped()) {
            // a wrapper will be used (default wrapper or the wrapper task); prefer the one next to the build
            // when the linked project is an ancestor directory
            return getLocalGradleWrapperPath(wrapperInBuildDir ? buildDir : gradleProjectSettings.getExternalProjectPath());
        }
        else if (DistributionType.LOCAL.equals(distributionType)) {
            // local gradle to be used
            String gradleHome = gradleProjectSettings.getGradleHome(); //it is null when the path to gradle is invalid
            if (gradleHome == null) {
                String translatedMessage = LocalizedResourceUtil.getMessage("gradle.invalid.build.preference");
                throw new LibertyException("Make sure to configure a valid path for Gradle inside IntelliJ Gradle preferences.", translatedMessage);
            } else {
                return getCustomGradlePath(gradleHome);
            }
        }
        return "gradle"; // default gradle
    }

    /**
     * Get the local wrapper path for Gradle that is in the project level
     *
     * @param wrapperDir location of gradle wrapper
     * @return the Graddle wrapper path to be executed or an exception to display
     * @throws LibertyException
     */
    private static String getLocalGradleWrapperPath(String wrapperDir) throws LibertyException {
        String gradlew = SystemInfo.isWindows ? ".\\gradlew.bat" : "./gradlew";
        File file = new File(wrapperDir, gradlew);
        if (!file.exists()){
            String translatedMessage = LocalizedResourceUtil.getMessage("gradle.wrapper.does.not.exist");
            throw new LibertyException("A Gradle wrapper for the project could not be found. Make sure to configure a " +
                    "valid Gradle wrapper or change the build preferences for Gradle inside IntelliJ Gradle preferences.", translatedMessage);
        }
        if (!file.canExecute()) {
            String translatedMessage = LocalizedResourceUtil.getMessage("gradle.wrapper.cannot.execute");
            throw new LibertyException("Could not execute Gradle wrapper because the process does not have permission to " +
                    "execute it. Consider giving executable permission for the Gradle wrapper file or changing the build " +
                    "preferences for Gradle inside IntelliJ Gradle preferences.", translatedMessage);
        }
        String path;
        try {
            path = file.getCanonicalPath();
        } catch (IOException e) {
            throw new LibertyException("Could not get canonical path for gradle wrapper file");
        }
        String cmd = LibertyProjectUtil.includeEscapeToString(path);
        if (SystemInfo.isWindows)
            cmd = "cmd /K " + cmd; // In Windows, "cmd /K" is used to execute a command
        return cmd;
    }

    /**
     * Get the custom Gradle path from Build Tools in IntelliJ
     *
     * @param customGradleHome the custom Gradle Home
     * @return Graddle path to be executed or an exception to display
     * @throws LibertyException
     */
    private static String getCustomGradlePath (String customGradleHome) throws LibertyException {
        File gradleHomeFile = new File(customGradleHome);
        // When a custom gradle is specified, IntelliJ settings force it to point to the root folder and consider the subfolders invalid,
        // and consequently, it will return null. For this reason, we need to use ./bin/gradle in order to execute gradle.
        String gradle = SystemInfo.isWindows ? "gradle.bat" : "gradle";
        File gradleExecutable = new File(new File(gradleHomeFile.getAbsolutePath(), "bin"), gradle);
        if (!gradleExecutable.exists()) {
            String translatedMessage = LocalizedResourceUtil.getMessage("gradle.does.not.exist", gradleExecutable.getAbsolutePath());
            throw new LibertyException(String.format("Could not execute the Gradle executable %s. Make sure a valid path is configured " +
                    "inside IntelliJ Gradle preferences.", gradleExecutable.getAbsolutePath()), translatedMessage);
        }
        if (!gradleExecutable.canExecute()) {
            String translatedMessage = LocalizedResourceUtil.getMessage("gradle.cannot.execute", gradleExecutable.getAbsolutePath());
            throw new LibertyException(String.format("Could not execute Gradle from %s because the process does not " +
                    "have permission to execute it. Consider giving executable permission for the Gradle executable or " +
                    "configure IntelliJ to use the Gradle wrapper.", gradleExecutable.getAbsolutePath()), translatedMessage);
        }
        String cmd = LibertyProjectUtil.includeEscapeToString(gradleExecutable.getAbsolutePath());
        if (SystemInfo.isWindows) {
            cmd = "cmd /K " + cmd; // without this, a new terminal window is opened
        }
        return cmd;
    }
}
