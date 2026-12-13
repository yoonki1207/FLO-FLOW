-- A release with no cover has no row. A failed image never changes an audio upload.
CREATE TABLE release_covers (
    id                BINARY(16)   NOT NULL,
    release_id        BINARY(16)   NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    original_key      VARCHAR(255) NOT NULL,
    status            VARCHAR(20)  NOT NULL,
    original_width    INT          NULL,
    original_height   INT          NULL,
    thumbnail_key     VARCHAR(255) NULL,
    medium_key        VARCHAR(255) NULL,
    failure_reason    VARCHAR(500) NULL,
    created_at        DATETIME(6)  NOT NULL,
    finished_at       DATETIME(6)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_release_covers_release FOREIGN KEY (release_id) REFERENCES releases (id),
    CONSTRAINT uq_release_covers_release UNIQUE (release_id),
    INDEX idx_release_covers_pending (status, created_at)
);
