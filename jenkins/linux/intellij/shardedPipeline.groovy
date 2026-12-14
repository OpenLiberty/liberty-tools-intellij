// Shared logic of the Linux Jenkins UI test jobs (gradleTest and mavenTest).
// Loaded by each Jenkinsfile with `load`; see runShardedPipeline() for the supported configuration.
//
// Every shard runs on its own pod (own IDE, display and ports), so shards can safely run in
// parallel even though the tests use fixed ports (robot server 8082, Liberty 9080).
// The namespace ResourceQuota allows 16 CPU / 64Gi of requests. Each shard pod requests about
// 3.15 CPU / 13Gi (3 CPU / 12Gi plus the 150m CPU / 1Gi Docker sidecar), so 4 shards use about
// 12.6 CPU / 52Gi. Keep each job at 4 shards or fewer, and note that running both jobs at the
// same time needs a larger quota or one of them will wait for free pods.

// Single source for the value passed to Gradle (-PuseLocal) and to run.sh (USE_LOCAL_PLUGIN).
USE_LOCAL_PLUGIN = 'false'

POD_TEMPLATE = 'taas-default-pod-template-with-docker-u24'
JDK_TOOL = 'jdk-semeru-21.0.3'
MAVEN_TOOL = 'maven-3.9.6'

// Pod resources used by every shard.
def podYaml() {
    return '''
apiVersion: v1
kind: Pod
spec:
  containers:
  - name: jnlp
    resources:
      requests:
        cpu: "3"
        memory: 12Gi
      limits:
        cpu: "6"
        memory: 20Gi
'''
}

// Fully qualified test classes of a shard.
def shardClasses(Map cfg, String shard) {
    return cfg.shards[shard].collect { cfg.testPackage + it }
}

// Classes requested through TEST_CLASS (one or more, separated by whitespace); empty means all.
def requestedClasses() {
    def requested = params.TEST_CLASS?.trim()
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
    return cfg.shards.keySet().toList().findAll { classesToRun(cfg, it) }
}

// Requested classes that no shard contains.
def unknownClasses(Map cfg) {
    def known = cfg.shards.keySet().toList().collectMany { shardClasses(cfg, it) }
    return requestedClasses().findAll { !known.contains(it) }
}

// Scripted stages so each stage name carries the shard, e.g. "Run tests-LT-Actions".
def runShard(Map cfg, String shard) {
    stage("Checkout-${shard}") {
        checkout scm
    }

    stage("Install UI Test Dependencies (XVFB)-${shard}") {
        sh 'sudo apt-get update -q'
        sh 'sudo apt-get install -y curl unzip dbus-x11 xvfb metacity at-spi2-core libxtst6 libxrender1 libxi6 libfreetype6 fontconfig'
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
    // Copy into a per-shard folder so artifacts from parallel shards don't overwrite each other.
    withEnv(["TEST_GROUP=${shard}"]) {
        sh '''
            mkdir -p "artifacts/${TEST_GROUP}"
            cp -r build/reports "artifacts/${TEST_GROUP}/" 2>/dev/null || true
            cp build/junit.out remoteServer.log "artifacts/${TEST_GROUP}/" 2>/dev/null || true
            cp "console-${TEST_GROUP}.log" "artifacts/${TEST_GROUP}/" 2>/dev/null || true
        '''
    }
    archiveArtifacts artifacts: 'artifacts/**', allowEmptyArchive: true
    sh '''
        ./gradlew --stop || true
        pkill -f idea.main || true
        pkill Xvfb || true
        pkill metacity || true
        rm -rf "$HOME/customInstallDir" || true
    '''
}

// Runs one shard on its own pod.
def runShardOnPod(Map cfg, String shard) {
    podTemplate(inheritFrom: POD_TEMPLATE, yamlMergeStrategy: merge(), yaml: podYaml()) {
        node(env.POD_LABEL) {
            def jdkHome = tool name: JDK_TOOL, type: 'jdk'
            def mavenHome = tool name: MAVEN_TOOL, type: 'maven'
            withEnv(["JAVA_HOME=${jdkHome}", "PATH+JDK=${jdkHome}/bin", "PATH+MAVEN=${mavenHome}/bin",
                     "USE_LOCAL_PLUGIN=${USE_LOCAL_PLUGIN}"]) {
                try {
                    runShard(cfg, shard)
                } finally {
                    collectShardResults(shard)
                }
            }
        }
    }
}

// Entry point. cfg keys:
//   testPackage:     package prefix of the test classes.
//   testClassExample: example of a test class for the TEST_CLASS description.
//   shards:          Map of shard name -> list of test class names (without package).
//                    Adding a shard or a test class is a change to this map only.
def runShardedPipeline(Map cfg) {
    properties([
        disableConcurrentBuilds(abortPrevious: true), // Each PR is its own job, so this only aborts older builds of the same PR.
        buildDiscarder(logRotator(numToKeepStr: '20')),
        parameters([
            string(name: 'TEST_CLASS', defaultValue: '',
                   description: "Fully qualified test class passed to gradle --tests, e.g. ${cfg.testPackage}${cfg.testClassExample}. Several classes can be separated by spaces. Only the shards containing them run, each with its own classes; the build fails if any class is not in a shard. Empty runs all shards in parallel.".toString())
        ])
    ])

    timeout(time: 6, unit: 'HOURS') {
        def selected = selectShards(cfg)

        stage('Validate TEST_CLASS') {
            def unknown = unknownClasses(cfg)
            if (unknown) {
                error "TEST_CLASS contains classes that do not match any test class of this job: ${unknown.join(', ')}"
            }
        }

        // Only the selected shards are started, so skipped shards never request a pod.
        stage('UI tests') {
            def branches = [:]
            for (shard in selected) {
                def name = shard
                branches[name] = { runShardOnPod(cfg, name) }
            }
            parallel branches
        }
    }
}

return this
