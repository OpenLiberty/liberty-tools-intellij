/*******************************************************************************
 * Copyright (c) 2026 IBM Corporation.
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

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts Liberty multi-module metadata from a Gradle project directory.
 *
 * <p>Uses a two-pass hybrid approach, the Gradle counterpart of {@link MavenProjectMetadata}:</p>
 * <ol>
 *   <li><b>Fast path</b> - parse the raw {@code settings.gradle(.kts)} for {@code rootProject.name},
 *       {@code include(...)} statements and {@code projectDir} remaps, and the {@code build.gradle(.kts)}
 *       for the Liberty plugin and {@code project(':name')} dependencies. If the settings file has no dynamic
 *       content, the values are used as they are.</li>
 *   <li><b>Resolved fallback</b> - if the settings file contains a variable ({@code $...}) or a loop or
 *       collection construct, run {@code gradle help} with an init script that prints the resolved project
 *       structure, and use it instead. This guarantees correctness when the included projects, their
 *       directories or the plugin are computed.</li>
 * </ol>
 */
public class GradleProjectMetadata extends AbstractProjectMetadata {

    private static final Logger LOGGER = Logger.getInstance(GradleProjectMetadata.class);

    private static final String[] SETTINGS_FILE_NAMES = {"settings.gradle", "settings.gradle.kts"};
    private static final String[] BUILD_FILE_NAMES = {"build.gradle", "build.gradle.kts"};

    /** Matches: rootProject.name = 'value' or rootProject.name = "value" */
    private static final Pattern ROOT_NAME_PATTERN =
            Pattern.compile("rootProject\\.name\\s*=\\s*[\"']([^\"']+)[\"']");

    /**
     * Matches the start of an include statement, in both Groovy and Kotlin form:
     * {@code include 'a', 'b'}, {@code include(":a", ":b")}. The capture group is everything after
     * the keyword. {@code includeBuild} and {@code includeFlat} are not matched.
     */
    private static final Pattern INCLUDE_START_PATTERN = Pattern.compile("^\\s*include(?!\\w)\\s*\\(?(.*)");

    /**
     * Matches a projectDir remap such as {@code project(':a').projectDir = new File('dir')},
     * {@code project(":a").projectDir = file("dir")} or {@code project(':a').projectDir = "$rootDir/dir" as File}.
     * Group 1 is the project path, group 2 is the right-hand side.
     */
    private static final Pattern PROJECT_DIR_REMAP_PATTERN =
            Pattern.compile("project\\s*\\(\\s*[\"']:?([^\"']+)[\"']\\s*\\)\\.projectDir\\s*=\\s*(.+)");

    private static final Pattern QUOTED_PATTERN = Pattern.compile("[\"']([^\"']+)[\"']");

    /** Matches {@code project(':name')} and {@code project(path: ':name', ...)}. */
    private static final Pattern PROJECT_DEP_PATTERN =
            Pattern.compile("project\\s*\\(\\s*(?:path\\s*:\\s*)?[\"'](:(?:[\\w/-]+:)*[\\w/-]+)[\"']");

    private static final Pattern[] LIBERTY_PLUGIN_PATTERNS = {
            // plugins { id 'io.openliberty.tools.gradle.Liberty' } / id("io.openliberty.tools.gradle.Liberty")
            Pattern.compile("id\\s*\\(?\\s*[\"']io\\.openliberty\\.tools\\.gradle\\.Liberty[\"']"),
            // apply plugin: 'liberty' / apply plugin: 'io.openliberty.tools.gradle.Liberty'
            Pattern.compile("apply\\s+plugin\\s*:\\s*[\"'](liberty|io\\.openliberty\\.tools\\.gradle\\.Liberty)[\"']"),
            // classpath 'io.openliberty.tools:liberty-gradle-plugin:...'
            Pattern.compile("classpath\\s*\\(?\\s*[\"']io\\.openliberty\\.tools:liberty-gradle-plugin")
    };

    /**
     * The projects included by this project's settings file, keyed by Gradle project path without the
     * leading colon (e.g. {@code war} or {@code apps:war}), mapped to their directory.
     */
    private final Map<String, File> subprojectDirs = new LinkedHashMap<>();

    /** Dynamic constructs in a settings file that the text parser cannot resolve. */
    private static final Pattern DYNAMIC_SETTINGS_PATTERN =
            Pattern.compile("\\$|\\.each\\w*\\s*[({]|\\bfor\\s*\\(|\\.collect\\w*\\s*[({]|\\.forEach\\s*[({]|listFiles|\\.walk|\\.find\\w*\\s*[({]");

