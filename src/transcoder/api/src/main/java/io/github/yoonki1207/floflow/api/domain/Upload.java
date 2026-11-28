package io.github.yoonki1207.floflow.api.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * An original audio file a client uploaded. One row in the {@code uploads} table.
 */
@Entity
@Table(name = "uploads")
public class Upload {

    @Id
    private UUID id;

    private String originalFilename;

    @Enumerated(EnumType.STRING)
    private AudioFormat format;

    private long sizeBytes;

    private Instant createdAt;

    /** JPA needs a no-argument constructor to build objects from rows. */
    protected Upload() {
    }

    public Upload(UUID id, String originalFilename, AudioFormat format, long sizeBytes, Instant createdAt) {
        this.id = id;
        this.originalFilename = originalFilename;
        this.format = format;
        this.sizeBytes = sizeBytes;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public AudioFormat getFormat() {
        return format;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

}
