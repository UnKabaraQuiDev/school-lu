FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /build

COPY pclib/pom.xml pclib/pom.xml

# Cache pclib dependencies based only on its pom
RUN mvn -f pclib/pom.xml dependency:go-offline -B

COPY pclib/src pclib/src

RUN mvn -f pclib/pom.xml install -DskipTests -B

COPY pom.xml .

# Cache main project dependencies based only on pom.xml
RUN mvn dependency:go-offline -B

COPY src ./src

RUN mvn clean package -B


FROM eclipse-temurin:21-jre

ARG APP_GIT_REVISION=unknown
LABEL org.opencontainers.image.revision=${APP_GIT_REVISION}

WORKDIR /opt/school-lu

COPY --from=build /build/target/school-lu.jar school-lu.jar

EXPOSE 8080

CMD ["java", \
    "-Djava.security.egd=file:/dev/./urandom", \
    "--add-opens=java.base/java.lang=ALL-UNNAMED", \
    "-Xms512m", \
    "-Xmx1g", \
    "-jar", \
    "school-lu.jar"]