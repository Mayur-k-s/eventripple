pipeline {
    agent any

    stages {
        stage('Checkout') {
            steps {
                checkout scm
            }
        }
        stage('Verify') {
            steps {
                dir('backend') {
                    sh './mvnw clean verify'
                }
            }
        }
    }
}
