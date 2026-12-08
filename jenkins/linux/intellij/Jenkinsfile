pipeline {
    agent { label params.AGENT_LABEL }

    options {
        skipDefaultCheckout(true)
        disableConcurrentBuilds(abortPrevious: true)
        timestamps()
        buildDiscarder(logRotator(numToKeepStr: '20'))
        timeout(time: 6, unit: 'HOURS')
    }

    parameters {
        string(name: 'TEST_CLASS', defaultValue: 'io.openliberty.tools.intellij.it.GradleSingleModMPProjectTest', description: 'Test class or pattern passed to gradle --tests. Empty runs all tests')
        string(name: 'AGENT_LABEL', defaultValue: 'linux', description: 'Label of the Linux agent that runs the tests')
        booleanParam(name: 'INSTALL_BASE_SOFTWARE', defaultValue: false, description: 'Run setup.sh installBaseSoftware (needs sudo): curl, unzip, Xvfb, metacity, Docker')
    }

    environment {
        USE_LOCAL_PLUGIN = 'false'
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
                sh 'git clean -fdx -e test-tools/'
            }
        }

        stage('Install tools') {
            steps {
                script {
                    if (params.INSTALL_BASE_SOFTWARE) {
                        sh 'bash ./src/test/resources/ci/scripts/setup.sh installBaseSoftware'
                    }
                }
                sh '''
                    for tool in "jdk-*:installJDK" "apache-maven-*:installMaven" "gradle-*:installGradle"; do
                        if ! ls -d test-tools/liberty-dev-tools/${tool%%:*} >/dev/null 2>&1; then
                            bash ./src/test/resources/ci/scripts/setup.sh "${tool##*:}"
                        fi
                    done
                '''
            }
        }

        stage('Build plugin') {
            steps {
                sh '''
                    . ./src/test/resources/ci/scripts/jenkins-env.sh
                    ./gradlew buildPlugin -PuseLocal=false
                '''
            }
        }

        stage('Run tests') {
            steps {
                sh '''
                    . ./src/test/resources/ci/scripts/jenkins-env.sh
                    bash ./src/test/resources/ci/scripts/run.sh
                '''
            }
        }
    }

    post {
        always {
            junit allowEmptyResults: true, testResults: 'build/test-results/test/*.xml'
            archiveArtifacts artifacts: 'build/reports/**,build/junit.out,remoteServer.log', allowEmptyArchive: true
            sh '''
                ./gradlew --stop || true
                pkill -f idea.main || true
                pkill Xvfb || true
                pkill metacity || true
                rm -rf "$HOME/customInstallDir" || true
            '''
        }
    }
}
