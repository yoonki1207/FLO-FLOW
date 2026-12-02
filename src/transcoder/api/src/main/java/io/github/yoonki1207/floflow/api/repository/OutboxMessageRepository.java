package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.OutboxMessage;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface OutboxMessageRepository extends JpaRepository<OutboxMessage, Long> {

    /** The oldest messages that still have to be sent, at most 100. */
    List<OutboxMessage> findTop100ByPublishedAtIsNullOrderByIdAsc();

    /**
     * Deletes the messages published before the cutoff, in one DELETE statement. A message not
     * yet published has a NULL published_at, which is never "before" anything, so it is kept.
     *
     * @return how many messages were deleted
     */
    @Transactional
    @Modifying
    @Query("delete from OutboxMessage m where m.publishedAt < :cutoff")
    int deletePublishedBefore(Instant cutoff);

}
