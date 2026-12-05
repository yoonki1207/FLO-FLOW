-- When the api last asked the worker to check an upload. An upload still PENDING some time after
-- that is asked about again, in case the request or its verdict was lost on the way.
-- Rows that existed before this migration were asked once, when they were created.
ALTER TABLE uploads
    ADD COLUMN validation_requested_at DATETIME(6) NULL;

UPDATE uploads SET validation_requested_at = created_at;

ALTER TABLE uploads
    MODIFY COLUMN validation_requested_at DATETIME(6) NOT NULL;
