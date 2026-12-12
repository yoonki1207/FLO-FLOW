package io.github.yoonki1207.floflow.api.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import io.github.yoonki1207.floflow.api.dto.TranscodeJobResponse;
import io.github.yoonki1207.floflow.api.dto.UploadResponse;
import io.github.yoonki1207.floflow.api.service.UploadService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

/**
 * Checks only the web layer: status codes and JSON. The service is a stand-in, so nothing here
 * validates or stores a file. {@code UploadServiceTests} covers that.
 */
@WebMvcTest(UploadController.class)
class UploadControllerTests {

    private static final Instant CREATED_AT = Instant.parse("2026-01-02T03:04:05Z");

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    UploadService uploadService;

    @Test
    void returnsTheStoredUpload() throws Exception {
        UUID id = UUID.randomUUID();
        when(uploadService.upload(any())).thenReturn(pending(id, "sample.wav", 12));

        mockMvc.perform(multipart("/api/v1/uploads").file(file("sample.wav")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.filename").value("sample.wav"))
                .andExpect(jsonPath("$.size").value(12))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.createdAt").value("2026-01-02T03:04:05Z"));
    }

    @Test
    void explainsWhyAFileIsRejected() throws Exception {
        when(uploadService.upload(any())).thenThrow(
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only .wav and .flac files are accepted."));

        mockMvc.perform(multipart("/api/v1/uploads").file(file("sample.mp3")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Only .wav and .flac files are accepted."));
    }

    @Test
    void listsUploads() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(uploadService.list()).thenReturn(List.of(pending(first, "b.flac", 20), pending(second, "a.wav", 10)));

        mockMvc.perform(get("/api/v1/uploads"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(first.toString()))
                .andExpect(jsonPath("$[0].filename").value("b.flac"))
                .andExpect(jsonPath("$[1].id").value(second.toString()));
    }

    @Test
    void returnsOneUploadWithItsStatus() throws Exception {
        UUID id = UUID.randomUUID();
        when(uploadService.get(id)).thenReturn(
                new UploadResponse(id, "bad.wav", 10, UploadStatus.REJECTED, "Not PCM.", CREATED_AT, null, false));

        mockMvc.perform(get("/api/v1/uploads/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.failureReason").value("Not PCM."))
                .andExpect(jsonPath("$.transcode").isEmpty());
    }

    @Test
    void returnsOneUploadWithItsTranscodeJob() throws Exception {
        UUID id = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        String masterPlaylistKey = "hls/" + id + "/" + jobId + "/master.m3u8";
        when(uploadService.get(id)).thenReturn(new UploadResponse(id, "good.wav", 10, UploadStatus.READY, null, CREATED_AT,
                new TranscodeJobResponse(jobId, TranscodeJobStatus.SUCCEEDED, masterPlaylistKey), true));

        mockMvc.perform(get("/api/v1/uploads/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.transcode.id").value(jobId.toString()))
                .andExpect(jsonPath("$.transcode.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.transcode.masterPlaylistKey").value(masterPlaylistKey));
    }

    @Test
    void answersNotFoundForAnUnknownId() throws Exception {
        UUID id = UUID.randomUUID();
        when(uploadService.get(id)).thenThrow(
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No upload has the id " + id + "."));

        mockMvc.perform(get("/api/v1/uploads/" + id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No upload has the id " + id + "."));
    }

    private static UploadResponse pending(UUID id, String filename, long size) {
        return new UploadResponse(id, filename, size, UploadStatus.PENDING, null, CREATED_AT, null, false);
    }

    private static MockMultipartFile file(String filename) {
        return new MockMultipartFile("file", filename, null, "content".getBytes(StandardCharsets.US_ASCII));
    }

}
