package io.github.yoonki1207.floflow.api.dto;

import io.github.yoonki1207.floflow.api.domain.CreditRole;
import io.github.yoonki1207.floflow.api.domain.ReleaseType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * One release as a distributor delivers it: the release itself and its tracks, without the media
 * files. The names follow DDEX ERN terms. The JSON a distributor sends is read straight into
 * this record, and it is the only input the storing code takes, so another format can be
 * accepted later by building this same record from it.
 *
 * <p>Nothing here is checked yet. {@code ReleaseService} checks every value before it stores
 * anything.
 *
 * @param distributorReleaseId the distributor's own id for the release
 * @param icpn the release's barcode number (UPC or EAN)
 * @param displayTitle the release title as shown to listeners
 * @param displayArtistName the release artist as shown to listeners
 * @param genre optional
 * @param releaseDate the date shown as the release date
 * @param originalReleaseDate optional: when the release first came out, for a re-release
 * @param pLine optional: who owns the recording rights, such as "℗ 2026 Label"
 * @param validityPeriod the period the release may be streamed
 * @param coverFileName optional: the name of the one image sent with this release
 * @param soundRecordings the tracks, at least one
 */
public record ReleaseDelivery(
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
        String coverFileName,
        List<SoundRecording> soundRecordings) {

    /**
     * @param startDateTime from when the release may be streamed
     * @param endDateTime optional: until when; null means no end has been set
     */
    public record ValidityPeriod(Instant startDateTime, Instant endDateTime) {
    }

    /**
     * One track.
     *
     * <p>The two numbers and {@code titleTrack} are {@code Integer} and {@code Boolean}, not
     * {@code int} and {@code boolean}. A value missing from the JSON then arrives as null, and
     * the service refuses it by name. A primitive would fail while the JSON is read, with an
     * answer that names no field.
     *
     * @param discNumber which disc the track is on, from 1
     * @param sequenceNumber the track's place on its disc, from 1
     * @param isrc the recording's code, the same on every release the recording appears on
     * @param versionTitle optional: what sets this version apart, such as "Inst."
     * @param titleTrack whether this is the release's lead track
     * @param contributors the lyricists, composers, and arrangers; may be empty
     * @param fileName the name of this track's audio file among the files sent with the delivery
     */
    public record SoundRecording(
            Integer discNumber,
            Integer sequenceNumber,
            String isrc,
            String displayTitle,
            String versionTitle,
            String displayArtistName,
            ParentalWarningType parentalWarningType,
            Boolean titleTrack,
            List<Contributor> contributors,
            String fileName) {
    }

    public record Contributor(CreditRole role, String name) {
    }

    /** Whether a track has lyrics or content unsuitable for minors. */
    public enum ParentalWarningType {

        EXPLICIT,
        NOT_EXPLICIT

    }

}
