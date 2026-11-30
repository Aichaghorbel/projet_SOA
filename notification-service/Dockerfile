# =====================================================================
# EduCampus Notification Service — Multi-stage Dockerfile
# Cloud-native: non-root user, health check, tiny JRE image
# =====================================================================

# ── Stage 1: Build ───────────────────────────────────────────────────
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

COPY pom.xml .
RUN mvn dependency:go-offline -B

COPY src ./src
RUN mvn clean package -DskipTests -B

# ── Stage 2: Runtime ─────────────────────────────────────────────────
FROM eclipse-temurin:17-jre-alpine AS runtime
WORKDIR /app

RUN addgroup -S educampus && adduser -S notification -G educampus

COPY --from=build /build/target/notification-service-*.jar app.jar
RUN chown notification:educampus app.jar

USER notification

EXPOSE 8086

HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=3 \
  CMD wget -qO- http://localhost:8086/actuator/health | grep -q "UP" || exit 1

ENTRYPOINT ["java", \
  "-XX:+UseContainerSupport", \
  "-XX:MaxRAMPercentage=75.0", \
  "-Djava.security.egd=file:/dev/./urandom", \
  "-jar", "app.jar"]
