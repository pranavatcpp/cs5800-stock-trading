# One Dockerfile for all three services: docker build --build-arg MODULE=<module> .
# Stage 1 builds the whole Maven reactor once (tests run in CI / mvn verify, not here).
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY shared/pom.xml shared/
COPY market-data-service/pom.xml market-data-service/
COPY trading-service/pom.xml trading-service/
COPY api-portfolio-service/pom.xml api-portfolio-service/
COPY acceptance-tests/pom.xml acceptance-tests/
RUN mvn -B -q dependency:go-offline -pl shared,market-data-service,trading-service,api-portfolio-service -am || true
COPY . .
ARG MODULE
RUN mvn -B -q -DskipTests package -pl ${MODULE} -am \
 && cp ${MODULE}/target/${MODULE}-*-exec.jar /app.jar

# Stage 2: just the JRE and the runnable jar.
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 1001 app
USER app
COPY --from=build /app.jar /app.jar
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app.jar"]
