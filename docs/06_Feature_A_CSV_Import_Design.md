# Feature A — Portfolio Data Import (Design Note)

**Status:** Implemented on `feature/csv-import`  
**Companion to:** `05_V2_Implementation_Guide.md` (Section 4)

---

## 1. Schema Changes (`V3__add_csv_import_support.sql`)

```sql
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
```

- Uses a standard `UNIQUE (asset_id, external_id)` constraint so Flyway executes cleanly on both PostgreSQL and H2 (`MODE=PostgreSQL`), while allowing multiple manual `NULL` `external_id` rows.

---

## 2. Three Frontend Import Modes (Zero Manual File Editing)

Located in `/portfolios/:id/import` (`PortfolioImport.jsx`):

1. **Excel (`.xlsx`) / CSV Upload + Smart Column Mapper (`SmartFileImportTab.jsx` & `importParsers.js`):**
   - Parses `.xlsx` workbooks (`read-excel-file/browser`) and `.csv`/`.tsv` files (`papaparse`) client-side.
   - Multi-sheet selector for `.xlsx`, automatic header-row detection (skips broker report banner rows), presets (`Auto-detect`, `PortSight Template`, `Zerodha Console`, `Groww`), default `AssetType` fallback when source file omits it, and automatic `localStorage` preset saving per header signature.
   - Normalized rows are submitted to `POST /imports/rows`.
2. **Quick Holdings Setup (`QuickHoldingsTab.jsx`):**
   - Onboarding shortcut accepting `(symbol, name, assetType, quantity, avgBuyPrice, currentPrice, asOfDate)` without requiring historical tradebooks.
   - Creates opening `BUY` transactions through `POST /imports/holdings` (rejecting symbols that already have existing transactions).
3. **Copy-Paste Spreadsheet Grid (`SpreadsheetGridTab.jsx`):**
   - Editable table supporting direct `Ctrl+V` paste from Excel / Google Sheets (TSV/CSV, auto-stripping header rows) or inline editing, validated and committed via `POST /imports/rows`.

---

## 3. Server-Side CSV Format & Aliases (`TemplateCsvParser`)

Direct multipart CSV uploads (`POST /imports`) support both PortSight's canonical template (`date, symbol, assetType, type, quantity, price`, optional `name`, `externalId`) and common broker aliases (`trade_date`, `transaction_date`, `trade_id`, `order_id`, `asset_type`, `transaction_type`, `price_per_unit`, `qty`, `avg_price`).

Accepted field rules (`TransactionRowInputValidator`):
- `date`: ISO local date-time (`2026-10-01T10:00:00`, `2026-10-01 10:00:00`), `yyyy-MM-dd`, `dd-MM-yyyy`, `dd/MM/yyyy`, or `dd-MMM-yyyy` (dates without time normalized to `00:00:00`; future dates rejected)
- `symbol`: 1–20 chars uppercase (trimmed); optional when `name` / `scheme_name` is supplied (derives a deterministic `<= 20` char code from the asset name so mutual fund files without ticker symbols import cleanly)
- `name`: optional asset display name (max 100 chars; falls back to `symbol` when blank)
- `assetType`: `STOCK` (aliases `EQ`, `EQUITY`, `STOCKS`) or `MUTUAL_FUND` (aliases `MF`, `MUTUAL FUND`)
- `type`: `BUY` (`B`, `PURCHASE`) or `SELL` (`S`, `REDEEM`, `REDEMPTION`)
- `quantity`: positive `BigDecimal` (`> 0`, max scale 6)
- `price`: positive `BigDecimal` (`> 0`, max scale 4)
- `externalId`: optional (`<= 128` chars); when omitted/blank, deterministic SHA-256 hex digest of `symbol|assetType|type|quantity|price|transactionDate` is generated so re-uploading the same file is detected as a duplicate. When explicitly provided, distinct `externalId` values allow legitimately identical same-day trades.

Multipart CSV limits: `.csv` extension, strict UTF-8 (BOM-safe), max `5 MB`, max `5,000` data rows.

---

## 4. API Contract

| Method | Path | Behavior |
|---|---|---|
| `POST` | `/api/portfolios/{id}/imports?dryRun=true\|false` | Multipart `.csv`; parse, validate, simulate combined chronological ledger (`dryRun=true` returns preview with `previewRows`, `dryRun=false` commits atomically) |
| `POST` | `/api/portfolios/{id}/imports/rows?dryRun=true\|false` | JSON `StructuredImportRequest`; validates mapped `.xlsx`/`.csv` and grid rows through the same combined ledger simulation & commit path |
| `POST` | `/api/portfolios/{id}/imports/holdings?dryRun=true\|false` | JSON `QuickHoldingsImportRequest`; validates opening holdings (`currentPrice >= 0` optional) and records opening `BUY` transactions atomically |
| `GET` | `/api/portfolios/{id}/imports` | Lists past import batches for portfolio ordered newest first |

---

## 5. Key Edge Cases Handled

1. **Out-of-order rows & backdated imports:** Combined ledger (existing DB transactions + incoming rows) is sorted chronologically by `(transactionDate asc, lineNumber asc)` before oversell simulation. Commit records transactions via `TransactionService` and recomputes `Asset.avgBuyPrice` and `Asset.quantityHeld` atomically.
2. **Same-day deterministic tie-breaking:** `WeightedAverageCostStrategy` and `TransactionRepository.findByAssetPortfolioId` sort deterministically by `(transactionDate asc, id asc)` so same-day `BUY` + `SELL` sequences match across preview, persistence, and analytics.
3. **Explicit `trade_id` vs. hashed rows:** Rows with explicit `externalId` are deduplicated strictly by `(assetId, externalId)` rather than rejecting two identical same-day trades that carry different trade IDs.
4. **All-or-nothing commit:** Any parse, validation, duplicate, or oversell error disables confirmation and returns `400 Bad Request` on `dryRun=false` with row-numbered errors; nothing is persisted.
5. **Cross-user isolation:** All endpoints verify `portfolioRepository.findByIdAndUserId(portfolioId, user.getId())` (`404` if not owned).
