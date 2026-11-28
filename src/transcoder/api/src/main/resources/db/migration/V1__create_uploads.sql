-- One row per original audio file a client uploaded.
-- The file itself lives in S3 under originals/{id}.{extension}.
CREATE TABLE uploads (
    id                BINARY(16)   NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    format            VARCHAR(10)  NOT NULL,
    size_bytes        BIGINT       NOT NULL,
    created_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id)
);
