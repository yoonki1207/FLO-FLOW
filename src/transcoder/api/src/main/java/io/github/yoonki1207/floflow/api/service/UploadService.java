package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import io.github.yoonki1207.floflow.api.dto.UploadResponse;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import io.github.yoonki1207.floflow.api.repository.UploadRepository.Details;
import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import io.github.yoonki1207.floflow.common.UploadValidationResult;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Service
public class UploadService {

    private static final Logger log = LoggerFactory.getLogger(UploadService.class);

    /** Shown to the client. The real cause is in the worker's log, not here. */
    static final String VALIDATION_FAILED_REASON = "The server could not finish checking the file.";

    private final S3Client s3Client;
    private final String bucket;
    private final UploadRepository uploadRepository;
    private final OutboxService outbox;
    private final TranscodeJobService transcodeJobService;
    private final TransactionTemplate transaction;

    public UploadService(S3Client s3Client, S3Properties s3Properties, UploadRepository uploadRepository,
            OutboxService outbox, TranscodeJobService transcodeJobService, TransactionTemplate transaction) {
        this.s3Client = s3Client;
        this.bucket = s3Properties.bucket();
        this.uploadRepository = uploadRepository;
        this.outbox = outbox;
        this.transcodeJobService = transcodeJobService;
        this.transaction = transaction;
    }

    /**
     * A file that is stored in S3 and has no upload row yet.
     *
     * @param id the id the file is stored under, and the id its upload row will have
     * @param filename the file name the client sent
     * @param sizeBytes the file size in bytes
     */
    public record StoredOriginal(UUID id, String filename, AudioFormat format, long sizeBytes) {
    }

    /**
     * Accepts a WAV or FLAC file, stores it, records it, and asks the worker to check it. The
     * deeper check happens later in the worker, so the upload starts as PENDING.
     */
    public UploadResponse upload(MultipartFile part) {
        DeliveredFile file = new DeliveredFile.Sent(part);
        AudioFormat format = check(file);
        // The file goes in first, so a row never points at a file that is not there. It stays
        // outside the transaction, so a slow 1 GB upload does not hold a database connection.
        StoredOriginal original = store(file, format);
        // The row and the request to check it are saved together or not at all. RabbitMQ is not
        // touched here; the outbox relay sends the request, so an outage only delays it.
        Upload upload = transaction.execute(status -> record(original));

        // A new upload has not been checked yet, so it has no transcode job.
        return UploadResponse.from(upload, null, false);
    }

    /**
     * Checks a file without storing anything: its name must have the right extension, and its
     * content must start with that format's signature.
     *
     * @return the file's format
     * @throws ResponseStatusException with 400 and the reason, if the file is not acceptable
     */
    public AudioFormat check(DeliveredFile file) {
        AudioFormat format = AudioFormat.fromFilename(file.name())
                .orElseThrow(() -> badRequest("Only .wav and .flac files are accepted."));

        if (!format.matches(readHeader(file))) {
            throw badRequest("The file content is not a valid " + format + " file.");
        }
        return format;
    }

