FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /workspace
COPY backend/ backend/
COPY frontend/ frontend/
WORKDIR /workspace/backend
RUN bash ./mvnw -B -DskipTests package && \
    cp target/retailos-backend-0.1.0-SNAPSHOT.jar /workspace/retailos.jar

FROM eclipse-temurin:21-jre-jammy
WORKDIR /opt/retailos
COPY --from=build /workspace/retailos.jar retailos.jar
COPY deploy/container-entrypoint.sh ./container-entrypoint.sh
ENV SPRING_PROFILES_ACTIVE=prod \
    RETAILOS_BIND_ADDRESS=0.0.0.0 \
    DB_POOL_MIN_IDLE=1 \
    DB_POOL_MAX_SIZE=4
EXPOSE 8080
USER 10001:10001
ENTRYPOINT ["sh", "./container-entrypoint.sh"]
CMD ["--server.port=${PORT:8080}"]
