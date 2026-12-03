FROM amazoncorretto:25

RUN dnf install -y iputils && dnf clean all

WORKDIR /app

ARG JAR_FILE
COPY ${JAR_FILE} app.jar

CMD ["java", "--enable-native-access=ALL-UNNAMED", "-jar", "app.jar"]