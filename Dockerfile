# syntax=docker/dockerfile:1
# MyServers API. Build: docker build -t myservers-api .   Run: see deploy/compose.yml in the web repository.
# Configuration comes from the environment only (.env.example); nothing secret is baked into the image.

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
COPY src src
# The project packages an executable WAR (embedded Tomcat): it runs with java -jar like a jar.
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package \
    && cp "$(ls target/*.war | head -n 1)" /app.war

FROM eclipse-temurin:21-jre
RUN groupadd --system app && useradd --system --gid app --home-dir /app app \
    && mkdir -p /app/images && chown app:app /app/images
WORKDIR /app
COPY --from=build /app.war app.war
USER app
ENV SPRING_PROFILES_ACTIVE=prod \
    SERVER_PORT=8070 \
    IMAGES_PATH=/app/images/ \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
VOLUME ["/app/images"]
EXPOSE 8070
# No curl in the image: bash opens the socket itself.
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=5 \
  CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8070 && printf "GET /actuator/health HTTP/1.0\r\nHost: localhost\r\n\r\n" >&3 && grep -q "\"UP\"" <&3'
ENTRYPOINT ["java", "-jar", "/app/app.war"]
