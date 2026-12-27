FROM eclipse-temurin:21-jre

WORKDIR /app

COPY build/libs/simulator.jar app.jar

EXPOSE 9191

ENTRYPOINT ["java", "-jar", "app.jar"]