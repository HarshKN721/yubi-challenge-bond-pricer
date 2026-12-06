# Multi-stage reproducible build for Yubi High-Precision Bond Pricing Engine
FROM maven:3.9.6-eclipse-temurin-21-alpine AS builder
WORKDIR /app

# Copy pinned build descriptor first for layer caching
COPY pom.xml .
RUN mvn dependency:go-offline -B

# Copy source, test suites, and sample market data
COPY src ./src
COPY tests ./tests
COPY data ./data

# Compile, run full invariant/unit/stress test suite, and package
RUN mvn clean test package -B

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
COPY --from=builder /app/target/bond-pricing-engine-1.0.0.jar app.jar
COPY --from=builder /app/data ./data
RUN chown -R appuser:appgroup /app
USER appuser

EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseG1GC", "-Xms256m", "-Xmx1g", "-jar", "app.jar"]
