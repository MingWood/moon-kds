# Moon Cloud server image (DESIGN.md §7.4.2). Build from the repo root:
#   docker build -f cloud/server/Dockerfile -t moon-kds-cloud .
# The Android app is left out of the build (no SDK here), so only the core and the server compile.

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
RUN ./gradlew --version --no-daemon -q
COPY core core
COPY cloud cloud
RUN ./gradlew :cloud:server:installDist --no-daemon -q -x test

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 --home-dir /app kds
COPY --from=build /src/cloud/server/build/install/moon-kds-cloud /app
USER kds
# Prod shares a t3.small with Moonbase: keep the JVM small and predictable. Compose also caps the
# container (cloud/deploy/compose.kds.yml).
ENV JAVA_OPTS="-Xms64m -Xmx192m -XX:MaxMetaspaceSize=96m -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError" \
    KDS_PORT=8080 KDS_INTERNAL_PORT=8081
EXPOSE 8080 8081
# No curl in the image: bash's /dev/tcp is enough to ask /kds/health for a 200.
HEALTHCHECK --interval=15s --timeout=5s --start-period=40s --retries=3 \
    CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/${KDS_PORT}; printf 'GET /kds/health HTTP/1.0\\r\\n\\r\\n' >&3; head -1 <&3 | grep -q ' 200 '"]
ENTRYPOINT ["/app/bin/moon-kds-cloud"]
