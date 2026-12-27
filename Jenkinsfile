pipeline {
    agent any

    options {
        timestamps()
        disableConcurrentBuilds()
    }

    environment {
        JAVA_HOME = "${env.JAVA_25_HOME ?: '/opt/java/openjdk-25'}"
        PATH = "${env.JAVA_HOME}/bin:${env.PATH}"
        GITLEAKS_IMAGE = 'ghcr.io/gitleaks/gitleaks:v8.30.1'
        TRIVY_IMAGE = 'aquasec/trivy:0.77.0'
        MYSQL_IMAGE = 'mysql:8.4.13.1'
        RABBITMQ_IMAGE = 'rabbitmq:4.4.2-management'
        BACKEND_IMAGE = "eventripple-backend:${env.BUILD_NUMBER}"
        SMOKE_NET = "er-smoke-${env.BUILD_NUMBER}"
        SMOKE_MYSQL = "er-smoke-mysql-${env.BUILD_NUMBER}"
        SMOKE_RABBIT = "er-smoke-rabbit-${env.BUILD_NUMBER}"
        SMOKE_APP = "er-smoke-app-${env.BUILD_NUMBER}"
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
            }
        }

        stage('Commit Message Format') {
            steps {
                sh '''
                    set -eu
                    MSG=$(git log -1 --pretty=%s)
                    echo "Checking HEAD commit subject: ${MSG}"
                    echo "${MSG}" | grep -Eq '^(feat|fix|refactor|test|docs|chore|build|ci|perf)(\\([a-z0-9-]+\\))?: .+' || {
                        echo "Commit message must follow Conventional Commits (e.g. feat: ..., fix: ..., ci: ...)"
                        exit 1
                    }
                '''
            }
        }

        stage('Unchanged Flyway Files') {
            steps {
                sh 'sha256sum -c ci/flyway-checksums.sha256'
            }
        }

        stage('Gitleaks Secret Scan') {
            steps {
                sh '''
                    set -eu
                    CID="er-gitleaks-${BUILD_NUMBER}"
                    trap 'docker rm -f "${CID}" >/dev/null 2>&1 || true' EXIT
                    docker create --name "${CID}" "${GITLEAKS_IMAGE}" detect --source=/repo --redact --no-banner >/dev/null
                    docker cp . "${CID}:/repo"
                    docker start -a "${CID}"
                '''
            }
        }

        stage('Maven Enforcer') {
            steps {
                dir('backend') {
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
                sh '''
                    set -eu
                    docker run --rm \
                        -v /var/run/docker.sock:/var/run/docker.sock \
                        -v eventripple-trivy-cache:/root/.cache/ \
                        "${TRIVY_IMAGE}" image \
                        --scanners vuln \
                        --timeout 10m \
                        --severity HIGH,CRITICAL \
                        --exit-code 1 \
                        --no-progress \
                        "${BACKEND_IMAGE}"
                '''
            }
        }

        stage('Isolated Smoke Test') {
            steps {
                sh '''
                    set +x
                    set -eu
                    DB_PASS=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \\n')
                    ROOT_PASS=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \\n')
                    MQ_PASS=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \\n')
                    JWT_KEY=$(head -c 36 /dev/urandom | od -An -tx1 | tr -d ' \\n')

                    docker network create "${SMOKE_NET}" >/dev/null

                    docker run -d --name "${SMOKE_MYSQL}" --network "${SMOKE_NET}" \
                        -e MYSQL_DATABASE=eventripple_smoke \
                        -e MYSQL_USER=smoke \
                        -e MYSQL_PASSWORD="${DB_PASS}" \
                        -e MYSQL_ROOT_PASSWORD="${ROOT_PASS}" \
                        "${MYSQL_IMAGE}" >/dev/null

                    docker run -d --name "${SMOKE_RABBIT}" --network "${SMOKE_NET}" \
                        -e RABBITMQ_DEFAULT_USER=smoke \
                        -e RABBITMQ_DEFAULT_PASS="${MQ_PASS}" \
                        "${RABBITMQ_IMAGE}" >/dev/null

                    echo "Waiting for ephemeral MySQL..."
                    i=0
                    until docker exec -e MYSQL_PWD="${ROOT_PASS}" "${SMOKE_MYSQL}" mysqladmin ping -h 127.0.0.1 -u root --silent >/dev/null 2>&1; do
                        i=$((i + 1))
                        if [ "$i" -ge 30 ]; then
                            echo "Ephemeral MySQL did not become healthy"
                            exit 1
                        fi
                        sleep 2
                    done

                    echo "Waiting for ephemeral RabbitMQ..."
                    i=0
                    until docker exec "${SMOKE_RABBIT}" rabbitmq-diagnostics -q ping >/dev/null 2>&1; do
                        i=$((i + 1))
                        if [ "$i" -ge 30 ]; then
                            echo "Ephemeral RabbitMQ did not become healthy"
                            exit 1
                        fi
                        sleep 2
                    done

                    docker run -d --name "${SMOKE_APP}" --network "${SMOKE_NET}" \
                        -e SPRING_PROFILES_ACTIVE=dev \
                        -e SERVER_PORT=8080 \
                        -e DB_HOST="${SMOKE_MYSQL}" \
                        -e DB_PORT=3306 \
                        -e DB_NAME=eventripple_smoke \
                        -e DB_USER=smoke \
                        -e DB_PASSWORD="${DB_PASS}" \
                        -e RABBITMQ_HOST="${SMOKE_RABBIT}" \
                        -e RABBITMQ_PORT=5672 \
                        -e RABBITMQ_USER=smoke \
                        -e RABBITMQ_PASSWORD="${MQ_PASS}" \
                        -e JWT_SECRET="${JWT_KEY}" \
                        -e EVENTRIPPLE_NOTIFY_MODE=mock \
                        "${BACKEND_IMAGE}" >/dev/null

                    echo "Waiting for ephemeral EventRipple app..."
                    i=0
                    until docker exec "${SMOKE_APP}" curl -fsS http://127.0.0.1:8080/actuator/health/readiness 2>/dev/null | grep -q '"status":"UP"'; do
                        i=$((i + 1))
                        if [ "$i" -ge 45 ]; then
                            echo "Smoke app failed readiness check:"
                            docker logs --tail 60 "${SMOKE_APP}" || true
                            exit 1
                        fi
                        sleep 2
                    done

                    echo "Readiness:"
                    docker exec "${SMOKE_APP}" curl -fsS http://127.0.0.1:8080/actuator/health/readiness
                    echo ""
                    echo "Health:"
                    HEALTH=$(docker exec "${SMOKE_APP}" curl -fsS http://127.0.0.1:8080/actuator/health)
                    echo "${HEALTH}" | grep -q '"status":"UP"' || { echo "Health not UP: ${HEALTH}"; exit 1; }
                    echo "Smoke test passed with status UP (no dev data touched)."
                '''
            }
        }
    }

    post {
        always {
            sh '''
                docker rm -f "${SMOKE_APP}" "${SMOKE_MYSQL}" "${SMOKE_RABBIT}" >/dev/null 2>&1 || true
                docker network rm "${SMOKE_NET}" >/dev/null 2>&1 || true
            '''
            archiveArtifacts artifacts: 'backend/target/site/jacoco/**,backend/target/pit-reports/**', allowEmptyArchive: true
        }
    }
}
