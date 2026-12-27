FROM docker:29.5.3-cli AS docker-cli
FROM eclipse-temurin:25.0.2_10-jdk AS jdk25

FROM jenkins/jenkins:2.580.2-lts-jdk21

USER root
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl jq \
    && rm -rf /var/lib/apt/lists/*

COPY --from=docker-cli /usr/local/bin/docker /usr/local/bin/docker
COPY --from=jdk25 /opt/java/openjdk /opt/java/openjdk-25

ENV JAVA_25_HOME=/opt/java/openjdk-25

COPY ci/plugins.txt /usr/share/jenkins/ref/plugins.txt
RUN jenkins-plugin-cli --plugin-file /usr/share/jenkins/ref/plugins.txt

USER jenkins
