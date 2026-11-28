package io.github.yoonki1207.floflow.api.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.yoonki1207.floflow.api.service.UploadService;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(UploadController.class)
@Import(UploadService.class)
class UploadControllerTests {

    @Autowired
    MockMvc mockMvc;

    @Test
    void returnsFilenameAndSize() throws Exception {
        var file = file("sample.wav", "RIFF____WAVE");

        mockMvc.perform(multipart("/api/v1/uploads").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filename").value("sample.wav"))
                .andExpect(jsonPath("$.size").value(12));
    }

    @Test
    void explainsWhyAFileIsRejected() throws Exception {
        var file = file("sample.mp3", "ID3_____");

        mockMvc.perform(multipart("/api/v1/uploads").file(file))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Only .wav and .flac files are accepted."));
    }

    private static MockMultipartFile file(String filename, String content) {
        return new MockMultipartFile("file", filename, null, content.getBytes(StandardCharsets.US_ASCII));
    }

}
