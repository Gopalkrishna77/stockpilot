FROM eclipse-temurin:21-jdk AS build
WORKDIR /build
COPY mvnw pom.xml ./
COPY .mvn .mvn
# No separate "dependency:go-offline" step: it fails on a password-protected repository that
# Flyway's own build file lists, which normal builds only warn about.
COPY src src
# Tests need PostgreSQL, so CI runs them before this image is built.
RUN sh mvnw -B -ntp package -DskipTests \
 && java -Djarmode=tools -jar target/stockpilot-api.jar extract --destination app

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app && install -d -o app /app
USER app
WORKDIR /app
COPY --from=build --chown=app /build/app ./

ENV JAVA_TOOL_OPTIONS="-Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss512k"

# Starts the app once, without a database, to save its loaded classes. This cuts
# start-up work by about 40%, which matters on a free host with a tenth of a CPU.
RUN DB_URL=jdbc:postgresql://127.0.0.1:1/none DB_USERNAME=none DB_PASSWORD=none \
    java -XX:ArchiveClassesAtExit=app.jsa -Xlog:cds=off -Xlog:cds+dynamic=off \
      -Dspring.context.exit=onRefresh \
      -Dspring.flyway.enabled=false \
      -Dspring.jpa.hibernate.ddl-auto=none \
      -Dspring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect \
      -Dspring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false \
      -jar stockpilot-api.jar

ENV SPRING_PROFILES_ACTIVE=prod
# Render sets PORT itself; 8080 is for running the image anywhere else.
ENV PORT=8080
EXPOSE 8080
ENTRYPOINT ["java", "-XX:SharedArchiveFile=app.jsa", "-jar", "stockpilot-api.jar"]
