package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.dto.UploadResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
public class UploadService {

    /**
     * Accepts a WAV or FLAC file. The file name must have the right extension, and the content
     * must start with that format's signature.
     */
    public UploadResponse upload(MultipartFile file) {
        AudioFormat format = AudioFormat.fromFilename(file.getOriginalFilename())
                .orElseThrow(() -> badRequest("Only .wav and .flac files are accepted."));

        if (!format.matches(readHeader(file))) {
            throw badRequest("The file content is not a valid " + format + " file.");
        }

        return new UploadResponse(file.getOriginalFilename(), file.getSize());
    }

    private static byte[] readHeader(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            return in.readNBytes(AudioFormat.HEADER_LENGTH);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

}
