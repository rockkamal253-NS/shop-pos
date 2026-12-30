-- One row that sales, voids and returns share, and that closing a day takes alone.
-- So a closing waits for changes that are being saved, and later changes see the closing.
-- Portable SQL: works on both H2 and PostgreSQL.
CREATE TABLE day_lock (
    id INT PRIMARY KEY
);
INSERT INTO day_lock (id) VALUES (1);