    private static final int RESOLVE_TIMEOUT_SECONDS = 120;

    /**
     * Init script that prints the resolved structure after all projects are evaluated:
     * {@code LIBERTY_ROOT|rootName} and one {@code LIBERTY_PROJECT|path|dir|libertyPlugin|dep1,dep2} per project.
     */
    private static final String INIT_SCRIPT = String.join("\n",
            "gradle.projectsEvaluated { g ->",
            "    def pathOf = { d -> try { d.path } catch (Throwable t) { d.dependencyProject.path } }",
            "    println 'LIBERTY_ROOT|' + g.rootProject.name",
            "    g.rootProject.allprojects { p ->",
            "        def deps = new LinkedHashSet()",
            "        p.configurations.each { c ->",
            "            c.dependencies.each { d ->",
            "                if (d instanceof org.gradle.api.artifacts.ProjectDependency) deps << pathOf(d)",
            "            }",
            "        }",
            "        def liberty = p.plugins.any { it.getClass().name == 'io.openliberty.tools.gradle.Liberty' }",
            "        println 'LIBERTY_PROJECT|' + p.path + '|' + p.projectDir.absolutePath + '|' + liberty + '|' + deps.join(',')",
            "    }",
            "}",
            "");

    /** Cache of the resolved structure per build directory, valid while the build files are unchanged. */
    private static final Map<String, CachedStructure> STRUCTURE_CACHE = new ConcurrentHashMap<>();

    private static class CachedStructure {
        final long stamp;
        final List<String> lines;

        CachedStructure(long stamp, List<String> lines) {
            this.stamp = stamp;
            this.lines = lines;
        }
    }

