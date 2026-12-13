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

        assertThat(OrphanOriginalCleanup.ownerIdOf("originals/" + id + ".flac", "originals/")).contains(id);
    }

    @Test
    void recognizesOnlyTheTwoGeneratedVariants() {
        UUID id = UUID.randomUUID();
        String prefix = "covers/processed/";
        assertThat(OrphanOriginalCleanup.ownerIdOf(prefix + id + "/150.webp", prefix)).contains(id);
        assertThat(OrphanOriginalCleanup.ownerIdOf(prefix + id + "/500.webp", prefix)).contains(id);
        assertThat(OrphanOriginalCleanup.ownerIdOf(prefix + id + "/other.webp", prefix)).isEmpty();
    }

    @Test
    void findsNoIdInAKeyThisAppDidNotWrite() {
        assertThat(OrphanOriginalCleanup.ownerIdOf("originals/not-an-upload.wav", "originals/")).isEmpty();
        assertThat(OrphanOriginalCleanup.ownerIdOf("originals/" + UUID.randomUUID(), "originals/")).isEmpty();
    }

}
