FROM eclipse-temurin:21-jre
RUN groupadd --system stock && useradd --system --gid stock stock
WORKDIR /app
COPY release/server/ ./
USER stock
EXPOSE 8080
ENTRYPOINT ["/app/bin/server"]
