/*******************************************************************************
 * Copyright (c) 2026 IBM Corporation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package io.openliberty.tools.intellij;

import com.intellij.openapi.util.IconLoader;
import com.intellij.ui.RowIcon;
import io.openliberty.tools.intellij.util.LocalizedResourceUtil;

import javax.swing.*;
import java.awt.*;
import java.util.List;

/**
 * Builds the state icon and tooltip of a module node, matching the Liberty Tools for Eclipse dashboard.
 * Every module shows a state icon. A leaf module shows its own state; an aggregator shows the combined state
 * of its leaf modules: stopped, starting, stopping, running, or incomplete when only some are running.
 */
final class LibertyModuleStateIcon {

    /** The state shown for a module node. */
    enum Indicator {
        RUNNING, STARTING, STOPPING, STOPPED, INCOMPLETE
    }

    /** Size of the state icons; the smaller progress frames are centred in it. */
    private static final int ICON_SIZE = 16;
    static final int PROGRESS_FRAME_COUNT = 4;

    // The _dark variants of these icons are picked up automatically in dark themes.
    private static final Icon RUNNING_ICON = load("active");
    private static final Icon STOPPED_ICON = load("stopped");
    private static final Icon STOPPING_ICON = load("stopping");
    private static final Icon INCOMPLETE_ICON = load("incomplete");
    private static final Icon[] PROGRESS_FRAMES = new Icon[PROGRESS_FRAME_COUNT];

    static {
        for (int i = 0; i < PROGRESS_FRAME_COUNT; i++) {
            PROGRESS_FRAMES[i] = new CenteredIcon(load("progress_" + (i + 1)), ICON_SIZE);
        }
    }

    /** Index of the progress frame currently shown; advanced by the tree while a module is starting. */
    private static volatile int progressFrame = 0;

    private LibertyModuleStateIcon() {
    }

    private static Icon load(String name) {
        return IconLoader.getIcon("/icons/state/" + name + ".svg", LibertyModuleStateIcon.class);
    }

    static void advanceProgressFrame() {
        progressFrame = (progressFrame + 1) % PROGRESS_FRAME_COUNT;
    }

    static Indicator getIndicator(LibertyModule module) {
        if (!module.isParentOfLibertyModule()) {
            return toIndicator(module.getAppState());
        }
        List<LibertyModule> leaves = module.getLeafModules();
        long running = countState(leaves, LibertyModule.AppState.RUNNING);
        long starting = countState(leaves, LibertyModule.AppState.STARTING);
        long stopping = countState(leaves, LibertyModule.AppState.STOPPING);
        if (running + starting + stopping == 0) {
            return Indicator.STOPPED;
        }
        if (starting > 0) {
            return Indicator.STARTING;
        }
        if (stopping > 0) {
            return Indicator.STOPPING;
        }
        return running == leaves.size() ? Indicator.RUNNING : Indicator.INCOMPLETE;
    }

    /** True when the module, or any leaf module below it, is starting, so its icon is animated. */
    static boolean isAnimated(LibertyModule module) {
        return module.getLeafModules().stream().anyMatch(m -> m.getAppState() == LibertyModule.AppState.STARTING);
    }

    private static long countState(List<LibertyModule> modules, LibertyModule.AppState state) {
        return modules.stream().filter(m -> m.getAppState() == state).count();
    }

    private static Indicator toIndicator(LibertyModule.AppState state) {
        switch (state) {
            case RUNNING:
                return Indicator.RUNNING;
            case STARTING:
                return Indicator.STARTING;
            case STOPPING:
                return Indicator.STOPPING;
            default:
                return Indicator.STOPPED;
        }
    }

    private static Icon getStateIcon(Indicator indicator) {
        switch (indicator) {
            case RUNNING:
                return RUNNING_ICON;
            case STARTING:
                return PROGRESS_FRAMES[progressFrame];
            case STOPPING:
                return STOPPING_ICON;
            case INCOMPLETE:
                return INCOMPLETE_ICON;
            default:
                return STOPPED_ICON;
        }
    }

    /**
     * Returns the icon of a module node: the Maven or Gradle icon, followed by its state icon.
     * Only aggregator and standalone modules get a build icon, so a child module shows just its state.
     */
    static Icon getIcon(LibertyModule module, Icon buildIcon) {
        Icon state = getStateIcon(getIndicator(module));
        if (buildIcon == null) {
            return state;
        }
        return new RowIcon(buildIcon, state);
    }

    static String getTooltip(LibertyModule module) {
        if (!module.isParentOfLibertyModule()) {
            return getLeafTooltip(module.getAppState());
        }
        List<LibertyModule> leaves = module.getLeafModules();
        long running = countState(leaves, LibertyModule.AppState.RUNNING);
        switch (getIndicator(module)) {
            case STARTING:
                return LocalizedResourceUtil.getMessage("module.state.starting");
            case STOPPING:
                return LocalizedResourceUtil.getMessage("module.state.stopping");
            case STOPPED:
                return LocalizedResourceUtil.getMessage("module.state.stopped");
            default:
                return LocalizedResourceUtil.getMessage("module.state.summary", running, leaves.size());
        }
    }

    private static String getLeafTooltip(LibertyModule.AppState state) {
        switch (state) {
            case RUNNING:
                return LocalizedResourceUtil.getMessage("module.state.running");
            case STARTING:
                return LocalizedResourceUtil.getMessage("module.state.starting");
            case STOPPING:
                return LocalizedResourceUtil.getMessage("module.state.stopping");
            default:
                return LocalizedResourceUtil.getMessage("module.state.stopped");
        }
    }

    /** Draws a smaller icon in the middle of a square canvas so that all state icons line up. */
    private static final class CenteredIcon implements Icon {
        private final Icon icon;
        private final int size;

        CenteredIcon(Icon icon, int size) {
            this.icon = icon;
            this.size = size;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            icon.paintIcon(c, g, x + (getIconWidth() - icon.getIconWidth()) / 2, y + (getIconHeight() - icon.getIconHeight()) / 2);
        }

        @Override
        public int getIconWidth() {
            return Math.max(size, icon.getIconWidth());
        }

        @Override
        public int getIconHeight() {
            return Math.max(size, icon.getIconHeight());
        }
    }
}
