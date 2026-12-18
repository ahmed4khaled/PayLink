FROM eclipse-temurin:27-jre-ubi10-minimal

WORKDIR /app

# Actuator health checks use curl in the container.
RUN microdnf install -y curl-minimal && microdnf clean all

COPY target/paylink-0.0.1-SNAPSHOT.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
