CREATE TABLE import_batches (
    id BIGSERIAL PRIMARY KEY,
    portfolio_id BIGINT NOT NULL REFERENCES portfolios(id) ON DELETE CASCADE,
    file_name VARCHAR(255) NOT NULL,
    rows_total INT NOT NULL,
    rows_imported INT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT now()
);

ALTER TABLE transactions ADD COLUMN import_batch_id BIGINT;
ALTER TABLE transactions ADD COLUMN external_id VARCHAR(128);

ALTER TABLE transactions
    ADD CONSTRAINT fk_transactions_import_batch
    FOREIGN KEY (import_batch_id) REFERENCES import_batches(id) ON DELETE SET NULL;

ALTER TABLE transactions
    ADD CONSTRAINT uq_transactions_asset_external_id
    UNIQUE (asset_id, external_id);

CREATE INDEX idx_import_batches_portfolio_id ON import_batches(portfolio_id);
