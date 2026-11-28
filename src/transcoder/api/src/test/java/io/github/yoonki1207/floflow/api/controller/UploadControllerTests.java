package io.github.yoonki1207.floflow.api.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.yoonki1207.floflow.api.dto.UploadResponse;
import io.github.yoonki1207.floflow.api.service.UploadService;
import java.nio.charset.StandardCharsets;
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

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    UploadService uploadService;

    @Test
    void returnsTheStoredUpload() throws Exception {
        UUID id = UUID.randomUUID();
        when(uploadService.upload(any())).thenReturn(new UploadResponse(id, "sample.wav", 12));

        mockMvc.perform(multipart("/api/v1/uploads").file(file("sample.wav")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.filename").value("sample.wav"))
                .andExpect(jsonPath("$.size").value(12));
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

    private static MockMultipartFile file(String filename) {
        return new MockMultipartFile("file", filename, null, "content".getBytes(StandardCharsets.US_ASCII));
    }

}
