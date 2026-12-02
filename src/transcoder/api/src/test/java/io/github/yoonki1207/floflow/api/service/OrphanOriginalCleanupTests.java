package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Listing and deleting run against real MinIO in ApiApplicationTests. This covers reading keys.
 */
class OrphanOriginalCleanupTests {

    @Test
    void readsTheUploadIdFromAKeyThisAppWrote() {
        UUID id = UUID.randomUUID();

        assertThat(OrphanOriginalCleanup.uploadIdOf("originals/" + id + ".flac")).contains(id);
    }

    @Test
    void findsNoIdInAKeyThisAppDidNotWrite() {
        assertThat(OrphanOriginalCleanup.uploadIdOf("originals/not-an-upload.wav")).isEmpty();
        assertThat(OrphanOriginalCleanup.uploadIdOf("originals/" + UUID.randomUUID())).isEmpty();
    }

}
