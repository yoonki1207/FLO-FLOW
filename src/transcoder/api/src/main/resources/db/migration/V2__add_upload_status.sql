-- Tracks the worker's check of each upload.
-- PENDING: stored, waiting for the check. READY: passed. REJECTED: failed, see failure_reason.
-- Rows that existed before this migration were never checked, so they start as PENDING.
ALTER TABLE uploads
    ADD COLUMN status         VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    ADD COLUMN failure_reason VARCHAR(500) NULL;
