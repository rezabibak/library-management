CREATE
EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX idx_books_title_trgm
    ON books
    USING GIN (LOWER (title) gin_trgm_ops)
    WHERE deleted = FALSE;

CREATE INDEX idx_books_author_trgm
    ON books
    USING GIN (LOWER (author) gin_trgm_ops)
    WHERE deleted = FALSE;

CREATE INDEX idx_books_category_lower
    ON books (LOWER(category)) WHERE deleted = FALSE;
