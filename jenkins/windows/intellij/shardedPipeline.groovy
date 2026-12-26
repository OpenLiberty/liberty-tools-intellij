// Shared logic of the Windows Jenkins UI test jobs (gradleTest and mavenTest).
// Loaded by each Jenkinsfile with `load`; see runShards() for the supported configuration.
//
// The tests run on the dedicated Windows VM agent (label below) inside an interactive desktop session,
// so no Xvfb or window manager is needed. The tests use fixed ports (robot server 8082, Liberty 9080),
// so shards run one after another and the agent must be configured with a single executor.
// The scripts run through Git Bash (same ci/scripts/run.sh as Linux, which handles MINGW64_NT).

// Single source for the value passed to Gradle (-PuseLocal) and to run.sh (USE_LOCAL_PLUGIN).
USE_LOCAL_PLUGIN = 'false'

// Tool names defined in "Manage Jenkins > Tools" and mapped to a path on the agent (Node > Tool Locations).
JDK_TOOL = 'jdk-semeru-21.0.13'
MAVEN_TOOL = 'maven-3.9.16'
// Git Bash location on the agent; its bin folder provides sh/bash for the sh step.
GIT_BASH_BIN = 'C:\\Program Files\\Git\\bin'

// Fully qualified test classes of a shard.
def shardClasses(Map cfg, String shard) {
    return cfg.shards[shard].collect { cfg.testPackage + it }
}

// Classes requested through TEST_CLASS (one or more, separated by whitespace); empty means all.
def requestedClasses() {
    def requested = params.TEST_CLASS?.toString()?.trim()
    return requested ? requested.split(/\s+/).toList() : []
}

// Classes a shard runs: all of its classes, or only those of the requested ones that it contains.
def classesToRun(Map cfg, String shard) {
    def requested = requestedClasses()
    def all = shardClasses(cfg, shard)
    return requested ? requested.findAll { all.contains(it) } : all
}

// Shards to run: all of them, or only those containing at least one requested class.
def selectShards(Map cfg) {
    return cfg.shards.keySet().toList().findAll { String shard -> classesToRun(cfg, shard) }
}

// Requested classes that no shard contains.
def unknownClasses(Map cfg) {
    def known = cfg.shards.keySet().toList().collectMany { String shard -> shardClasses(cfg, shard) }
    return requestedClasses().findAll { !known.contains(it) }
}

// Stops processes left behind by a previous shard or build: Gradle daemons, the IDE, and any Liberty server
// (java.exe) started from this workspace. On Windows an open file cannot be deleted, so a leftover Liberty
// server holding e.g. build/wlp/lib/*.jar makes deleteDir() fail.
def stopLeftoverProcesses() {
    sh '''
        ./gradlew --stop || true
        taskkill //F //T //IM idea64.exe || true
        taskkill //F //IM msedge.exe || true
        taskkill //F //IM msedgewebview2.exe || true
        taskkill //F //IM ServerManager.exe || true
    '''
    // Kill java processes whose command line points into this workspace (backslash or slash form).
    // The workspace path must be followed by a separator, quote, whitespace or the end of the command line,
    // so that sibling workspaces such as "<job>@2" or "<job>@tmp" are not matched.
    // The script is read from stdin to avoid shell quoting issues.
    sh '''
        powershell -NoProfile -Command - <<'EOF' || true
        $bs = [string][char]92
        $ws = $env:WORKSPACE
        $paths = @($ws, $ws.Replace($bs, '/')) | ForEach-Object { [regex]::Escape($_) }
        $pattern = '(' + ($paths -join '|') + ')([\\\\/"\\s]|$)'
        Get-CimInstance Win32_Process |
            Where-Object { $_.Name -match '^javaw?\\.exe$' -and $_.CommandLine } |
            Where-Object { $_.CommandLine -match $pattern } |
            ForEach-Object { Write-Host "Stopping leftover process $($_.ProcessId)"; Stop-Process -Id $_.ProcessId -Force }
EOF
    '''
}

