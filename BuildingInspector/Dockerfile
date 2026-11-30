FROM eclipse-temurin:17-jre

WORKDIR /app

COPY ruoyi-admin/target/ruoyi-admin.jar app.jar

EXPOSE 80

ENTRYPOINT ["java", "-jar", "app.jar"]
