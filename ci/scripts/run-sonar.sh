#!/usr/bin/env sh
set +x
set -eu

cd backend
./mvnw -B org.sonarsource.scanner.maven:sonar-maven-plugin:5.9.0.7382:sonar \
    -Dsonar.projectKey=eventripple-backend \
    -Dsonar.projectName="EventRipple Backend" \
    -Dsonar.coverage.jacoco.xmlReportPaths=target/site/jacoco/jacoco.xml
