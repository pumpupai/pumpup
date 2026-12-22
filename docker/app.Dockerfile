# Shared multi-stage Dockerfile for Pump Up JVM services (backend/ce, backend/cloud).
# Build context: the module's target/ directory (filtered by app.Dockerfile.dockerignore); JAR_PATH is the jar's file name.

FROM bellsoft/liberica-runtime-container:jdk-all-27-slim-stream-glibc AS builder

SHELL ["/bin/ash", "-eo", "pipefail", "-c"]

ARG JAR_PATH
ARG AOT_PROFILE=aot

WORKDIR /build
COPY ${JAR_PATH} /build/app.jar

# Unpack Spring Boot 4.2 layered layout and assemble /app for jdeps + Leyden AOT training.
RUN set -eu; \
    java -Djarmode=tools -jar /build/app.jar extract --layers --destination /extracted; \
    mkdir -p /extracted/dependencies /extracted/spring-boot-loader /extracted/snapshot-dependencies /extracted/application /app; \
    cp -a /extracted/dependencies/. /app/; \
    cp -a /extracted/spring-boot-loader/. /app/; \
    cp -a /extracted/snapshot-dependencies/. /app/; \
    cp -a /extracted/application/. /app/

# Derive minimal JRE modules with jdeps + dynamically-loaded modules (TLS/EC, charsets, JMX), then build /opt/jre.
RUN set -eu; \
    deps=$(jdeps \
      --ignore-missing-deps \
      --multi-release 27 \
      --print-module-deps \
      -R \
      --class-path '/app/lib/*' \
      /app/app.jar); \
    pinned="jdk.crypto.ec,jdk.charsets,jdk.management.agent,jdk.naming.dns"; \
    modules=$(printf '%s,%s\n' "$deps" "$pinned" | tr ',' '\n' | grep -v '^$' | sort -u | tr '\n' ',' | sed 's/,$//'); \
    jlink \
      --add-modules "$modules" \
      --strip-debug \
      --no-man-pages \
      --no-header-files \
      --compress=zip-6 \
      --output /opt/jre

# Offline Leyden AOT training run (JEPs 483/514/515: class loading, linking, method profiles).
RUN set -eu; \
    mkdir -p /tmp/aot/cache; \
    /opt/jre/bin/java \
      --enable-preview \
      --enable-native-access=ALL-UNNAMED \
      --add-modules=jdk.management.agent \
      -Dpu.cache.dir=/tmp/aot/cache \
      -Dspring.mongodb.uri=mongodb://127.0.0.1:19999 \
      -Dspring.profiles.active="${AOT_PROFILE}" \
      -Dspring.context.exit=onRefresh \
      -XX:AOTCacheOutput=/app/app.aot \
      -jar /app/app.jar; \
    rm -rf /tmp/aot

FROM bellsoft/alpaquita-linux-base:stream-glibc AS runtime

# Floating stream-glibc packages (ca-certificates + tzdata); non-root UID 1000.
# hadolint ignore=DL3018
RUN apk add --no-cache ca-certificates tzdata \
 && addgroup -g 1000 app \
 && adduser -u 1000 -G app -D -H app \
 && mkdir -p /app /var/app/cache /var/app/data /var/app/uploads \
 && chown -R 1000:1000 /app /var/app

COPY --from=builder /opt/jre /opt/jre
# Copy extracted Spring Boot layers in change-frequency order for registry layer reuse.
COPY --from=builder --chown=1000:1000 /extracted/dependencies/ /app/
COPY --from=builder --chown=1000:1000 /extracted/spring-boot-loader/ /app/
COPY --from=builder --chown=1000:1000 /extracted/snapshot-dependencies/ /app/
COPY --from=builder --chown=1000:1000 /extracted/application/ /app/
COPY --from=builder --chown=1000:1000 /app/app.aot /app/app.aot

ARG OCI_TITLE="pumpup"
ARG OCI_SOURCE="https://github.com/pumpupai/pumpup"
ARG OCI_REVISION=""
ARG OCI_VERSION=""
ARG OCI_CREATED=""

LABEL org.opencontainers.image.title="${OCI_TITLE}" \
      org.opencontainers.image.source="${OCI_SOURCE}" \
      org.opencontainers.image.revision="${OCI_REVISION}" \
      org.opencontainers.image.version="${OCI_VERSION}" \
      org.opencontainers.image.created="${OCI_CREATED}"

ARG DEFAULT_JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -XX:MaxRAMPercentage=60.0 -XX:MinHeapFreeRatio=20 -XX:MaxHeapFreeRatio=30"
ARG DEFAULT_JDK_JAVA_OPTIONS=""
ENV JAVA_TOOL_OPTIONS="${DEFAULT_JAVA_TOOL_OPTIONS}" \
    JDK_JAVA_OPTIONS="${DEFAULT_JDK_JAVA_OPTIONS}" \
    TZ=UTC

USER 1000:1000
WORKDIR /app
EXPOSE 8080

ENTRYPOINT [ \
  "/opt/jre/bin/java", \
  "--enable-preview", \
  "--enable-native-access=ALL-UNNAMED", \
  "--add-modules=jdk.management.agent", \
  "-XX:+ExitOnOutOfMemoryError", \
  "-XX:+HeapDumpOnOutOfMemoryError", \
  "-XX:HeapDumpPath=/var/app/cache/", \
  "-Dspring.devtools.restart.enabled=false", \
  "-Dspring.devtools.livereload.enabled=false", \
  "-Djava.awt.headless=true", \
  "-Duser.timezone=UTC", \
  "-XX:AOTCache=/app/app.aot", \
  "-jar", "/app/app.jar" \
]
