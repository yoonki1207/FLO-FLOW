package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.domain.Distributor;
import io.github.yoonki1207.floflow.api.domain.Release;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import java.time.Instant;

final class PlaybackPolicy {

    private PlaybackPolicy() {
    }

    /**
     * A standalone upload needs only a successful transcode. A release track needs all three:
     * <ol>
     *   <li>the moment is inside the release's availability period. The start is included and
     *       the end is not; no end means the period does not end.</li>
     *   <li>the moment is inside the distributor's contract. The start is included and the end is
     *       not; no end date means the contract does not end.</li>
     *   <li>the track's newest transcode job is SUCCEEDED, so there are files to stream.</li>
     * </ol>
     * Nothing stores the answer. It is worked out on each read, so it changes when a date passes
     * without anything having to update a row.
     *
     * @param latestJob the newest transcode job of the track's upload, or null if it has none
     */
    static boolean isPlayable(Release release, Distributor distributor, TranscodeJob latestJob, Instant now) {
        if (latestJob == null || latestJob.getStatus() != TranscodeJobStatus.SUCCEEDED) {
            return false;
        }
        if (release == null) {
            return true;
        }
        boolean available = !now.isBefore(release.getAvailableFrom())
                && (release.getAvailableUntil() == null || now.isBefore(release.getAvailableUntil()));
        boolean underContract = !now.isBefore(distributor.getContractStartsAt())
                && (distributor.getContractEndsAt() == null || now.isBefore(distributor.getContractEndsAt()));
        return available && underContract;
    }

}
