package io.github.yoonki1207.floflow.api.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(UploadController.class)
class UploadControllerTests {

    @Autowired
    MockMvc mockMvc;

    @Test
    void returnsFilenameAndSize() throws Exception {
        var file = new MockMultipartFile("file", "sample.wav", "audio/wav", new byte[] {1, 2, 3});

        mockMvc.perform(multipart("/api/v1/uploads").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filename").value("sample.wav"))
                .andExpect(jsonPath("$.size").value(3));
    }

}
