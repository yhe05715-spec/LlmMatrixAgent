# Build context is the repository root.
FROM node:24-bookworm-slim AS frontend
WORKDIR /src
COPY llm-matrix-platform-frontend/package*.json ./
RUN npm ci
COPY llm-matrix-platform-frontend/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY llm-matrix-platform/ /workspace/llm-matrix-platform/
COPY --from=frontend /src/dist/ /workspace/llm-matrix-platform/llm-matrix-platform-server/src/main/resources/static/
RUN mvn -B -ntp -f llm-matrix-platform/pom.xml -DskipTests package \
    && install -D "$(find llm-matrix-platform/llm-matrix-platform-server/target -maxdepth 1 -type f -name '*.jar' ! -name 'original-*' | head -n 1)" /out/app.jar

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 --home-dir /app appuser
COPY --from=build /workspace/out/app.jar /app/app.jar
USER 10001
EXPOSE 8080 8082
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
