# ============================================================
# Stage 1: Build Spring Boot executable JAR
# ============================================================
FROM maven:3.9.9-eclipse-temurin-17-alpine AS builder
WORKDIR /build

COPY pom.xml .
RUN mvn -B -q dependency:go-offline || true

COPY src ./src
RUN mvn -B -q clean package -DskipTests \
    && cp target/unseen-letter-*.jar /build/app.jar

# ============================================================
# Stage 2: Minimal JRE 17 runtime
# ============================================================
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

ENV TZ=Asia/Shanghai \
    SERVER_PORT=8080 \
    JAVA_OPTS=""

RUN apk add --no-cache tzdata curl \
    && cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime \
    && echo "Asia/Shanghai" > /etc/timezone \
    && addgroup -g 1000 -S unseen \
    && adduser -u 1000 -S -G unseen unseen \
    && mkdir -p /app/config /app/pages /app/logs \
    && chown -R unseen:unseen /app

COPY --from=builder --chown=unseen:unseen /build/app.jar /app/app.jar

USER unseen
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
    CMD curl -fsS "http://127.0.0.1:${SERVER_PORT}/healthz" >/dev/null || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Djava.security.egd=file:/dev/./urandom -jar /app/app.jar --server.port=${SERVER_PORT} --spring.config.additional-location=optional:file:/app/config/ --app.pages-dir=/app/pages/ --app.log-dir=/app/logs"]
