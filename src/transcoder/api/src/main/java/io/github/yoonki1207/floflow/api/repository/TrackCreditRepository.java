package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.TrackCredit;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TrackCreditRepository extends JpaRepository<TrackCredit, UUID> {

    /** Every credit of the given tracks, in one query. */
    List<TrackCredit> findByTrackIdIn(Collection<UUID> trackIds);

}
