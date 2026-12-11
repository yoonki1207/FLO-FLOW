# The worker's container image. Build the jar first, then the image, from src/transcoder:
#   ./gradlew :worker:bootJar && docker build -t transcoder-worker worker
FROM eclipse-temurin:21-jre-resolute

# The worker runs ffprobe on every upload. Ubuntu 26.04 ships FFmpeg 8.0.
RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg \
    && rm -rf /var/lib/apt/lists/*

# ffprobe reads files from outside, so the app runs as the image's ordinary user, not as root.
USER ubuntu
WORKDIR /app
# bootJar's file. The build also writes a "-plain" jar without the libraries, which the pattern leaves out.
COPY build/libs/*-SNAPSHOT.jar app.jar

EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]
