FROM eclipse-temurin:17-jre

WORKDIR /app

COPY target/BuildingInspector_Rag-1.0-SNAPSHOT.jar app.jar

EXPOSE 8081

ENTRYPOINT ["java", "-jar", "app.jar"]
