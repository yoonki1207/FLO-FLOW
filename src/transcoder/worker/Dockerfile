# The worker's container image. Build the jar first, then the image, from src/transcoder:
#   ./gradlew :worker:bootJar && docker build -t transcoder-worker worker
FROM eclipse-temurin:21-jre-resolute

# ffprobe checks audio. FFmpeg applies cover orientation and cwebp validates and encodes covers.
RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg webp \
    && rm -rf /var/lib/apt/lists/*

# The tools read files from outside, so the app runs as the image's ordinary user.
USER ubuntu
WORKDIR /app
# bootJar's file. The build also writes a "-plain" jar without the libraries, which the pattern leaves out.
COPY build/libs/*-SNAPSHOT.jar app.jar

EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]
