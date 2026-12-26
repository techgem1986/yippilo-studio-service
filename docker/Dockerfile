# Multi-stage image for both runtime roles. The API image has no FFmpeg; the worker image adds
# FFmpeg/ffprobe for rendering. Both run the same yippilo-studio-service.jar release artifact.

FROM maven:3.9.14-eclipse-temurin-25 AS build
WORKDIR /workspace
COPY pom.xml mvnw ./
COPY .mvn .mvn
COPY yippilo-studio-domain/pom.xml yippilo-studio-domain/pom.xml
COPY yippilo-studio-application/pom.xml yippilo-studio-application/pom.xml
COPY yippilo-studio-adapters/pom.xml yippilo-studio-adapters/pom.xml
COPY yippilo-studio-api/pom.xml yippilo-studio-api/pom.xml
COPY yippilo-studio-worker/pom.xml yippilo-studio-worker/pom.xml
COPY yippilo-studio-boot/pom.xml yippilo-studio-boot/pom.xml
# Resolve dependencies first so source changes do not invalidate the dependency layer.
RUN ./mvnw -B -q -DskipTests dependency:go-offline || true
COPY yippilo-studio-domain yippilo-studio-domain
COPY yippilo-studio-application yippilo-studio-application
COPY yippilo-studio-adapters yippilo-studio-adapters
COPY yippilo-studio-api yippilo-studio-api
COPY yippilo-studio-worker yippilo-studio-worker
COPY yippilo-studio-boot yippilo-studio-boot
RUN ./mvnw -B -DskipTests -Dspotless.check.skip=true -Dcyclonedx.skip=true package

FROM eclipse-temurin:25-jre AS api-runtime
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
RUN useradd --system --uid 10001 --create-home yippilo \
    && mkdir -p /var/lib/yippilo/mail \
    && chown -R yippilo:yippilo /var/lib/yippilo \
    && chmod 700 /var/lib/yippilo/mail
COPY --from=build /workspace/yippilo-studio-boot/target/yippilo-studio-service.jar /app/app.jar
USER yippilo
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]

FROM eclipse-temurin:25-jre AS worker-runtime
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ffmpeg fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
RUN useradd --system --uid 10001 --create-home yippilo && mkdir -p /work && chown yippilo /work
COPY --from=build /workspace/yippilo-studio-boot/target/yippilo-studio-service.jar /app/app.jar
USER yippilo
WORKDIR /work
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "/app/app.jar"]
