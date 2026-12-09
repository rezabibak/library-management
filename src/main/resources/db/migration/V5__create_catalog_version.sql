CREATE TABLE catalog_version
(

    id      INTEGER PRIMARY KEY,

    version BIGINT NOT NULL DEFAULT 0,

    CONSTRAINT chk_catalog_version_singleton
        CHECK (id = 1),

    CONSTRAINT chk_catalog_version_positive
        CHECK (version >= 0)
);

INSERT INTO catalog_version (id, version)
VALUES (1, 0);