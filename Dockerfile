FROM maven:3.9.9-eclipse-temurin-21 AS dependencies

WORKDIR /build
COPY jitter-pi/pom.xml pom.xml
RUN mvn -B -f pom.xml dependency:copy-dependencies \
    -DincludeScope=runtime \
    -DoutputDirectory=/build/lib

FROM amazoncorretto:25

RUN dnf install -y iputils && dnf clean all

WORKDIR /app

COPY --from=dependencies /build/lib/ ./lib/
ARG JAR_FILE
COPY ${JAR_FILE} app.jar

CMD ["java", "--enable-native-access=ALL-UNNAMED", "-cp", "app.jar:lib/*", "school.sptech.Main"]