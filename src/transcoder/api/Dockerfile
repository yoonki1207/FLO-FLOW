# The api's container image. Build the jar first, then the image, from src/transcoder:
#   ./gradlew :api:bootJar && docker build -t transcoder-api api
FROM eclipse-temurin:21-jre-resolute

# Run as the image's ordinary user, not as root.
USER ubuntu
WORKDIR /app
# bootJar's file. The build also writes a "-plain" jar without the libraries, which the pattern leaves out.
COPY build/libs/*-SNAPSHOT.jar app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
