FROM node:24-bookworm-slim AS ui
WORKDIR /ui
COPY frontend/package*.json ./
RUN npm ci
COPY frontend/angular.json frontend/tsconfig.json ./
COPY frontend/src ./src
RUN npm run build

FROM gradle:9.3.0-jdk21 AS build
WORKDIR /app
COPY backend/build.gradle backend/settings.gradle ./
COPY backend/src ./src
COPY --from=ui /ui/dist/lexflow/browser /ui
RUN gradle --no-daemon bootJar -PangularDist=/ui

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/build/libs/lawfirm-backend-0.1.0.jar app.jar
RUN mkdir -p /var/lib/lexflow && chown 10001 /var/lib/lexflow && chmod 700 /var/lib/lexflow
USER 10001
ENTRYPOINT ["java","-jar","app.jar"]
