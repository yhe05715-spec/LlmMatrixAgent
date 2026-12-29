FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY llm-matrix-mcp-server/ ./
RUN mvn -B -ntp -DskipTests package
FROM eclipse-temurin:21-jre-jammy
COPY --from=build /src/target/llm-matrix-mcp-server-*.jar /app.jar
USER 10001
ENTRYPOINT ["java","-jar","/app.jar"]
