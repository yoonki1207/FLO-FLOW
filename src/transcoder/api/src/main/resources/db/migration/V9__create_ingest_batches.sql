-- One row per batch a distributor uploaded to the ingest bucket. batch_id is the name of the
-- batch's folder, which the distributor chooses. It is unique per distributor, so a signal file
-- that is reported twice cannot become two rows.
-- status is PROCESSING while any release of the batch still waits, DONE once none does, and
-- REJECTED if the signal file itself could not be used; reason then says why.
-- batch_id is compared byte by byte (utf8mb4_0900_bin), as the storage compares keys. With the
-- default collation "b1" and "B1" would be one batch here and two folders there. With
-- utf8mb4_bin, which ignores spaces at the end, "b1" and "b1 " would be.
CREATE TABLE ingest_batches (
    id             BINARY(16)   NOT NULL,
    distributor_id BINARY(16)   NOT NULL,
    batch_id       VARCHAR(100) COLLATE utf8mb4_0900_bin NOT NULL,
    status         VARCHAR(20)  NOT NULL,
    reason         TEXT         NULL,
    detected_at    DATETIME(6)  NOT NULL,
    finished_at    DATETIME(6)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_ingest_batches_distributor FOREIGN KEY (distributor_id) REFERENCES distributors (id),
    CONSTRAINT uq_ingest_batches_distributor_batch UNIQUE (distributor_id, batch_id)
);

-- One row per release folder the batch's signal file lists. status is PENDING until the folder
-- was looked at, then ACCEPTED (release_id is the release it became), REJECTED (the distributor
-- has to fix something; reason says what), or FAILED (the service could not finish, through no
-- fault of the delivery).
-- reason is TEXT because it can quote a file name the distributor chose, and a key in the
-- storage can be 1024 bytes long.
-- folder is compared byte by byte for the same reason as batch_id above.
CREATE TABLE ingest_batch_releases (
    id              BINARY(16)   NOT NULL,
    ingest_batch_id BINARY(16)   NOT NULL,
    folder          VARCHAR(255) COLLATE utf8mb4_0900_bin NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    release_id      BINARY(16)   NULL,
    reason          TEXT         NULL,
    finished_at     DATETIME(6)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_ingest_batch_releases_batch FOREIGN KEY (ingest_batch_id) REFERENCES ingest_batches (id),
    CONSTRAINT fk_ingest_batch_releases_release FOREIGN KEY (release_id) REFERENCES releases (id),
    CONSTRAINT uq_ingest_batch_releases_folder UNIQUE (ingest_batch_id, folder)
);
