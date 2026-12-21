# Feature A — Portfolio Data Import (Design Note)

**Status:** Implemented on `feature/csv-import`  
**Companion to:** `05_V2_Implementation_Guide.md` (Section 4)

---

## 1. Schema Changes (`V3__add_csv_import_support.sql` & `V4__import_opening_balance_and_batch_counts.sql`)

```sql
-- V3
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

-- V4
ALTER TABLE transactions ADD COLUMN is_opening_balance BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE import_batches ADD COLUMN rows_skipped INT NOT NULL DEFAULT 0;
ALTER TABLE import_batches ADD COLUMN rows_errored INT NOT NULL DEFAULT 0;
```

- Uses a standard `UNIQUE (asset_id, external_id)` constraint so Flyway executes cleanly on both PostgreSQL and H2 (`MODE=PostgreSQL`), while allowing multiple manual `NULL` `external_id` rows.

---

## 2. Three Frontend Import Modes (Zero Manual File Editing)

Located in `/portfolios/:id/import` (`PortfolioImport.jsx`):

1. **Excel (`.xlsx`) / CSV Upload + Smart Column Mapper (`SmartFileImportTab.jsx` & `importParsers.js`):**
   - Parses `.xlsx` workbooks (`read-excel-file/browser`) using UTC getters (`getUTCFullYear`, `getUTCMonth`, `getUTCDate`, etc.) so Excel serial dates never shift across timezones (verified under `TZ=Asia/Kolkata` and `TZ=America/Los_Angeles`).
   - Multi-sheet selector for `.xlsx`, automatic header-row detection (skips broker banner rows), presets (`Auto-detect`, `PortSight Template`, `Zerodha Console`, `Groww`), visible `Day first (DD/MM/YYYY)` vs `Month first (MM/DD/YYYY)` toggle (auto-detected when any date part > 12), optional `Trade Time` column, ISO `yyyy-MM-dd` / `yyyy-MM-ddTHH:mm:ss` browser normalization before `/rows`, and automatic `localStorage` preset saving.
2. **Quick Holdings Setup (`QuickHoldingsTab.jsx`):**
   - Onboarding shortcut accepting `(symbol, name, assetType, quantity, avgBuyPrice, currentPrice, asOfDate)` without requiring historical tradebooks.
   - Records opening `BUY` transactions marked `is_opening_balance = true` through `POST /imports/holdings`.
3. **Copy-Paste Spreadsheet Grid (`SpreadsheetGridTab.jsx`):**
   - Editable table supporting direct `Ctrl+V` paste from Excel / Google Sheets (TSV/CSV, auto-stripping header rows) and date-order toggle, validated and committed via `POST /imports/rows`.

---

## 3. Server-Side CSV Format & Aliases (`TemplateCsvParser`)

Direct multipart CSV uploads (`POST /imports`) support both PortSight's canonical template (`date, symbol, assetType, type, quantity, price`, optional `name, time, externalId`) and common broker aliases (`trade_date`, `transaction_date`, `trade_time`, `trade_id`, `order_id`, `asset_type`, `transaction_type`, `price_per_unit`, `qty`, `units`, `nav`, `scheme_name`, `isin`).

Accepted field rules (`TransactionRowInputValidator`):
- `date` (+ optional `time`): ISO local date-time (`2026-10-01T10:00:00`, `2026-10-01 10:00:00`), `yyyy-MM-dd`, `dd-MM-yyyy`/`dd/MM/yyyy` (or `MM-dd-yyyy`/`MM/dd/yyyy` when `dayFirst=false`), or `dd-MMM-yyyy`. Future dates are rejected by comparing the date part against today in `Asia/Kolkata` via an injected `Clock`.
- `symbol`: 1–20 chars uppercase (trimmed); optional when `name` / `scheme_name` is supplied (derives a deterministic `<= 20`-char `PREFIX_XXXXXX` code via SHA-256 so near-identical Direct vs Regular fund names stay distinct).
- `name`: optional asset display name (max 100 chars; falls back to `symbol` when blank)
- `assetType`: `STOCK` (aliases `EQ`, `EQUITY`, `STOCKS`) or `MUTUAL_FUND` (aliases `MF`, `MUTUAL FUND`)
- `type`: `BUY` (`B`, `PURCHASE`) or `SELL` (`S`, `REDEEM`, `REDEMPTION`)
- `quantity`: positive `BigDecimal` (`> 0`, max scale 6)
- `price`: positive `BigDecimal` (`> 0`, max scale 4)
- `externalId`: optional (`<= 128` chars); when omitted/blank, deterministic SHA-256 digest of `canonicalFields + |#occurrenceNumber` is generated (`#1`, `#2`, ...), allowing two genuinely identical same-day trades while cleanly skipping re-uploads and partial overlaps.

Size limits: `<= 5 MB` and `<= 5,000` rows on BOTH multipart `.csv` (`application.yml`) and JSON `/rows` + `/holdings` payloads (`JsonRequestSizeLimitFilter` rejecting `Content-Length` or chunked streams > 5 MB with `413 Payload Too Large` before Jackson body parsing).

---

## 4. API Contract

| Method | Path | Behavior |
|---|---|---|
| `POST` | `/api/portfolios/{id}/imports?dryRun=true\|false` | Multipart `.csv`; parse, validate, simulate combined chronological ledger (`dryRun=true` returns preview with `previewRows` & `skippedRows`, `dryRun=false` commits atomically) |
| `POST` | `/api/portfolios/{id}/imports/rows?dryRun=true\|false` | JSON `StructuredImportRequest` (`dayFirst`, `rows`); validates mapped `.xlsx`/`.csv` and grid rows through the same ledger & commit path |
| `POST` | `/api/portfolios/{id}/imports/holdings?dryRun=true\|false` | JSON `QuickHoldingsImportRequest` (`dayFirst`, `holdings`); validates opening holdings (`currentPrice >= 0` optional) and records opening `BUY` transactions (`is_opening_balance = true`) atomically |
| `GET` | `/api/portfolios/{id}/imports` | Lists past import batches ordered newest first with `rowsImported`, `rowsSkipped`, and `rowsErrored` |

---

## 5. Key Edge Cases Handled

1. **Newest-first exports & out-of-order rows:** Descending files (`firstRowDate > lastRowDate`) reverse line-number tie-breaking on equal timestamps so same-day `SELL` above `BUY` executes in chronological order; optional `Time` columns combine with `Date` to remove ties.
2. **Backdated imports & realized profit precision:** `ProfitEngine` / `WeightedAverageCostStrategy` replays the full sorted ledger dynamically (`(transactionDate asc, id asc)`) with 10-decimal internal precision (`INTERNAL_SCALE = 10`, `CACHE_SCALE = 4`, `DISPLAY_SCALE = 2`), ensuring backdated buys update realized profit on later sells and cached `Asset.avgBuyPrice` matches replay identically.
3. **Non-fatal duplicate skipping vs. conflicts:** Existing `(asset_id, external_id)` matches with identical parameters are skipped (`"Already imported"`, Confirm stays enabled); same `externalId` with changed parameters is a conflict error; duplicate `externalId` within the same file is an error.
4. **Opening balance guard:** Subsequent imports for an asset with `is_opening_balance = true` dated on or before the opening timestamp are rejected (`"<SYMBOL> was set up with opening holdings as of 5 Mar 2026. Import only trades after that date."`).
5. **Cross-user isolation (`404`):** All endpoints verify `portfolioRepository.findByIdAndUserId(portfolioId, user.getId())` and return `404 Not Found` consistently across PortSight without leaking ID existence.
