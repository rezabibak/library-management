-- Identify the catalog generation independently
-- from its numeric invalidation version.
ALTER TABLE catalog_version
    ADD COLUMN cache_epoch UUID
        NOT NULL
        DEFAULT gen_random_uuid();