    /**
     * Parses the Gradle files in the given directory and populates all metadata fields.
     *
     * @param projectDir directory containing the {@code build.gradle(.kts)} and/or {@code settings.gradle(.kts)}
     * @param project    the IntelliJ project (used to resolve the Gradle executable when needed)
     */
    public GradleProjectMetadata(File projectDir, Project project) {
        super(resolveBuildFilePath(projectDir));
        projectName = projectDir.getName();
        try {
            parseSettings(projectDir);
            parseBuildFile(projectDir);
            File settingsFile = findSettingsFile(projectDir);
            if (settingsFile != null && hasDynamicContent(settingsFile)) {
                // The settings contain variables or loops, so the included projects cannot be read from the
                // text. Use the structure resolved by Gradle so that all values are correct.
                LOGGER.debug("Settings contain dynamic content, resolving the structure with Gradle for: " + settingsFile);
                List<String> lines = resolveStructure(projectDir, settingsFile, project);
                if (lines != null) {
                    applyResolvedStructure(lines);
                } else {
                    LOGGER.warn("Falling back to the parsed settings for: " + settingsFile);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Could not parse Gradle metadata from: " + projectDir, e);
        }
    }

    /** Returns the settings file in the directory, preferring {@code .gradle} over {@code .kts}, or {@code null}. */
    public static File findSettingsFile(File dir) {
        return findFirst(dir, SETTINGS_FILE_NAMES);
    }

    /** Returns the build file in the directory, preferring {@code .gradle} over {@code .kts}, or {@code null}. */
    public static File findBuildFile(File dir) {
        return findFirst(dir, BUILD_FILE_NAMES);
    }

    /**
     * Returns the directory of each project included by this project's settings file, keyed by
     * Gradle project path without the leading colon. Never {@code null}.
     */
    public Map<String, File> getSubprojectDirs() {
        return subprojectDirs;
    }

    private static File findFirst(File dir, String[] names) {
        for (String name : names) {
            File file = new File(dir, name);
            if (file.isFile()) {
                return file;
            }
        }
        return null;
    }

    private static String resolveBuildFilePath(File dir) {
        File file = findBuildFile(dir);
        if (file == null) file = findSettingsFile(dir);
        return file != null ? file.getAbsolutePath() : new File(dir, BUILD_FILE_NAMES[0]).getAbsolutePath();
    }

    // -------------------------------------------------------------------------
    // settings.gradle(.kts)
    // -------------------------------------------------------------------------

    private void parseSettings(File dir) throws IOException {
        File settingsFile = findSettingsFile(dir);
        if (settingsFile == null) return;

        Map<String, String> remaps = new LinkedHashMap<>(); // project path -> right-hand side
        StringBuilder statement = new StringBuilder();
        boolean collectingInclude = false;

        for (String line : Files.readAllLines(settingsFile.toPath(), StandardCharsets.UTF_8)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("//")) {
                if (collectingInclude) { // a blank line ends a multi-line include without a closing paren
                    parseIncludeContent(statement.toString());
                    statement.setLength(0);
                    collectingInclude = false;
                }
                continue;
            }

            Matcher rootName = ROOT_NAME_PATTERN.matcher(trimmed);
            if (rootName.find()) {
                projectName = rootName.group(1);
            }
            Matcher remap = PROJECT_DIR_REMAP_PATTERN.matcher(trimmed);
            if (remap.find()) {
                remaps.put(remap.group(1).replaceAll("^:+", ""), remap.group(2));
            }

            if (collectingInclude) {
                statement.append(' ').append(trimmed);
                // the statement ends at a closing paren or when the line does not end with a comma
                if (trimmed.contains(")") || !trimmed.endsWith(",")) {
                    parseIncludeContent(statement.toString());
                    statement.setLength(0);
                    collectingInclude = false;
                }
            } else {
                Matcher include = INCLUDE_START_PATTERN.matcher(trimmed);
                if (include.matches()) {
                    String rest = include.group(1).trim();
                    statement.append(rest);
                    if (rest.contains(")") || (!rest.isEmpty() && !rest.endsWith(","))) {
                        parseIncludeContent(statement.toString());
                        statement.setLength(0);
                    } else {
                        collectingInclude = true; // e.g. "include(" alone on the line
                    }
                }
            }
        }
        if (collectingInclude && !statement.isEmpty()) {
            parseIncludeContent(statement.toString());
        }

        // Resolve the directory of each included project: a projectDir remap wins over the default
        // of the project path with ':' replaced by '/'.
        for (String path : subprojects) {
            String remapped = remaps.get(path);
            File subDir = remapped != null ? resolveRemappedDir(dir, remapped) : null;
            subprojectDirs.put(path, subDir != null ? subDir : new File(dir, path.replace(':', File.separatorChar)));
        }
        isAggregator = !subprojects.isEmpty();
    }

    /** Adds each quoted project path in an include statement to {@link #subprojects}. */
    private void parseIncludeContent(String content) {
        Matcher quoted = QUOTED_PATTERN.matcher(content);
        while (quoted.find()) {
            String name = quoted.group(1).trim().replaceAll("^:+", "");
            if (!name.isEmpty() && !subprojects.contains(name)) {
                subprojects.add(name);
            }
        }
    }

    /**
     * Resolves the directory in the right-hand side of a projectDir remap, or returns {@code null} when
     * it contains no quoted path. Handles {@code new File('x')}, {@code file("x")}, {@code File(rootDir, "x")}
     * and {@code "$rootDir/x" as File}.
     */
    private static File resolveRemappedDir(File rootDir, String rightHandSide) {
        Matcher quoted = QUOTED_PATTERN.matcher(rightHandSide);
        if (!quoted.find()) return null;
        String path = quoted.group(1).replaceFirst("^\\$(\\{(rootDir|settingsDir)}|(rootDir|settingsDir))/?", "");
        File file = new File(path);
        return file.isAbsolute() ? file : new File(rootDir, path);
    }

    // -------------------------------------------------------------------------
    // build.gradle(.kts)
    // -------------------------------------------------------------------------

    private void parseBuildFile(File dir) throws IOException {
        File buildFile = findBuildFile(dir);
        if (buildFile == null) return;

        List<String> lines = Files.readAllLines(buildFile.toPath(), StandardCharsets.UTF_8);
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("//")) continue;
            if (!hasLibertyPlugin) {
                for (Pattern pattern : LIBERTY_PLUGIN_PATTERNS) {
                    if (pattern.matcher(trimmed).find()) {
                        hasLibertyPlugin = true;
                        break;
                    }
                }
            }
            Matcher dependency = PROJECT_DEP_PATTERN.matcher(trimmed);
            while (dependency.find()) {
                String path = dependency.group(1);
                String name = path.substring(path.lastIndexOf(':') + 1);
                if (!name.isEmpty() && !projectDependencies.contains(name)) {
                    projectDependencies.add(name);
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Resolved structure
    // -------------------------------------------------------------------------

    /** Returns whether the settings file, ignoring comments, has a variable, loop or collection construct. */
    private static boolean hasDynamicContent(File settingsFile) {
        try {
            String text = new String(Files.readAllBytes(settingsFile.toPath()), StandardCharsets.UTF_8)
                    .replaceAll("(?s)/\\*.*?\\*/", "")
                    .replaceAll("(?m)//.*$", "")
                    // $rootDir and $settingsDir are resolved by the text parser, so they are not dynamic
                    .replaceAll("\\$\\{?(rootDir|settingsDir)}?", "");
            return DYNAMIC_SETTINGS_PATTERN.matcher(text).find();
        } catch (IOException e) {
            LOGGER.debug("Could not read settings file: " + settingsFile, e);
            return false;
        }
    }

    /**
     * Returns the output lines of the init script for the build in {@code dir}, from the cache when the
     * settings and root build file are unchanged, or {@code null} if Gradle could not resolve the structure.
     */
    private static List<String> resolveStructure(File dir, File settingsFile, Project project) {
        File buildFile = findBuildFile(dir);
        long stamp = settingsFile.lastModified() * 31 + (buildFile != null ? buildFile.lastModified() : 0);
        String key = dir.getAbsolutePath();
        CachedStructure cached = STRUCTURE_CACHE.get(key);
        if (cached != null && cached.stamp == stamp) {
            return cached.lines;
        }
        List<String> lines = runGradle(dir, project);
        if (lines != null) {
            STRUCTURE_CACHE.put(key, new CachedStructure(stamp, lines));
        }
        return lines;
    }

    /**
     * Runs {@code gradle help} with the init script in the given directory and returns the structure lines,
     * or {@code null} if the command fails or times out.
     */
    private static List<String> runGradle(File dir, Project project) {
        String executable = LibertyGradleUtil.getGradleExecutable(project, dir);
        if (executable == null) {
            LOGGER.warn("Could not resolve Gradle executable - cannot resolve the project structure for: " + dir);
            return null;
        }
        File initScript = null;
        File output = null;
        try {
            initScript = File.createTempFile("liberty-structure", ".gradle");
            Files.write(initScript.toPath(), INIT_SCRIPT.getBytes(StandardCharsets.UTF_8));
            output = File.createTempFile("liberty-structure", ".out");
            ProcessBuilder builder = new ProcessBuilder(executable, "help", "-q", "--console=plain",
                    "--no-configuration-cache", "--no-configure-on-demand", "-I", initScript.getAbsolutePath());
            builder.directory(dir).redirectErrorStream(true).redirectOutput(output);
            Process process = builder.start();
            if (!process.waitFor(RESOLVE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                LOGGER.warn("Gradle did not resolve the project structure within " + RESOLVE_TIMEOUT_SECONDS + "s for: " + dir);
                return null;
            }
            List<String> lines = new ArrayList<>();
            for (String line : Files.readAllLines(output.toPath(), StandardCharsets.UTF_8)) {
                if (line.startsWith("LIBERTY_ROOT|") || line.startsWith("LIBERTY_PROJECT|")) {
                    lines.add(line);
                }
            }
            if (lines.isEmpty()) {
                LOGGER.warn("Gradle produced no project structure for: " + dir);
                return null;
            }
            return lines;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            LOGGER.warn("Gradle failed to resolve the project structure for: " + dir, e);
            return null;
        } finally {
            if (initScript != null) initScript.delete();
            if (output != null) output.delete();
        }
    }

    /** Replaces the parsed projects with the structure printed by the init script. */
    private void applyResolvedStructure(List<String> lines) {
        subprojects.clear();
        subprojectDirs.clear();
        projectDependencies.clear();
        for (String line : lines) {
            String[] parts = line.split("\\|", -1);
            if (parts[0].equals("LIBERTY_ROOT") && parts.length >= 2) {
                projectName = parts[1];
            } else if (parts[0].equals("LIBERTY_PROJECT") && parts.length >= 5) {
                String path = parts[1];
                if (path.equals(":")) { // the root project itself
                    hasLibertyPlugin = hasLibertyPlugin || Boolean.parseBoolean(parts[3]);
                    for (String dependency : parts[4].split(",")) {
                        String name = dependency.substring(dependency.lastIndexOf(':') + 1);
                        if (!name.isEmpty() && !projectDependencies.contains(name)) {
                            projectDependencies.add(name);
                        }
                    }
                } else {
                    String key = path.replaceAll("^:+", "");
                    subprojects.add(key);
                    subprojectDirs.put(key, new File(parts[2]));
                }
            }
        }
        isAggregator = !subprojects.isEmpty();
    }

    @Override
    public String toString() {
        return "GradleProjectMetadata{name=" + projectName
                + ", subprojects=" + subprojects
                + ", aggregator=" + isAggregator
                + ", libertyPlugin=" + hasLibertyPlugin
                + ", dependencies=" + projectDependencies
                + ", buildFile=" + buildFilePath + "}";
    }
}
