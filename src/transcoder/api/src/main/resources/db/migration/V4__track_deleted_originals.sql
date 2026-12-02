-- The original of a REJECTED upload is deleted from S3 once its retention period ends. The row
-- stays as the record of the upload; original_deleted_at says when its file was removed, and
-- NULL means the file is still stored.
-- The index serves the scheduled jobs that look for uploads by status and age.
ALTER TABLE uploads
    ADD COLUMN original_deleted_at DATETIME(6) NULL,
    ADD INDEX idx_uploads_status_created_at (status, created_at);
