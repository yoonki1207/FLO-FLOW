package io.github.yoonki1207.floflow.api.dto;

import io.github.yoonki1207.floflow.api.domain.ReleaseType;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.Contributor;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.ParentalWarningType;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.ValidityPeriod;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A stored release with its tracks. The delivered values keep the names they have in
 * {@link ReleaseDelivery}.
 *
 * @param id the id the server gave this release
 * @param distributorId the distributor that delivered it
 * @param createdAt when the release was stored
 * @param cover the cover and its processing status, or null for a delivery without artwork
 * @param tracks the tracks in playing order: by disc, then by place on the disc
 */
public record ReleaseResponse(
        UUID id,
        UUID distributorId,
        String distributorName,
        String distributorReleaseId,
        String icpn,
        ReleaseType releaseType,
        String displayTitle,
        String displayArtistName,
        String labelName,
        String genre,
        LocalDate releaseDate,
        LocalDate originalReleaseDate,
        String pLine,
        ValidityPeriod validityPeriod,
        Instant createdAt,
        CoverResponse cover,
        List<TrackResponse> tracks) {

    /**
     * @param id the id the server gave this track
     * @param contributors the credits, by role (lyricists, composers, arrangers) and then in the
     *                     order the distributor listed them
     * @param upload the track's audio file: where it stands in the worker's check, and its
     *               newest transcode job
     * @param playable whether the track can be streamed right now. Worked out when the release
     *                 is read, not stored.
     */
    public record TrackResponse(
            UUID id,
            int discNumber,
            int sequenceNumber,
            String isrc,
            String displayTitle,
            String versionTitle,
            String displayArtistName,
            ParentalWarningType parentalWarningType,
            boolean titleTrack,
            List<Contributor> contributors,
            UploadResponse upload,
            boolean playable) {
    }

}
