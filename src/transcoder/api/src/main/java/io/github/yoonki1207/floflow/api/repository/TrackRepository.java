package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.Track;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TrackRepository extends JpaRepository<Track, UUID> {

    /** A release's tracks, in no particular order. Spring Data writes the query from the method name. */
    List<Track> findByReleaseId(UUID releaseId);

}
