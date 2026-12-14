FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /build
COPY .mvn/ .mvn/
COPY --chmod=755 mvnw ./
COPY pom.xml ./
COPY src/main/ src/main/
COPY scripts/db.changelog-compose.yaml scripts/demo-data.sql src/main/resources/db/changelog/
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre-ubi10-minimal
WORKDIR /app
COPY --from=build /build/target/staff-*.jar /app/staff.jar
USER 10001:10001
EXPOSE 8080
CMD ["java", "-jar", "staff.jar"]
