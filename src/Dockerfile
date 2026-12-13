
# ==========================================
# Stage 1: Build the Spring Boot application
# ==========================================
FROM maven:3.9-eclipse-temurin-21-jammy AS build

WORKDIR /workspace

# Copy the Maven configuration first so dependency
# downloads can be reused between Docker builds.
COPY pom.xml .

RUN mvn -B dependency:go-offline

# Copy application sources after resolving dependencies.
COPY src ./src

# Integration tests require Docker infrastructure and
# are executed separately before building this image.
RUN mvn -B clean package -DskipTests


# ==========================================
# Stage 2: Run the application
# ==========================================
FROM eclipse-temurin:21-jre-jammy AS runtime

# Install curl for container health checks.
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

# Run the application with an unprivileged user.
RUN groupadd --system --gid 10001 library \
    && useradd --system \
        --uid 10001 \
        --gid library \
        --home-dir /app \
        --shell /usr/sbin/nologin \
        library

WORKDIR /app

# Copy only the executable Spring Boot artifact.
COPY --from=build --chown=10001:10001 \
    /workspace/target/*.jar \
    /app/app.jar

# Never run the Java process as the root user.
USER 10001:10001

EXPOSE 8080

# Leave memory available for threads, native allocations
# and other JVM components outside the Java heap.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError"

# Use the exec form so Java receives container signals.
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
