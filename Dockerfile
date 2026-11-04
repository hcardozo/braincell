# Build stage: compiles the application with Maven
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml ./
RUN mvn -q dependency:go-offline
COPY src src
RUN mvn -q package -DskipTests

# Runtime stage: only the JRE and the executable jar
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --create-home braincell
USER braincell
COPY --from=build /app/target/BrainCell-*.jar app.jar
# Sized for small instances (e.g. Render free: 512 MB); the heap uses at most 70 % of the container memory
ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Xss512k"
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
