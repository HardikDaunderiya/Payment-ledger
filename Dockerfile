# syntax=docker/dockerfile:1

# --- build: compile the Spring Boot jar with the Gradle wrapper ---------------
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
COPY src src
# Tests run in CI before the image is built; here we only package.
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon --console=plain bootJar

# --- run: JRE only, non-root -------------------------------------------------
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN groupadd --system payledger && useradd --system --gid payledger payledger
COPY --from=build /workspace/build/libs/payledger-0.0.1-SNAPSHOT.jar app.jar
USER payledger
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
