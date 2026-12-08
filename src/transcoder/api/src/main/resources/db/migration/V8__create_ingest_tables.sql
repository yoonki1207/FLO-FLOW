-- One row per distributor: a company that delivers releases to the service under a supply
-- contract. contract_ends_at NULL means the contract has no fixed end. Whether a track can be
-- played is worked out from these dates when it is read, so nothing has to change a row when a
-- contract ends.
-- The name is unique because it is how an operator tells distributors apart.
CREATE TABLE distributors (
    id                 BINARY(16)   NOT NULL,
    name               VARCHAR(100) NOT NULL,
    contract_starts_at DATETIME(6)  NOT NULL,
    contract_ends_at   DATETIME(6)  NULL,
    created_at         DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_distributors_name UNIQUE (name)
);

-- One row per release (a single, an EP, or an album) a distributor delivered.
-- distributor_release_id is the distributor's own id for the release. It is unique per
-- distributor, so the same delivery sent twice cannot become two rows.
-- upc is indexed but not unique: after a release moves from one distributor to another, the new
-- distributor delivers it again under the same UPC, and both rows exist.
-- available_from and available_until are the period the release may be streamed. The service
-- covers one territory and one kind of use, so a release has one period, kept here instead of
-- in a table of deals. available_until NULL means no end has been set.
CREATE TABLE releases (
    id                     BINARY(16)   NOT NULL,
    distributor_id         BINARY(16)   NOT NULL,
    distributor_release_id VARCHAR(100) NOT NULL,
    upc                    VARCHAR(14)  NOT NULL,
    title                  VARCHAR(500) NOT NULL,
    display_artist         VARCHAR(500) NOT NULL,
    release_type           VARCHAR(20)  NOT NULL,
    label_name             VARCHAR(255) NOT NULL,
    genre                  VARCHAR(100) NULL,
    release_date           DATE         NOT NULL,
    original_release_date  DATE         NULL,
    p_line                 VARCHAR(255) NULL,
    available_from         DATETIME(6)  NOT NULL,
    available_until        DATETIME(6)  NULL,
    created_at             DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_releases_distributor FOREIGN KEY (distributor_id) REFERENCES distributors (id),
    CONSTRAINT uq_releases_distributor_release UNIQUE (distributor_id, distributor_release_id),
    INDEX idx_releases_upc (upc)
);

-- One row per track of a release. upload_id points at the track's audio file in uploads, and is
-- unique because each delivered file belongs to exactly one track.
-- A position (disc_number, track_number) holds one track per release.
-- isrc is indexed but not unique: the same recording keeps its ISRC on every release it appears
-- on, so a single and the album it is also on give two rows with one ISRC.
CREATE TABLE tracks (
    id             BINARY(16)   NOT NULL,
    release_id     BINARY(16)   NOT NULL,
    upload_id      BINARY(16)   NOT NULL,
    disc_number    INT          NOT NULL,
    track_number   INT          NOT NULL,
    isrc           VARCHAR(12)  NOT NULL,
    title          VARCHAR(500) NOT NULL,
    version_title  VARCHAR(255) NULL,
    display_artist VARCHAR(500) NOT NULL,
    is_explicit    BOOLEAN      NOT NULL,
    is_title_track BOOLEAN      NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_tracks_release FOREIGN KEY (release_id) REFERENCES releases (id),
    CONSTRAINT fk_tracks_upload FOREIGN KEY (upload_id) REFERENCES uploads (id),
    CONSTRAINT uq_tracks_upload UNIQUE (upload_id),
    CONSTRAINT uq_tracks_position UNIQUE (release_id, disc_number, track_number),
    INDEX idx_tracks_isrc (isrc)
);

-- One row per person credited on a track as lyricist, composer, or arranger.
-- sort_order is the person's place among the track's credits of the same role, counted from 1 in
-- the order the distributor listed them. The unique constraint keeps two credits out of one place.
CREATE TABLE track_credits (
    id         BINARY(16)   NOT NULL,
    track_id   BINARY(16)   NOT NULL,
    role       VARCHAR(20)  NOT NULL,
    name       VARCHAR(255) NOT NULL,
    sort_order INT          NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_track_credits_track FOREIGN KEY (track_id) REFERENCES tracks (id),
    CONSTRAINT uq_track_credits_place UNIQUE (track_id, role, sort_order)
);
