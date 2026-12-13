package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.config.IngestProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * The bucket distributors upload their batches to. The api reads small JSON files from it, lists
 * the media files of a release, and writes each batch's result file. It never reads an audio
 * file's content from here, apart from the few bytes {@link UploadService} checks.
 */
@Component
public class IngestBucket {

    /** The largest JSON file read. A real one is a few kilobytes. */
    static final long MAX_JSON_BYTES = 1024 * 1024;

    private final S3Client s3Client;
    private final String bucket;

    public IngestBucket(S3Client s3Client, IngestProperties properties) {
        this.s3Client = s3Client;
        this.bucket = properties.bucket();
    }

    /** The bucket's name. A bucket event's path starts with it. */
    public String name() {
        return bucket;
    }

    /**
     * Reads a JSON file a distributor uploaded. The file is untrusted, so its size is checked
     * before its content is read.
     *
     * @throws ResponseStatusException with 400 and the reason, if the file is missing or too
     *                                 large. The checks shared with the HTTP deliveries report a
     *                                 refusal this way, so the ingest does the same and its
     *                                 callers catch one kind of exception.
     */
    public byte[] readJson(String key) {
        String name = key.substring(key.lastIndexOf('/') + 1);
        GetObjectRequest request = GetObjectRequest.builder().bucket(bucket).key(key).build();
        try (ResponseInputStream<GetObjectResponse> in = s3Client.getObject(request)) {
            // The size arrives in the response's headers, before any of the content.
            if (in.response().contentLength() > MAX_JSON_BYTES) {
                // Drops the connection instead of receiving the rest of the file.
                in.abort();
                throw refused(name + " is larger than 1 MB.");
            }
            return in.readAllBytes();
        } catch (NoSuchKeyException e) {
            throw refused(name + " was not found.");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The files below a folder, each named by its path below that folder.
     *
     * @param folder a key prefix that ends in a slash
     */
    public List<DeliveredFile.InBucket> files(String folder) {
        ListObjectsV2Request request = ListObjectsV2Request.builder().bucket(bucket).prefix(folder).build();
        List<DeliveredFile.InBucket> files = new ArrayList<>();
        // The storage answers with at most 1,000 files at a time; the paginator asks for the rest.
        for (S3Object object : s3Client.listObjectsV2Paginator(request).contents()) {
            // Some upload tools show a folder by creating an empty file whose key ends in a slash.
            if (!object.key().endsWith("/")) {
                files.add(new DeliveredFile.InBucket(
                        bucket, object.key(), object.key().substring(folder.length()), object.size(), object.eTag()));
            }
        }
        return files;
    }

    /** Writes a JSON file, replacing one that is already there. */
    public void writeJson(String key, byte[] json) {
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType("application/json")
                .build();
        s3Client.putObject(request, RequestBody.fromBytes(json));
    }

    private static ResponseStatusException refused(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

}
