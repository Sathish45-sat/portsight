ALTER TABLE transactions ADD COLUMN is_opening_balance BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE import_batches ADD COLUMN rows_skipped INT NOT NULL DEFAULT 0;
ALTER TABLE import_batches ADD COLUMN rows_errored INT NOT NULL DEFAULT 0;
