// Shared label filter of the Linux Jenkins jobs (gradleTest, mavenTest and lsp4jakartaTest).
// Loaded by each Jenkinsfile with `load`; see shouldRun().
//
// Mirrors the GitHub Actions behavior (see "Running CI on a Pull Request" in DEVELOPING.md):
// tests of a pull request run only when the PR has one of the required labels.
// Builds that are not for a pull request (branches, scheduled runs) always run.

// Returns true if the build should run its tests. requiredLabels: the PR must have at least one of them.
// Must be called from a node, since it runs a shell command.
def shouldRun(List<String> requiredLabels) {
    if (!env.CHANGE_ID) {
        return true
    }
    // The values are passed through the environment and never interpolated into the script.
    withEnv(["REQUIRED_LABELS=${requiredLabels.join(' ')}"]) {
        // Exit code: 0 = PR has a required label, 1 = it has none, 2 = labels could not be read.
        int status = sh(returnStatus: true, script: '''#!/bin/bash
            set -o pipefail
            repo=$(echo "$CHANGE_URL" | sed -E 's#^https://github.com/([^/]+/[^/]+)/pull/.*#\\1#')
            labels=$(curl -fsS --retry 3 "https://api.github.com/repos/${repo}/issues/${CHANGE_ID}/labels") || exit 2
            for label in $REQUIRED_LABELS; do
                echo "$labels" | grep -Fq "\\"name\\": \\"${label}\\"" && exit 0
            done
            exit 1
        ''')
        if (status == 2) {
            error "Could not read the labels of pull request ${env.CHANGE_ID}"
        }
        if (status != 0) {
            echo "Skipping tests: pull request ${env.CHANGE_ID} does not have any of the labels: ${requiredLabels.join(', ')}. " +
                 "Add a label and run the build again to run the tests."
            currentBuild.result = 'NOT_BUILT'
        }
        return status == 0
    }
}

return this
