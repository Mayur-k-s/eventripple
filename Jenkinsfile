pipeline {
    agent any

    options {
        disableConcurrentBuilds()
    }

    environment {
        JAVA_HOME = "${env.JAVA_25_HOME ?: '/opt/java/openjdk-25'}"
        PATH = "${env.JAVA_HOME}/bin:${env.PATH}"
        BACKEND_IMAGE = "eventripple-backend:${env.BUILD_NUMBER}"
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
            }
        }

        stage('Commit Message Format') {
            steps {
                sh './scripts/ci/check-commit-message.sh'
            }
        }

        stage('Unchanged Flyway Files') {
            steps {
                sh './scripts/ci/check-flyway.sh'
            }
        }

        stage('Gitleaks Secret Scan') {
            steps {
                sh './scripts/ci/run-gitleaks.sh "${BUILD_NUMBER}"'
            }
        }

        stage('Maven Enforcer') {
            steps {
                dir('backend') {
                    sh './mvnw -B enforcer:enforce'
                }
                dir('sample-apps') {
                    sh './mvnw -B enforcer:enforce'
                }
            }
        }

        stage('Tests & JaCoCo Gate') {
            steps {
                dir('backend') {
                    sh './mvnw -B clean verify'
                }
                dir('sample-apps') {
                    sh './mvnw -B clean verify'
                }
            }
        }

        stage('PIT Mutation Tests') {
            steps {
                dir('backend') {
                    sh './mvnw -B org.pitest:pitest-maven:mutationCoverage'
                }
            }
        }

        stage('SonarQube Analysis & Quality Gate') {
            steps {
                withSonarQubeEnv('sonarqube') {
                    dir('backend') {
                        sh '''
                            set +x
                            ./mvnw -B org.sonarsource.scanner.maven:sonar-maven-plugin:5.9.0.7382:sonar \
                                -Dsonar.projectKey=eventripple-backend \
                                -Dsonar.projectName="EventRipple Backend" \
                                -Dsonar.coverage.jacoco.xmlReportPaths=target/site/jacoco/jacoco.xml
                        '''
                    }
                }
                timeout(time: 5, unit: 'MINUTES') {
                    waitForQualityGate abortPipeline: true
                }
            }
        }

        stage('Docker Build') {
            steps {
                sh 'docker build -t "${BACKEND_IMAGE}" backend'
            }
        }

        stage('Trivy Image Scan') {
            steps {
                sh './scripts/ci/run-trivy-image.sh "${BACKEND_IMAGE}"'
            }
        }

        stage('Isolated Smoke Test') {
            steps {
                sh './scripts/ci/run-smoke-test.sh "${BACKEND_IMAGE}" "${BUILD_NUMBER}"'
            }
        }
    }

    post {
        always {
            sh '''
                docker rm -f "er-smoke-app-${BUILD_NUMBER}" "er-smoke-mysql-${BUILD_NUMBER}" "er-smoke-rabbit-${BUILD_NUMBER}" >/dev/null 2>&1 || true
                docker network rm "er-smoke-${BUILD_NUMBER}" >/dev/null 2>&1 || true
            '''
            archiveArtifacts artifacts: 'backend/target/site/jacoco/**,backend/target/pit-reports/**', allowEmptyArchive: true
        }
    }
}
