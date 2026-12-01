package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.OutboxMessage;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OutboxMessageRepository extends JpaRepository<OutboxMessage, Long> {

    /** The oldest messages that still have to be sent, at most 100. */
    List<OutboxMessage> findTop100ByPublishedAtIsNullOrderByIdAsc();

}
