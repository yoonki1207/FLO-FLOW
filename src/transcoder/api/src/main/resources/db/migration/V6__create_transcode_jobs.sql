-- One row per transcoding run of an upload. A job starts as QUEUED when the api queues its
-- request for the transcode-worker. Its HLS output is stored under hls/{upload_id}/{id}/, which
-- the api works out from the two ids instead of storing it.
CREATE TABLE transcode_jobs (
    id         BINARY(16)  NOT NULL,
    upload_id  BINARY(16)  NOT NULL,
    status     VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_transcode_jobs_upload FOREIGN KEY (upload_id) REFERENCES uploads (id)
);
