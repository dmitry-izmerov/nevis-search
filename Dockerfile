FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew build.gradle settings.gradle ./
COPY gradle gradle
COPY src/main/openapi src/main/openapi
RUN chmod +x gradlew && ./gradlew --no-daemon installDist
COPY src src
RUN ./gradlew --no-daemon clean test installDist

FROM eclipse-temurin:25-jdk
WORKDIR /app
COPY --from=build /src/build/install/nevis-search/ ./
ENV HOME=/tmp DJL_CACHE_DIR=/tmp/djl
USER 10001
EXPOSE 8080
ENTRYPOINT ["/app/bin/nevis-search"]