    /**
     * Stores a checked file in S3 under a new id. The database is not touched, so this can run
     * outside a transaction; {@link #record} writes the row afterwards.
     */
    public StoredOriginal store(DeliveredFile file, AudioFormat format) {
        UUID id = UUID.randomUUID();
        String key = originalKey(id, format);
        switch (file) {
            case DeliveredFile.Sent sent -> {
                PutObjectRequest request = PutObjectRequest.builder().bucket(bucket).key(key).build();
                try (InputStream in = sent.part().getInputStream()) {
                    // Streams the file, so even a 1 GB upload is never held in memory.
                    s3Client.putObject(request, RequestBody.fromInputStream(in, sent.size()));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            // The storage copies the file itself, so its bytes never pass through this app.
            case DeliveredFile.InBucket dropped -> s3Client.copyObject(CopyObjectRequest.builder()
                    .sourceBucket(dropped.bucket())
                    .sourceKey(dropped.key())
                    .destinationBucket(bucket)
                    .destinationKey(key)
                    .build());
        }
        return new StoredOriginal(id, file.name(), format, file.size());
    }

    /**
     * Records a stored file as a PENDING upload and queues the request to check it. Both are
     * written in the caller's transaction, so they are saved if and only if the caller's own
     * changes are. MANDATORY makes a call outside a transaction fail at once.
     *
     * <p>The upload's creation time is the moment of this call, not the moment its file was
     * sent. The deadline for the worker's verdict counts from the creation time, and the worker
     * cannot start before the row and its request exist.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Upload record(StoredOriginal original) {
        Upload saved = uploadRepository.save(new Upload(
                original.id(), original.filename(), original.format(), original.sizeBytes(), Instant.now()));
        outbox.enqueue(UploadQueues.VALIDATION_REQUESTS,
                new UploadValidationRequest(original.id(), originalKey(original.id(), original.format())));
        return saved;
    }

    /** All uploads, newest first, each with its newest transcode job. */
    public List<UploadResponse> list() {
        List<Details> uploads = uploadRepository.findAllDetailsNewestFirst();
        // One query for the jobs of all uploads, instead of one per upload.
        Map<UUID, TranscodeJob> latestJobs = transcodeJobService.latestJobs(
                uploads.stream().map(details -> details.upload().getId()).toList());
        Instant now = Instant.now();
        return uploads.stream()
                .map(details -> response(details, latestJobs.get(details.upload().getId()), now))
                .toList();
    }

    /** One upload, with its current status and its newest transcode job. */
    public UploadResponse get(UUID id) {
        Details details = uploadRepository.findDetails(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No upload has the id " + id + "."));
        return response(details, transcodeJobService.latestJob(id).orElse(null), Instant.now());
    }

    private static UploadResponse response(Details details, TranscodeJob job, Instant now) {
        boolean playable = ReleaseService.playable(details.release(), details.distributor(), job, now);
        return UploadResponse.from(details.upload(), job, playable);
    }

    /**
     * Records the worker's verdict. A passing verdict makes the upload READY from any other
     * status and starts its transcoding. Once READY, the upload keeps that status: a later
     * verdict, passing or not, changes nothing and starts no second job.
     *
     * <p>A pass wins over a rejection because only a rejection can be wrong. A pass means
     * ffprobe read the file. A rejection can also come from ffprobe failing for reasons that
     * have nothing to do with the file, such as running out of memory, and the same upload can
     * be checked more than once. Because READY is never left, an upload becomes READY once, so
     * its transcoding starts once.
     */
    public void applyValidationResult(UploadValidationResult result) {
        // The status and the transcode request are saved together or not at all. With only the
        // status saved, the redelivered verdict would find the upload READY, start nothing, and
        // the upload would never be transcoded.
        transaction.executeWithoutResult(status -> {
            Optional<Upload> found = uploadRepository.findById(result.uploadId());
            if (found.isEmpty()) {
                log.warn("Ignoring a verdict for unknown upload {}", result.uploadId());
                return;
            }

            Upload upload = found.get();
            if (upload.getStatus() == UploadStatus.READY) {
                log.info("Upload {} is already READY, so the {} verdict is ignored",
                        upload.getId(), result.valid() ? "passing" : "rejecting");
                return;
            }

            if (!result.valid()) {
                upload.reject(result.reason());
                uploadRepository.save(upload);
                return;
            }

            upload.markReady();
            uploadRepository.save(upload);
            transcodeJobService.start(upload);
        });
    }

    /**
     * Records that the worker gave up on an upload's check. Only a PENDING upload changes: if a
     * verdict already arrived, for example from another request for the same upload, it is kept.
     *
     * <p>The check and the change are one UPDATE statement. Reading the row and saving it back
     * would write every column, so a verdict committed in between would be replaced by FAILED.
     * The dead-letter listener that calls this and the verdict listener run on different
     * threads, so that can happen.
     */
    public void markValidationFailed(UUID uploadId) {
        if (uploadRepository.failIfPending(uploadId, VALIDATION_FAILED_REASON) == 0) {
            log.info("Upload {} is unknown or no longer PENDING, so the failed check is ignored", uploadId);
            return;
        }
        log.warn("Upload {} is FAILED: the worker gave up checking it after its retries", uploadId);
    }

    /**
     * Where an original is stored: {@code originals/{id}.{extension}}. The key never contains
     * the client's file name, which could collide or carry unsafe characters.
     */
    static String originalKey(UUID id, AudioFormat format) {
        return "originals/" + id + "." + format.extension();
    }

    /** The file's leading bytes, where its format's signature is. */
    private byte[] readHeader(DeliveredFile file) {
        return switch (file) {
            case DeliveredFile.Sent sent -> {
                try (InputStream in = sent.part().getInputStream()) {
                    yield in.readNBytes(AudioFormat.HEADER_LENGTH);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            // A range request: the storage sends only these bytes, not the whole file.
            case DeliveredFile.InBucket dropped -> s3Client.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(dropped.bucket())
                    .key(dropped.key())
                    .range("bytes=0-" + (AudioFormat.HEADER_LENGTH - 1))
                    .build()).asByteArray();
        };
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

}
