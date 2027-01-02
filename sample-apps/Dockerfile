FROM eclipse-temurin:25.0.2_10-jdk AS build
WORKDIR /app

ARG APP_MODULE=billing-app

COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY producer-core producer-core
COPY billing-app billing-app
COPY crm-app crm-app
COPY support-app support-app
COPY mail-app mail-app
COPY hr-app hr-app

RUN set -eu; \
    chmod +x mvnw; \
    ./mvnw -B -q -pl "${APP_MODULE}" -am -DskipTests package; \
    JAR="$(ls /app/${APP_MODULE}/target/${APP_MODULE}-*.jar | grep -v '\.original$' | head -n 1)"; \
    cp "$JAR" /app/app.jar

FROM eclipse-temurin:25.0.2_10-jre
ARG HEALTH_PORT=8091
ENV HEALTH_PORT=${HEALTH_PORT}

RUN apt-get update && apt-get upgrade -y --no-install-recommends && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* \
    && groupadd --system eventripple && useradd --system --gid eventripple eventripple
WORKDIR /app
RUN mkdir -p /app/logs && chown eventripple:eventripple /app/logs
COPY --from=build /app/app.jar /app/app.jar
USER eventripple

HEALTHCHECK --interval=10s --timeout=3s --start-period=25s --retries=6 \
  CMD curl -fsS "http://127.0.0.1:${HEALTH_PORT}/actuator/health" | grep -q '"status":"UP"' || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
