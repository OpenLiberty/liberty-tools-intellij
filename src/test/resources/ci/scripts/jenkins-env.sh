#!/bin/bash

############################################################################
# Copyright (c) 2026 IBM Corporation and others.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License v. 2.0 which is available at
# http://www.eclipse.org/legal/epl-2.0.
#
# SPDX-License-Identifier: EPL-2.0
############################################################################

# Source this file to put the tools installed by setup.sh on the PATH.
TOOLS_DIR="$PWD/test-tools/liberty-dev-tools"
export JAVA_HOME="$(ls -d "$TOOLS_DIR"/jdk-* | head -n 1)"
export PATH="$JAVA_HOME/bin:$(ls -d "$TOOLS_DIR"/apache-maven-* | head -n 1)/bin:$(ls -d "$TOOLS_DIR"/gradle-* | head -n 1)/bin:$PATH"
