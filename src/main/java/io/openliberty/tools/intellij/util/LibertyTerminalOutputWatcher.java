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

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.jediterm.terminal.model.TerminalModelListener;
import com.jediterm.terminal.model.TerminalTextBuffer;
import io.openliberty.tools.intellij.LibertyModule;
import io.openliberty.tools.intellij.LibertyModule.AppState;
import org.jetbrains.plugins.terminal.ShellTerminalWidget;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Drives the {@link AppState} of a Liberty module from the output and lifecycle of the terminal
 * running its dev mode command:
 * <ul>
 *   <li>{@code STARTING -> RUNNING} when the terminal prints the {@value #SERVER_READY_MESSAGE} message.
 *       The number of messages already in the terminal when the start is requested is captured as a
 *       baseline, so output of previous runs is not mistaken for a new start.</li>
 *   <li>{@code STARTING/RUNNING/STOPPING -> STOPPED} when the command ends, fails or the terminal is closed.</li>
 * </ul>
 * There is at most one active watcher per module.
 */
public final class LibertyTerminalOutputWatcher {
    private static final Logger LOGGER = Logger.getInstance(LibertyTerminalOutputWatcher.class);

    /** Message printed by Liberty when the server is ready: "The server installed the following features...". */
    public static final String SERVER_READY_MESSAGE = "CWWKF0011I";

    private static final long POLL_INTERVAL_MS = 1000;
    /** How long to wait for the dev mode command to begin before treating the start as failed. */
    private static final long COMMAND_START_TIMEOUT_MS = 30_000;
    private static final int MAX_POLL_FAILURES = 5;
    private static final int REQUIRED_IDLE_POLLS = 2;

    private static final Map<LibertyModule, Watcher> WATCHERS = new ConcurrentHashMap<>();

    private LibertyTerminalOutputWatcher() {
    }

    /**
     * Sets the module to {@link AppState#STARTING} and watches the terminal until Liberty is ready or the
     * command ends. Call this before the start command is sent to the terminal, so the baseline is accurate.
     */
    public static void watchStart(LibertyModule module, ShellTerminalWidget widget) {
        module.setAppState(AppState.STARTING);
        register(new Watcher(module, widget, true));
    }

    /**
     * Sets the module to {@link AppState#STOPPING} and ensures the terminal is watched, so that the module
     * becomes {@link AppState#STOPPED} once the command ends.
     */
    public static void watchStop(LibertyModule module, ShellTerminalWidget widget) {
        module.setAppState(AppState.STOPPING);
        Watcher existing = WATCHERS.get(module);
        if (existing == null || existing.widget != widget) {
            register(new Watcher(module, widget, false));
        }
    }

    /**
     * Counts the lines of the terminal, scroll-back included, that contain the server ready message.
     */
    static int countReadyMessages(TerminalTextBuffer buffer) {
        buffer.lock();
        try {
            int count = 0;
            // negative indexes address the scroll-back history
            for (int i = -buffer.getHistoryLinesCount(); i < buffer.getScreenLinesCount(); i++) {
                if (buffer.getLine(i).getText().contains(SERVER_READY_MESSAGE)) {
                    count++;
                }
            }
            return count;
        } finally {
            buffer.unlock();
        }
    }

    private static void register(Watcher watcher) {
        Watcher previous = WATCHERS.put(watcher.module, watcher);
        if (previous != null) {
            previous.cancel();
        }
        watcher.start();
    }

    private static final class Watcher implements TerminalModelListener {
        private final LibertyModule module;
        private final ShellTerminalWidget widget;
        private final TerminalTextBuffer buffer;
        private final boolean detectReady;
        private final long creationTime = System.currentTimeMillis();
        private final AtomicBoolean scanQueued = new AtomicBoolean();
        private volatile boolean cancelled;
        /** Number of ready messages already in the terminal; only more than this means a new start. */
        private volatile int baseline;
        // The fields below are only used from the polling task.
        private boolean commandSeen;
        private int idlePolls;
        private int pollFailures;

        Watcher(LibertyModule module, ShellTerminalWidget widget, boolean detectReady) {
            this.module = module;
            this.widget = widget;
            this.buffer = widget.getTerminalTextBuffer();
            this.detectReady = detectReady;
            this.baseline = detectReady ? countReadyMessages(buffer) : 0;
        }

        void start() {
            if (detectReady) {
                buffer.addModelListener(this);
            }
            schedulePoll();
        }

        void cancel() {
            cancelled = true;
            buffer.removeModelListener(this);
        }

        /** Called on the terminal thread for every change, so only queue a scan and return. */
        @Override
        public void modelChanged() {
            if (cancelled || module.getAppState() != AppState.STARTING) {
                return;
            }
            if (scanQueued.compareAndSet(false, true)) {
                ApplicationManager.getApplication().executeOnPooledThread(this::scan);
            }
        }

        private void scan() {
            scanQueued.set(false);
            if (cancelled || module.getAppState() != AppState.STARTING) {
                return;
            }
            int count = countReadyMessages(buffer);
            if (count > baseline) {
                LOGGER.debug("Liberty is ready: " + module.getName());
                module.setAppState(AppState.RUNNING);
                buffer.removeModelListener(this);
            } else {
                // the count drops when old lines scroll out of the history
                baseline = count;
            }
        }

        private void schedulePoll() {
            AppExecutorUtil.getAppScheduledExecutorService().schedule(this::poll, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
        }

        private void poll() {
            if (cancelled) {
                return;
            }
            Project project = module.getProject();
            if (project == null || project.isDisposed()) {
                cancel();
                WATCHERS.remove(module, this);
                return;
            }
            boolean running;
            try {
                // must not be called from the EDT; this runs on a pooled thread
                running = widget.hasRunningCommands();
                pollFailures = 0;
            } catch (Exception e) {
                LOGGER.debug("Could not determine whether the terminal of " + module.getName() + " is running a command", e);
                if (++pollFailures >= MAX_POLL_FAILURES) {
                    finish();
                } else {
                    schedulePoll();
                }
                return;
            }
            if (running) {
                commandSeen = true;
                idlePolls = 0;
            } else {
                idlePolls++;
                // Not seeing the command at first is normal: it only begins after the cd command completes.
                // Require consecutive idle polls so the gap between the cd and dev mode commands is not
                // mistaken for the end of dev mode.
                boolean ended = commandSeen && idlePolls >= REQUIRED_IDLE_POLLS;
                boolean neverStarted = !commandSeen && System.currentTimeMillis() - creationTime > COMMAND_START_TIMEOUT_MS;
                if (ended || neverStarted) {
                    finish();
                    return;
                }
            }
            schedulePoll();
        }

        private void finish() {
            LOGGER.debug("Liberty dev mode ended: " + module.getName());
            cancel();
            WATCHERS.remove(module, this);
            module.setAppState(AppState.STOPPED);
        }
    }
}
