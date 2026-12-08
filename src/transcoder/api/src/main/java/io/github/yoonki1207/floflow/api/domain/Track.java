package io.github.yoonki1207.floflow.api.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * One track of a release. One row in the {@code tracks} table.
 */
@Entity
@Table(name = "tracks")
public class Track {

    @Id
    private UUID id;

    /** The release this track is on. */
    private UUID releaseId;

    /** The upload that holds this track's audio file. */
    private UUID uploadId;

    private int discNumber;

    private int trackNumber;

    private String isrc;

    private String title;

    /** What sets this version apart, such as "Inst." or "Remastered", or null. */
    private String versionTitle;

    private String displayArtist;

    // Named by hand: the field is "explicit", the column is "is_explicit".
    @Column(name = "is_explicit")
    private boolean explicit;

    @Column(name = "is_title_track")
    private boolean titleTrack;

    /** JPA needs a no-argument constructor to build objects from rows. */
    protected Track() {
    }

    public Track(UUID id, UUID releaseId, UUID uploadId, int discNumber, int trackNumber, String isrc, String title,
            String versionTitle, String displayArtist, boolean explicit, boolean titleTrack) {
        this.id = id;
        this.releaseId = releaseId;
        this.uploadId = uploadId;
        this.discNumber = discNumber;
        this.trackNumber = trackNumber;
        this.isrc = isrc;
        this.title = title;
        this.versionTitle = versionTitle;
        this.displayArtist = displayArtist;
        this.explicit = explicit;
        this.titleTrack = titleTrack;
    }

    public UUID getId() {
        return id;
    }

    public UUID getReleaseId() {
        return releaseId;
    }

    public UUID getUploadId() {
        return uploadId;
    }

    public int getDiscNumber() {
        return discNumber;
    }

    public int getTrackNumber() {
        return trackNumber;
    }

    public String getIsrc() {
        return isrc;
    }

    public String getTitle() {
        return title;
    }

    public String getVersionTitle() {
        return versionTitle;
    }

    public String getDisplayArtist() {
        return displayArtist;
    }

    public boolean isExplicit() {
        return explicit;
    }

    public boolean isTitleTrack() {
        return titleTrack;
    }

}
