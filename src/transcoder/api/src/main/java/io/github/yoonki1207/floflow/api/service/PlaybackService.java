package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import io.github.yoonki1207.floflow.api.repository.UploadRepository.Playback;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

@Service
public class PlaybackService {

    private final UploadRepository uploadRepository;
    private final S3Client s3Client;
    private final String bucket;

    public PlaybackService(UploadRepository uploadRepository, S3Client s3Client, S3Properties properties) {
        this.uploadRepository = uploadRepository;
        this.s3Client = s3Client;
        this.bucket = properties.bucket();
    }

    public record HlsFile(String contentType, byte[] bytes) {
    }

    /** Check each file, since a contract or release period can end during playback. */
    public HlsFile read(UUID uploadId, String path) {
        Playback playback = uploadRepository.findPlayback(uploadId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No upload has the id " + uploadId + "."));
        TranscodeJob job = playback.getJob();
        if (job == null || job.getStatus() != TranscodeJobStatus.SUCCEEDED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The latest transcode has not succeeded.");
        }
        if (playback.getRelease() != null
                && !ReleaseService.playable(playback.getRelease(), playback.getDistributor(), job, Instant.now())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This track is outside its playback period.");
        }

        String master = job.getMasterPlaylistKey();
        String key = master.substring(0, master.lastIndexOf('/') + 1) + path;
        try {
            // Each object is a playlist, an init file or a single six-second audio segment.
            ResponseBytes<GetObjectResponse> file = s3Client.getObjectAsBytes(request ->
                    request.bucket(bucket).key(key));
            return new HlsFile(file.response().contentType(), file.asByteArrayUnsafe());
        } catch (NoSuchKeyException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "The requested HLS file was not found.", e);
        } catch (SdkException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not read the HLS file from storage.", e);
        }
    }

}