// Scripted stages so each stage name carries the shard, e.g. "Run tests-LT-Actions".
def runShard(Map cfg, String shard) {
    stage("Checkout-${shard}") {
        // Release files locked by leftover processes, then start from a clean workspace
        // so a previous shard cannot affect this one.
        stopLeftoverProcesses()
        deleteDir()
        checkout scm
    }

    stage("Build plugin-${shard}") {
        sh './gradlew buildPlugin -PuseLocal="$USE_LOCAL_PLUGIN"'
    }

    stage("Run tests-${shard}") {
        withEnv(["TEST_CLASS=${classesToRun(cfg, shard).join(' ')}", "TEST_GROUP=${shard}"]) {
            // Also save this shard's full output to its own file (archived by collectShardResults),
            // since the stage "Logs" popup in Jenkins only shows the last lines.
            sh '''#!/bin/bash
                set -o pipefail
                bash ./src/test/resources/ci/scripts/run.sh 2>&1 | tee "console-${TEST_GROUP}.log"
            '''
        }
    }
}

def collectShardResults(String shard) {
    junit allowEmptyResults: true, testResults: 'build/test-results/test/*.xml'
    // Copy into a per-shard folder so artifacts from different shards don't overwrite each other.
    withEnv(["TEST_GROUP=${shard}"]) {
        sh '''
            mkdir -p "artifacts/${TEST_GROUP}"
            cp -r build/reports "artifacts/${TEST_GROUP}/" 2>/dev/null || true
            # Test videos are written to ./video; run.sh only moves them into build/reports when the tests fail.
            cp -r video "artifacts/${TEST_GROUP}/" 2>/dev/null || true
            cp build/junit.out remoteServer.log "artifacts/${TEST_GROUP}/" 2>/dev/null || true
            cp hs_err_*.log "artifacts/${TEST_GROUP}/" 2>/dev/null || true
            cp "console-${TEST_GROUP}.log" "artifacts/${TEST_GROUP}/" 2>/dev/null || true
        '''
    }
    archiveArtifacts artifacts: 'artifacts/**', allowEmptyArchive: true
    // Stop the IDE, Gradle daemons and Liberty servers left behind so the next shard starts with free ports.
    stopLeftoverProcesses()
    sh 'rm -rf "$HOME/customInstallDir" || true'
}

// Runs one shard on the Windows agent.
def runShardOnAgent(Map cfg, String shard) {
    node(cfg.agentLabel) {
        def jdkHome = tool name: JDK_TOOL, type: 'jdk'
        def mavenHome = tool name: MAVEN_TOOL, type: 'maven'
        withEnv(["JAVA_HOME=${jdkHome}", "PATH+GITBASH=${GIT_BASH_BIN}", "PATH+JDK=${jdkHome}\\bin",
                 "PATH+MAVEN=${mavenHome}\\bin", "USE_LOCAL_PLUGIN=${USE_LOCAL_PLUGIN}"]) {
            try {
                runShard(cfg, shard)
            } finally {
                collectShardResults(shard)
            }
        }
    }
}

// Entry point, called from the stage of each Jenkinsfile. cfg keys:
//   testPackage: package prefix of the test classes.
//   shards:      Map of shard name -> list of test class names (without package).
//                Adding a shard or a test class is a change to this map only.
def runShards(Map cfg) {
    def selected = selectShards(cfg)

    stage('Validate TEST_CLASS') {
        def unknown = unknownClasses(cfg)
        if (unknown) {
            error "TEST_CLASS contains classes that do not match any test class of this job: ${unknown.join(', ')}"
        }
    }

    // Shards run sequentially: one VM, fixed ports. A failing shard marks the build as failed
    // but does not stop the remaining shards (an abort of the build still stops everything).
    for (String shard in selected) {
        String name = shard // Own copy for the closure.
        catchError(buildResult: 'FAILURE', message: "Shard ${name} failed") {
            runShardOnAgent(cfg, name)
        }
    }
}

return this
