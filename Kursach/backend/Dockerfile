FROM gradle:8.14.3-jdk21 AS build
WORKDIR /app
COPY build.gradle settings.gradle ./
COPY src ./src
RUN gradle --no-daemon bootJar
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/build/libs/lawfirm-backend-0.1.0.jar app.jar
USER 10001
ENTRYPOINT ["java","-jar","app.jar"]
