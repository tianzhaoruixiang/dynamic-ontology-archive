FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -DskipTests dependency:go-offline
COPY src ./src
RUN mvn -q -DskipTests package

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /src/target/archive-backend-0.0.1-SNAPSHOT.jar /app/app.jar
ENV ARCHIVE_DATA_DIR=/data \
    ARCHIVE_FUSEKI_URL=http://fuseki:3030/archive \
    ARCHIVE_TDB2_PATH=/data/tdb2 \
    ARCHIVE_DB_URL=jdbc:postgresql://postgres:5432/archive \
    ARCHIVE_DB_USER=archive \
    ARCHIVE_DB_PASSWORD=archive \
    ARCHIVE_PLATFORM_BASE_URL=http://platform-mocks:11010 \
    ARCHIVE_QIANXUN_BASE_URL=http://qianxun-mocks:18080 \
    ARCHIVE_MINIO_ENDPOINT=http://minio:9000 \
    ARCHIVE_MINIO_ACCESS_KEY=archive \
    ARCHIVE_MINIO_SECRET_KEY=archive-secret
EXPOSE 8080
VOLUME ["/data"]
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
