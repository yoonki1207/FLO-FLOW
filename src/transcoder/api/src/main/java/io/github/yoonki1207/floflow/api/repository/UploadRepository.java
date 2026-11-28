package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.Upload;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UploadRepository extends JpaRepository<Upload, UUID> {

    /** All uploads, newest first. Spring Data writes the query from the method name. */
    List<Upload> findAllByOrderByCreatedAtDesc();

}
