pipeline {
    agent any

    stages {
        stage('Checkout') {
            steps {
                checkout scm
            }
        }
        stage('Verify Backend & JaCoCo Gate') {
            steps {
                dir('backend') {
                    sh './mvnw clean verify'
                }
            }
        }
        stage('Mutation Tests (PIT)') {
            steps {
                dir('backend') {
                    sh './mvnw org.pitest:pitest-maven:mutationCoverage'
                }
            }
        }
        stage('Verify Sample Apps') {
            steps {
                dir('sample-apps') {
                    sh './mvnw clean verify'
                }
            }
        }
        stage('SonarQube Analysis') {
            when {
                expression { env.SONAR_HOST_URL != null && env.SONAR_TOKEN != null }
            }
            steps {
                sh 'sonar-scanner'
            }
        }
        stage('Docker Build') {
            steps {
                sh 'docker build -t eventripple-backend:${BUILD_NUMBER} backend'
            }
        }
    }
    post {
        always {
            archiveArtifacts artifacts: 'backend/target/site/jacoco/**,backend/target/pit-reports/**', allowEmptyArchive: true
        }
    }
}
