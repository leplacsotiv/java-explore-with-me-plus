FROM eclipse-temurin:21-jre

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl jq \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
ARG JAR_FILE
COPY ${JAR_FILE} app.jar
COPY --chmod=755 docker/healthcheck.sh /usr/local/bin/ewm-healthcheck

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
