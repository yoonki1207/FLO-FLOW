package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TranscodeJobRepository extends JpaRepository<TranscodeJob, UUID> {
}
