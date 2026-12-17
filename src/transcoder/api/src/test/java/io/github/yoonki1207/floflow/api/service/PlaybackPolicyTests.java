package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.yoonki1207.floflow.api.domain.Distributor;
import io.github.yoonki1207.floflow.api.domain.Release;
import io.github.yoonki1207.floflow.api.domain.ReleaseType;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlaybackPolicyTests {

    private static final UUID DISTRIBUTOR_ID = UUID.randomUUID();
    private static final Instant AVAILABLE_FROM = Instant.parse("2026-03-01T09:00:00Z");
    private static final Instant NOW = Instant.parse("2026-06-01T00:00:00Z");
    private static final Instant AVAILABLE_UNTIL = Instant.parse("2026-09-01T09:00:00Z");

    @Test
    void aStandaloneUploadNeedsOnlyASuccessfulTranscode() {
        TranscodeJob job = new TranscodeJob(UUID.randomUUID(), UUID.randomUUID(), NOW);

        assertThat(PlaybackPolicy.isPlayable(null, null, null, NOW)).isFalse();
        assertThat(PlaybackPolicy.isPlayable(null, null, job, NOW)).isFalse();

        job.succeed("hls/u/j/master.m3u8");
        assertThat(PlaybackPolicy.isPlayable(null, null, job, NOW)).isTrue();
    }

    @Test
    void aTrackIsPlayableFromTheStartOfItsPeriodUpToButNotAtItsEnd() {
        Release release = release(AVAILABLE_FROM, AVAILABLE_UNTIL);
        Distributor distributor = distributor(null);
        TranscodeJob job = succeededJob();

        assertThat(PlaybackPolicy.isPlayable(release, distributor, job, AVAILABLE_FROM.minusNanos(1))).isFalse();
        assertThat(PlaybackPolicy.isPlayable(release, distributor, job, AVAILABLE_FROM)).isTrue();
        assertThat(PlaybackPolicy.isPlayable(release, distributor, job, AVAILABLE_UNTIL.minusNanos(1))).isTrue();
        assertThat(PlaybackPolicy.isPlayable(release, distributor, job, AVAILABLE_UNTIL)).isFalse();
    }

    @Test
    void aPeriodWithNoEndDoesNotEnd() {
        Release release = release(AVAILABLE_FROM, null);

        assertThat(PlaybackPolicy.isPlayable(release, distributor(null), succeededJob(),
                Instant.parse("2099-01-01T00:00:00Z"))).isTrue();
    }

    @Test
    void aTrackIsPlayableOnlyWhileItsDistributorsContractHasNotEnded() {
        Release release = release(AVAILABLE_FROM, null);
        TranscodeJob job = succeededJob();

        // No end date: the contract does not end.
        assertThat(PlaybackPolicy.isPlayable(release, distributor(null), job, NOW)).isTrue();
        assertThat(PlaybackPolicy.isPlayable(release, distributor(NOW.plusNanos(1)), job, NOW)).isTrue();
        assertThat(PlaybackPolicy.isPlayable(release, distributor(NOW), job, NOW)).isFalse();
        assertThat(PlaybackPolicy.isPlayable(release, distributor(NOW.minusSeconds(1)), job, NOW)).isFalse();
    }

    @Test
    void aTrackIsPlayableOnlyOnceItsDistributorsContractHasStarted() {
        Release release = release(AVAILABLE_FROM, null);
        TranscodeJob job = succeededJob();

        assertThat(PlaybackPolicy.isPlayable(release, distributor(NOW.plusNanos(1), null), job, NOW)).isFalse();
        assertThat(PlaybackPolicy.isPlayable(release, distributor(NOW, null), job, NOW)).isTrue();
    }

    @Test
    void aTrackIsPlayableOnlyOnceItsNewestTranscodeJobSucceeded() {
        Release release = release(AVAILABLE_FROM, null);
        Distributor distributor = distributor(null);
        TranscodeJob queued = new TranscodeJob(UUID.randomUUID(), UUID.randomUUID(), NOW);

        assertThat(PlaybackPolicy.isPlayable(release, distributor, null, NOW)).isFalse();
        assertThat(PlaybackPolicy.isPlayable(release, distributor, queued, NOW)).isFalse();
        assertThat(PlaybackPolicy.isPlayable(release, distributor, succeededJob(), NOW)).isTrue();
    }

    private static Distributor distributor(Instant contractEndsAt) {
        return distributor(Instant.parse("2026-01-01T00:00:00Z"), contractEndsAt);
    }

    private static Distributor distributor(Instant contractStartsAt, Instant contractEndsAt) {
        return new Distributor(DISTRIBUTOR_ID, "Distributor A", contractStartsAt, contractEndsAt,
                Instant.parse("2026-01-01T00:00:00Z"));
    }

    private static Release release(Instant availableFrom, Instant availableUntil) {
        return new Release(UUID.randomUUID(), DISTRIBUTOR_ID, "A-1001", "8800000000017", "Spring Day", "Artist A",
                ReleaseType.ALBUM, "Spring Label", null, LocalDate.parse("2026-03-01"), null, null,
                availableFrom, availableUntil, Instant.parse("2026-02-01T00:00:00Z"));
    }

    private static TranscodeJob succeededJob() {
        TranscodeJob job = new TranscodeJob(UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-02-01T00:00:00Z"));
        job.succeed("hls/u/j/master.m3u8");
        return job;
    }

}
