# Build context is the repository root so the shared protobuf contracts are available
FROM maven:3.10.3-eclipse-temurin-25-noble AS build
WORKDIR /src
COPY contracts/protobuf contracts/protobuf
COPY services/merchant-service/pom.xml services/merchant-service/pom.xml
COPY services/merchant-service/src services/merchant-service/src
RUN mvn -B -f services/merchant-service/pom.xml -DskipTests package \
 && java -Djarmode=tools -jar services/merchant-service/target/merchant-service-*.jar extract --layers --launcher --destination /extracted \
 && if [ -d /extracted/snapshot-dependencies ]; then cp -a /extracted/snapshot-dependencies/. /extracted/dependencies/; fi

FROM eclipse-temurin:25.0.5.1_2-jre-noble
# Pick up Ubuntu security fixes published after the base image was built
RUN apt-get update && apt-get -y upgrade --no-install-recommends && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/application/ ./
USER 10001:10001
EXPOSE 8081 9090
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-Djava.io.tmpdir=/tmp", "org.springframework.boot.loader.launch.JarLauncher"]
