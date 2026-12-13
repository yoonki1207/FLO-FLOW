package io.github.yoonki1207.floflow.api.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "release_covers")
public class ReleaseCover {

    public enum Status {
        PENDING, SUCCEEDED, REJECTED, FAILED
    }

    @Id
    private UUID id;
    private UUID releaseId;
    private String originalFilename;
    private String originalKey;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Integer originalWidth;
    private Integer originalHeight;
    private String thumbnailKey;
    private String mediumKey;
    private String failureReason;
    private Instant createdAt;
    private Instant finishedAt;

    protected ReleaseCover() {
    }

    public ReleaseCover(UUID id, UUID releaseId, String originalFilename, String originalKey, Instant createdAt) {
        this.id = id;
        this.releaseId = releaseId;
        this.originalFilename = originalFilename;
        this.originalKey = originalKey;
        this.status = Status.PENDING;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getReleaseId() {
        return releaseId;
    }

    public Status getStatus() {
        return status;
    }

    public Integer getOriginalWidth() {
        return originalWidth;
    }

    public Integer getOriginalHeight() {
        return originalHeight;
    }

    public String getThumbnailKey() {
        return thumbnailKey;
    }

    public String getMediumKey() {
        return mediumKey;
    }

    public String getFailureReason() {
        return failureReason;
    }

}
