# syntax=docker/dockerfile:1.7

# -----------------------------------------------------------------------------
# Stage 1: Build :backend distribution on JDK 25 LTS
# -----------------------------------------------------------------------------
FROM eclipse-temurin:25-jdk AS builder

WORKDIR /workspace

# Copy only root Gradle wrapper/build metadata and :backend build script first
# so dependency resolution layers stay cached across backend/src edits.
COPY gradlew ./
COPY gradle/wrapper ./gradle/wrapper
COPY gradle/libs.versions.toml ./gradle/libs.versions.toml
COPY settings.gradle.kts build.gradle.kts gradle.properties ./
COPY backend/build.gradle.kts ./backend/build.gradle.kts

# Gradle 9 requires included subproject directories (:app, :benchmark) to exist
# even when only :backend is built; leaving them empty avoids applying AGP or
# requiring an Android SDK inside the container.
RUN mkdir -p app benchmark contract-test-support \
    && sed -i 's/\r$//' gradlew \
    && chmod +x gradlew

# Warm Gradle wrapper, plugins, and :backend compile/runtime dependencies.
RUN --mount=type=cache,target=/root/.gradle/caches \
    --mount=type=cache,target=/root/.gradle/wrapper \
    ./gradlew :backend:installDist --no-daemon

# Copy :backend sources and build the production distribution.
COPY backend/src ./backend/src

RUN --mount=type=cache,target=/root/.gradle/caches \
    --mount=type=cache,target=/root/.gradle/wrapper \
    ./gradlew :backend:installDist --no-daemon

# Split third-party runtime jars from the Tempo application jar so the runtime
# image caches dependency jars independently from frequent application builds.
RUN mkdir -p /opt/tempo/deps /opt/tempo/app \
    && find backend/build/install/backend/lib -maxdepth 1 -type f -name '*.jar' ! -name 'backend*.jar' -exec cp {} /opt/tempo/deps/ \; \
    && find backend/build/install/backend/lib -maxdepth 1 -type f -name 'backend*.jar' -exec cp {} /opt/tempo/app/ \;

# -----------------------------------------------------------------------------
# Stage 2: Minimal non-root JRE 25 LTS runtime image
# -----------------------------------------------------------------------------
FROM eclipse-temurin:25-jre AS runtime

LABEL org.opencontainers.image.title="Tempo Backend" \
      org.opencontainers.image.description="Tempo & Habits Ktor backend service (JDK 25 LTS)" \
      org.opencontainers.image.source="https://github.com/sherrerapiqueras/tempo"

RUN groupadd --system --gid 10001 tempo \
    && useradd --system --uid 10001 --gid tempo --home-dir /app --shell /usr/sbin/nologin tempo \
    && mkdir -p /app/lib \
    && chown -R tempo:tempo /app

WORKDIR /app

# Layer 1: third-party runtime dependency jars (cached unless versions change)
COPY --from=builder --chown=tempo:tempo /opt/tempo/deps/ /app/lib/

# Layer 2: Tempo :backend application jar (changes on source edits only)
COPY --from=builder --chown=tempo:tempo /opt/tempo/app/ /app/lib/

USER tempo:tempo

ENV PORT=8080
EXPOSE 8080

# Exec-form ENTRYPOINT ensures Java runs as PID 1 for clean SIGTERM handling.
# Default CMD starts the Ktor Netty server; override CMD to
# `com.mandrecode.tempo.backend.core.db.MigrateMainKt` for pre-deploy Flyway jobs.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-XX:+UseCompactObjectHeaders", "-cp", "/app/lib/*"]
CMD ["com.mandrecode.tempo.backend.MainKt"]
