package io.github.yoonki1207.floflow.api.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * One person credited on a track. One row in the {@code track_credits} table.
 */
@Entity
@Table(name = "track_credits")
public class TrackCredit {

    @Id
    private UUID id;

    /** The track this credit belongs to. */
    private UUID trackId;

    @Enumerated(EnumType.STRING)
    private CreditRole role;

    private String name;

    /** The person's place among the track's credits of the same role, counted from 1. */
    private int sortOrder;

    /** JPA needs a no-argument constructor to build objects from rows. */
    protected TrackCredit() {
    }

    public TrackCredit(UUID id, UUID trackId, CreditRole role, String name, int sortOrder) {
        this.id = id;
        this.trackId = trackId;
        this.role = role;
        this.name = name;
        this.sortOrder = sortOrder;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTrackId() {
        return trackId;
    }

    public CreditRole getRole() {
        return role;
    }

    public String getName() {
        return name;
    }

    public int getSortOrder() {
        return sortOrder;
    }

}
