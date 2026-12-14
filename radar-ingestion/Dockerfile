# syntax=docker/dockerfile:1

# ---------------------------------------------------------------------------
# Build stage. The context is the repository root, so the whole reactor is
# available; only the modules this service needs are copied in.
# ---------------------------------------------------------------------------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# Dependency layer first: only POMs are copied, so Docker reuses the downloaded
# repository until a POM actually changes. Without this split every source edit
# would re-download the world.
COPY pom.xml ./
COPY radar-domain/pom.xml radar-domain/
COPY radar-shared/pom.xml radar-shared/
COPY radar-ingestion/pom.xml radar-ingestion/
COPY radar-api/pom.xml radar-api/
RUN mvn -B -ntp -Dmaven.wagon.http.retryHandler.count=3 -pl radar-ingestion -am dependency:go-offline -DskipTests

# Source layer: invalidated by code changes, but the layer above survives.
COPY .mvn/ .mvn/
COPY radar-domain/src radar-domain/src
COPY radar-shared/src radar-shared/src
COPY radar-ingestion/src radar-ingestion/src
RUN mvn -B -ntp -Dmaven.wagon.http.retryHandler.count=3 -pl radar-ingestion -am package -DskipTests -Dspotless.check.skip=true

# ---------------------------------------------------------------------------
# Runtime stage. JRE only, unprivileged user, 256 MB heap as the t3.micro budget
# requires. JAVA_TOOL_OPTIONS below carries every JVM flag; compose files leave it alone.
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S radar && adduser -S -G radar radar
WORKDIR /app
COPY --from=build /workspace/radar-ingestion/target/radar-ingestion-*.jar /app/radar-ingestion.jar
USER radar
EXPOSE 8081
# The JVM's memory flags live here and only here: neither compose file sets JAVA_TOOL_OPTIONS,
# because a value there replaces this one wholesale. The heap is not what grows; what lives beside
# it is capped too, and C1 alone compiles less code into less memory. Measured and argued in
# docs/configuration.md, "Stage 11"; JvmMemoryFlagsWiringTest keeps all four files agreeing.
ENV JAVA_TOOL_OPTIONS="-Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=64m -XX:MaxMetaspaceSize=128m -Xss512k -XX:MaxDirectMemorySize=64m -XX:+ExitOnOutOfMemoryError"
# --enable-preview lives on the command line, NOT in JAVA_TOOL_OPTIONS. StructuredTaskScope is a
# preview API in Java 21 and its classfiles refuse to load without the flag, so this is not a
# tunable: the image cannot run without it. Every layer above can replace an environment variable
# wholesale -- docker compose already did, which is how this broke once -- and none of them can
# replace the entrypoint by accident. Heap stays in JAVA_TOOL_OPTIONS, where overriding it is
# somebody's intent rather than a silent amputation. See docs/adr/0008.
ENTRYPOINT ["java", "--enable-preview", "-jar", "/app/radar-ingestion.jar"]
