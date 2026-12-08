package io.github.yoonki1207.floflow.api.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A single, an EP, or an album a distributor delivered. One row in the {@code releases} table.
 */
@Entity
@Table(name = "releases")
public class Release {

    @Id
    private UUID id;

    /** The distributor that delivered this release. */
    private UUID distributorId;

    /** The distributor's own id for this release. */
    private String distributorReleaseId;

    private String upc;

    private String title;

    private String displayArtist;

    @Enumerated(EnumType.STRING)
    private ReleaseType releaseType;

    private String labelName;

    private String genre;

    private LocalDate releaseDate;

    /** When the release first came out, if that was before {@link #releaseDate}; otherwise null. */
    private LocalDate originalReleaseDate;

    private String pLine;

    /** From when the release may be streamed. */
    private Instant availableFrom;

    /** Until when the release may be streamed, or null if no end has been set. */
    private Instant availableUntil;

    private Instant createdAt;

    /** JPA needs a no-argument constructor to build objects from rows. */
    protected Release() {
    }

    public Release(UUID id, UUID distributorId, String distributorReleaseId, String upc, String title,
            String displayArtist, ReleaseType releaseType, String labelName, String genre, LocalDate releaseDate,
            LocalDate originalReleaseDate, String pLine, Instant availableFrom, Instant availableUntil,
            Instant createdAt) {
        this.id = id;
        this.distributorId = distributorId;
        this.distributorReleaseId = distributorReleaseId;
        this.upc = upc;
        this.title = title;
        this.displayArtist = displayArtist;
        this.releaseType = releaseType;
        this.labelName = labelName;
        this.genre = genre;
        this.releaseDate = releaseDate;
        this.originalReleaseDate = originalReleaseDate;
        this.pLine = pLine;
        this.availableFrom = availableFrom;
        this.availableUntil = availableUntil;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getDistributorId() {
        return distributorId;
    }

    public String getDistributorReleaseId() {
        return distributorReleaseId;
    }

    public String getUpc() {
        return upc;
    }

    public String getTitle() {
        return title;
    }

    public String getDisplayArtist() {
        return displayArtist;
    }

    public ReleaseType getReleaseType() {
        return releaseType;
    }

    public String getLabelName() {
        return labelName;
    }

    public String getGenre() {
        return genre;
    }

    public LocalDate getReleaseDate() {
        return releaseDate;
    }

    public LocalDate getOriginalReleaseDate() {
        return originalReleaseDate;
    }

    public String getPLine() {
        return pLine;
    }

    public Instant getAvailableFrom() {
        return availableFrom;
    }

    public Instant getAvailableUntil() {
        return availableUntil;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

}
