FROM eclipse-temurin:21.0.13.1_2-jdk-noble AS build
WORKDIR /build
RUN apt-get update && apt-get install -y --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*
COPY .mvn .mvn
COPY pom.xml mvnw ./
COPY src/main src/main
COPY docker/HttpHealthProbe.java ./
RUN --mount=type=cache,target=/root/.m2 sh ./mvnw -B -ntp -DskipTests package \
    && javac HttpHealthProbe.java

FROM eclipse-temurin:21.0.13.1_2-jre-noble
WORKDIR /opt/app
COPY --from=build /build/target/manulattice.jar /build/HttpHealthProbe.class ./
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/opt/app/manulattice.jar"]
