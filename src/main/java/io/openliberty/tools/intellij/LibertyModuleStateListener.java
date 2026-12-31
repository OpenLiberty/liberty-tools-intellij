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

import com.intellij.util.messages.Topic;

/**
 * Notified, on the project message bus, when the {@link LibertyModule.AppState} of a module changes.
 * May be called from any thread.
 */
public interface LibertyModuleStateListener {
    Topic<LibertyModuleStateListener> TOPIC =
            Topic.create("Liberty module state", LibertyModuleStateListener.class);

    void stateChanged(LibertyModule module);
}
