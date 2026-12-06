# syntax=docker/dockerfile:1
# BondX — multi-stage build. Every base image is pinned by tag AND digest (strict pinning mandate).
#
#   docker build -t bondx .
#   docker run --rm -p 8080:8080 bondx                          # web UI + API on http://localhost:8080
#   docker run --rm bondx --bondx.mode=evaluate                 # one-shot evaluation on bundled sample data
#   docker run --rm -v "$PWD/benchmarks/results:/app/benchmarks/results" bondx --bondx.mode=benchmark
#
# Tests are skipped in the image build by default to keep build + run inside the 3-minute budget; the evaluate
# mode itself re-runs the Treasury parity and invariant suites. Build with --build-arg RUN_TESTS=true to run the
# full JUnit suite (about 2 minutes) during the build.

# ---- 1. Frontend: React + TypeScript + Vite -------------------------------------------------------------------
FROM node:24.12.0-bookworm-slim@sha256:7326fb2dbdce998edd72140946851be64ef4a643e8715e138ca467e8e9d92c99 AS frontend
WORKDIR /build/src/frontend
COPY src/frontend/package.json src/frontend/package-lock.json src/frontend/.npmrc ./
RUN npm ci --no-audit --no-fund
COPY src/frontend/ ./
RUN npm run build && npm test

# ---- 2. Backend: Java 21 + Spring Boot, packaged with the built UI as static resources -------------------------
FROM maven:3.9.16-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS backend
ARG RUN_TESTS=false
WORKDIR /build
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline
COPY src/backend ./src/backend
COPY tests ./tests
COPY data ./data
COPY --from=frontend /build/src/frontend/dist ./src/frontend/dist
RUN if [ "$RUN_TESTS" = "true" ]; then mvn -B package; else mvn -B -DskipTests package; fi

# ---- 3. Runtime: JRE only, non-root ------------------------------------------------------------------------------
FROM eclipse-temurin:21.0.12.1_1-jre-noble@sha256:cd35bb33859641c5374415826a5951845104093eaa401cbe9d3d9023444f1c13
WORKDIR /app
RUN groupadd --system bondx && useradd --system --gid bondx --home /app bondx \
    && mkdir -p /app/out /app/benchmarks/results && chown -R bondx:bondx /app
COPY --from=backend --chown=bondx:bondx /build/target/bondx.jar /app/bondx.jar
# The recorded benchmark run, shown on the Performance page labelled as a recorded run (GET /benchmark/recorded).
COPY --chown=bondx:bondx benchmarks/results/latest.json /app/benchmarks/results/latest.json
USER bondx
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/bondx.jar"]
CMD ["--bondx.mode=serve"]
