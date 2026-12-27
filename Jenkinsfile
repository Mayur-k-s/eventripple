pipeline {
    agent any

    stages {
        stage('Checkout') {
            steps {
                checkout scm
            }
        }
        stage('Verify Backend') {
            steps {
                dir('backend') {
                    sh './mvnw clean verify'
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
    }
}
