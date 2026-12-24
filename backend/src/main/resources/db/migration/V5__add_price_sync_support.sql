ALTER TABLE assets ADD COLUMN provider_symbol VARCHAR(32);
ALTER TABLE assets ADD COLUMN price_source VARCHAR(24) NOT NULL DEFAULT 'MANUAL';
ALTER TABLE assets ADD COLUMN price_updated_at TIMESTAMP;
ALTER TABLE assets ADD COLUMN price_mode VARCHAR(16) NOT NULL DEFAULT 'MANUAL';

CREATE INDEX idx_assets_price_mode_type ON assets(price_mode, asset_type);
