FROM eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70
WORKDIR /app
COPY --chmod=444 app.jar image/license.sha256 ./
COPY --chmod=555 image/start.sh /app/start.sh
COPY --chown=10001:10001 --chmod=700 image/identity/ /var/lib/lexflow/
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["/app/start.sh"]
