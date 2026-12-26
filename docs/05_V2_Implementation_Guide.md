# PortSight — V2 Implementation Guide (v1.1 and v1.2)

**Document Version:** 0.4
**Status:** v1.1 Features A & B SHIPPED on `feature/price-sync` (`V1`–`V5`); v1.2+ PLANNED.
**Companion to:** `01_Project_Plan.md`, `02_System_Design.md`, `03_Implementation.md`, `04_Testing_Deployment.md`, `06_Feature_A_CSV_Import_Design.md`, `07_Feature_B_Price_Sync_Design.md`

**Rule for this document:** it is a living plan. When a feature ships, rewrite its section in past tense to describe what was actually built. If a feature is dropped, delete its section. Never leave a planned feature sitting here as if it exists.

---

## 1. Goals and Non-Goals

**Goals**
- Remove the biggest V1 weakness: every transaction and every price is typed in by hand.
- Keep the Analytics Engine unchanged. New features feed it better data, they do not rewrite it.
- Keep every new feature tested, documented and deployed before starting the next one.

**Non-goals for v1.1**
- Real-time tick-by-tick prices. Free sources are delayed and best-effort.
- Supporting every broker's file format. One broker adapter plus a PortSight template is enough to start.
- Tax reporting. WAC is not the method used for Indian capital gains tax, and this project does not claim to be tax-ready.

---

## 2. Release Plan

| Release | Contents | Notes |
|---|---|---|
| v1.1 | A. CSV transaction import, B. Automatic price sync | Build A first, then B. Tag `v1.1.0` after both ship |
| v1.2 | Pick one or two of: XIRR, auth hardening, price alerts, dividends | Choose based on interview prep notes and time left |
| Later | FIFO, new asset classes, PDF/Excel export, audit trail, RBAC, OAuth, multi-currency | Tracked as `v2-backlog` issues, not scheduled |

---

## 3. Prerequisites (before writing any V2 code)

- [x] V1 deployed, tagged `v1.0.0`, and README/docs finished
- [x] Realized profit is computed chronologically per asset at each sale via `WeightedAverageCostStrategy` / `ProfitEngine` (regression-tested in `AnalyticsEngineTest`), not from the current average cost. *Note: V1 does not persist a `realized_profit` column on `transactions`; if storing per-sale realized profit at write time is desired, add `transactions.realized_profit` in Feature A's migration.*
- [ ] CI is green on `main` (`.github/workflows/ci.yml`) and `main` is protected in GitHub settings
- [ ] A `v1.1` milestone exists on GitHub with one issue per feature below

---

## 4. Feature A — Transaction & Portfolio Import (Built on `feature/csv-import`)

### 4.1 User flow

Users can import data in three modes from `/portfolios/{id}/import` without manually editing files:
1. **Excel (`.xlsx`) / CSV + Smart Column Mapping:** Client-side parsing (`read-excel-file/browser` + `papaparse`), multi-sheet & banner-skipping header-row detection, presets (`Auto-detect`, `PortSight Template`, `Zerodha Console`, `Groww`), visible `Day first (DD/MM/YYYY)` vs `Month first (MM/DD/YYYY)` selector (auto-detected when any date part exceeds 12), optional **Trade Time** column combination, ISO `yyyy-MM-dd` normalization in browser, and `localStorage` mapping persistence.
2. **Quick Holdings Setup:** Onboarding form `(Symbol, Name, Asset Type, Quantity, Avg Buy Price, optional Current Price, optional As-of Date)` creating opening `BUY` transactions (`is_opening_balance = true`).
3. **Copy-Paste Spreadsheet Grid:** Editable table accepting `Ctrl+V` paste directly from Excel or Google Sheets.

Every mode runs a stateless dry-run preview showing summary counts (`total`, `new valid`, `skipped`, `errors`, `newAssets`), a skipped-duplicates table (`"Already imported"`), a normalized transaction preview table (dates formatted `dd MMM yyyy`), and row-numbered errors before commit. Confirm stays enabled when `errorCount == 0` and at least one valid or skipped row exists.

### 4.2 API

| Method | Endpoint | Description |
|---|---|---|
| POST | `/api/portfolios/{id}/imports?dryRun=true\|false` | Multipart `.csv` upload; parse, validate, simulate combined ledger, preview or commit atomically |
| POST | `/api/portfolios/{id}/imports/rows?dryRun=true\|false` | JSON `StructuredImportRequest` for browser-mapped `.xlsx`/`.csv` and Copy-Paste Grid |
| POST | `/api/portfolios/{id}/imports/holdings?dryRun=true\|false` | JSON `QuickHoldingsImportRequest` for initial holdings setup |
| GET | `/api/portfolios/{id}/imports` | Lists past import batches with `rowsImported`, `rowsSkipped`, and `rowsErrored` |

### 4.3 Schema changes (`V3__add_csv_import_support.sql` & `V4__import_opening_balance_and_batch_counts.sql`)

- `import_batches` (`V3` + `V4`): `id`, `portfolio_id`, `file_name`, `rows_total`, `rows_imported`, `rows_skipped`, `rows_errored`, `created_at`
- `transactions.import_batch_id` (`V3`, nullable FK -> `import_batches`, `ON DELETE SET NULL`)
- `transactions.external_id` (`V3`, nullable `VARCHAR(128)`): explicit broker trade/order ID when present, otherwise a SHA-256 digest of the canonical fields plus within-file occurrence number (`#1`, `#2`, …)
- `transactions.is_opening_balance` (`V4`, `BOOLEAN NOT NULL DEFAULT FALSE`): marks Quick Holdings opening balances so later imports dated on or before the opening balance timestamp are rejected
- `UNIQUE (asset_id, external_id)` (`V3`): standard unique constraint compatible with both PostgreSQL and H2 `MODE=PostgreSQL` (allows multiple manual `NULL` `external_id` rows)

### 4.4 Backend design & implemented rules

- `BrokerCsvParser` & `TemplateCsvParser` (`commons-csv`): single-pass UTF-8 BOM-safe parsing supporting both canonical headers (`date, symbol, assetType, type, quantity, price`, optional `name, time, externalId`) and common broker aliases (`trade_date`, `transaction_date`, `trade_time`, `trade_id`, `order_id`, `asset_type`, `transaction_type`, `price_per_unit`, `qty`, `units`, `nav`, `scheme_name`, `isin`).
- **Mutual fund symbol derivation (`TransactionRowInputValidator`):** when `symbol` is omitted and `name` / `scheme_name` is supplied, derives a deterministic `<= 20`-char code (`PREFIX_XXXXXX` via SHA-256) so Direct vs. Regular plans do not collide while keeping full scheme names in `Asset.name`.
- **Newest-first ordering & combined ledger replay (`ImportService`):** detects descending exports (`firstDate > lastDate`) and reverses line-number tie-breaking on equal timestamps; combines existing DB rows + incoming rows chronologically to reject oversells during preview, then delegates persistence to `TransactionService` and recomputes `Asset.quantityHeld` and `Asset.avgBuyPrice` from the full ledger (`WeightedAverageCostStrategy` keeps 10-decimal internal precision, `4`-decimal DB/cache `avgBuyPrice`, `2`-decimal realized profit display).
- **Non-fatal duplicates & conflicts:** matching `(asset_id, external_id)` with identical parameters is skipped (`Already imported`); matching `external_id` with different parameters is a conflict error; duplicate `external_id` within the same file is an error.
- **Security & limits:** 5 MB multipart limit (`application.yml`), 5 MB JSON request-size filter (`JsonRequestSizeLimitFilter` returning `413` on both `Content-Length` and chunked bodies), 5,000-row cap, IST `Clock` (`Asia/Kolkata`) for future-date checks, and `404 Not Found` (`PortfolioNotOwnedException`) for unowned portfolios so ID existence is not leaked.

### 4.5 Tests & status

- Verified across `TemplateCsvParserTest` (including fixed IST `Clock`, Direct vs. Regular symbol derivation, occurrence hashes `#1`/`#2`, and alias headers), `CsvImportIntegrationTest` (ascending & newest-first same-day `BUY`+`SELL`, partial overlaps, conflicts, opening-balance date guard, backdated `BUY` before existing `SELL` parity with chronological entry, and `413` JSON payload limit), and `frontend/tests/importParsers.test.mjs` run under both `TZ=Asia/Kolkata` and `TZ=America/Los_Angeles`.
- [x] Mapped `.xlsx` / `.csv`, Quick Holdings, Copy-Paste Grid, and direct CSV uploads work end-to-end
- [x] Overlapping re-uploads skip already-imported rows cleanly without duplicate creation
- [x] Analytics numbers after backdated import match single-pass chronological entry on all metrics
- [x] Unowned portfolio decision (`404 Not Found`) and supported formats documented in README & Design Note

---

## 5. Feature B — Automatic Price Sync (Built on `feature/price-sync`)

### 5.1 Data sources implemented

| Asset type | Source implemented | Notes |
|---|---|---|
| Mutual funds | **Official AMFI `NAVAll.txt`** (`AmfiMutualFundPriceProvider`) | Downloaded once per run/TTL cache; parses scheme code, ISIN, plan (`Direct`/`Regular`), option (`Growth`/`IDCW`), NAV, and source NAV date while skipping headers, blanks, and `N.A.` rows |
| Stocks | **Yahoo Finance Chart API** (`YahooFinanceStockPriceProvider`) | Delayed, best-effort unofficial source for linked `.NS`/`.BO` tickers; validates `INR` currency and positive price, enforces per-run batch cap + request delay, and supports `PRICE_SYNC_STOCKS_ENABLED` kill switch |
| Unlinked / Override | Manual (`AssetService` / `MANUAL` mode) | All newly created or imported assets default to `MANUAL`; manual edits automatically reset `priceMode = MANUAL` |

### 5.2 Schema changes (`V5__add_price_sync_support.sql`)

- `assets.provider_symbol` (`VARCHAR(32)`, nullable): linked AMFI scheme code / ISIN or `.NS`/`.BO` ticker. No `<symbol>.NS` guessing is performed automatically.
- `assets.price_source` (`MANUAL`, `MUTUAL_FUND_API`, `STOCK_API`)
- `assets.price_updated_at` (`TIMESTAMP`): quote market time / AMFI NAV date from the upstream source (or manual save time in IST)
- `assets.price_mode` (`AUTO` or `MANUAL`, defaulting to `MANUAL`)

### 5.3 Backend design & safeguards

- **Fetch-only `PriceProvider` interface:** `supports(AssetType)` and `fetchQuotes(List<String> providerSymbols)` return `Map<String, PriceQuote>` without writing to the DB.
- **Deduplication & targeted price-only `UPDATE`:** `PriceSyncService` deduplicates `provider_symbol` across all users' `AUTO` assets, fetches quotes outside any DB transaction, and applies targeted updates in `PriceSyncWriter` / `AssetRepository` (`UPDATE Asset ... WHERE assetType = ... AND UPPER(providerSymbol) = UPPER(...) AND priceMode = AUTO`). Concurrent `BUY`/`SELL` transactions never hit `@Version` collisions against background sync.
- **IST Scheduling, async catch-up & snapshot alignment:**
  - `PriceSyncScheduler` runs `@Async` single-flight startup catch-up (`AtomicBoolean` lock) on `ApplicationReadyEvent` and IST `@Scheduled(..., zone = "Asia/Kolkata")` syncs (stocks Mon–Fri 09:15–15:45 + 16:00; mutual funds 22:00 + 23:30 retry).
  - `PortfolioSnapshotJob` runs at `00:15 IST` (`zone = "Asia/Kolkata"`) using the injected `Clock`, and `DashboardAggregatorService` compares against `findTopByPortfolioIdAndSnapshotDateBeforeOrderBySnapshotDateDesc(portfolioId, todayIst)` so Daily Change keeps working when a free-tier host sleeps overnight.
- **Failure handling & rate limiting:** One failing symbol never aborts a batch, failed updates keep old prices unchanged, staleness uses source dates (`4` days for stocks, `3` days for mutual funds, never stale for `MANUAL`), and `POST /api/assets/{id}/price/refresh` is protected by `RefreshRateLimiter` (`429`) and returns `503` if upstream is unavailable.

### 5.4 API & Frontend

- Added `GET /api/prices/search`, `PUT /api/assets/{id}/provider-symbol`, `POST /api/assets/{id}/price/refresh`, and `PUT /api/assets/{id}/price-mode`; `AssetResponse` includes `providerSymbol`, `priceSource`, `priceUpdatedAt`, `priceMode`, and computed `stale`.
- Built `LinkPriceModal.jsx` (explicit confirmation showing matched name, plan/option, price, and as-of date), `PortfolioDetail.jsx` (`AUTO` `as of` / `Stale` badges vs `Set manually on`, Refresh & mode toggles), and visibility-aware `45s` `Dashboard.jsx` polling (`useDashboard.js`).

### 5.5 Tests & status

- Verified offline across `AmfiMutualFundPriceProviderTest`, `YahooFinanceStockPriceProviderTest`, `PriceSyncIntegrationTest` (deduplication, `MANUAL`/failure isolation, concurrent `TransactionService` + sync `@Version` safety, 4d/3d `Clock` staleness), `DashboardAggregatorServiceTest`, `PortfolioSnapshotJobIntegrationTest`, and `PriceControllerIntegrationTest` (`MockMvc` search, link, `503` outage preservation, `429` rate limiting, `404` cross-user isolation).
- [x] AMFI `NAVAll.txt` & Yahoo Finance parsing implemented behind `PriceProvider` with saved offline test fixtures
- [x] Targeted `UPDATE` prevents `@Version` collisions during concurrent transactions
- [x] Unlinked assets remain `MANUAL` until explicitly linked & confirmed in UI
- [ ] Smoke-test Yahoo Finance sync behavior from Render free-tier host once PR merges to `main` (use `PRICE_SYNC_STOCKS_ENABLED=false` if Render IP is throttled)

---

## 6. v1.2 Candidates (choose one or two)

| Feature | What it adds | Main design challenge | Key tests |
|---|---|---|---|
| XIRR | Money-weighted annualized return that accounts for when cash went in | Numerical root finding with edge cases (no sign change, very short periods) | Known cash-flow examples with published answers, single cash flow, all gains, all losses |
| Auth hardening | Refresh tokens, `httpOnly` cookies instead of `localStorage`, login rate limiting | Token rotation and CSRF protection once cookies are used | Expired, reused and tampered tokens; brute-force limiting |
| Price alerts | "Tell me when X crosses Y" using synced prices | Evaluating alerts without duplicate notifications | Crossing detected once, not repeatedly; alert state after restart |
| Dividends | Dividend income recorded per asset | Does not change average cost, but must appear in returns and reports | Dividend does not alter `avgBuyPrice`; totals include it |

Splits and bonus shares are harder than dividends, because they change both quantity and average cost. Leave them for later.

---

## 7. Later / Not Planned

FIFO cost basis (requires lot tracking and a schema change), additional asset classes, PDF and Excel export, immutable audit trail, role-based access, OAuth login, multi-currency. Each stays as a `v2-backlog` issue.

---

## 8. Process for Every Feature

1. Write a short design note in `docs/` (schema, API, edge cases).
2. Open a GitHub issue and a feature branch.
3. Write tests with the code, including failure cases.
4. Merge through a PR with a real description.
5. Deploy, then verify on the live site.
6. Update the README (features, limitations, roadmap) and the relevant docs in the same PR.

Do not start two features at once.

---

## 9. Change Log

| Date | Change |
|---|---|
| 2026-12-04 | Initial V2 plan verified against `v1.0.0` codebase (`docs/05_V2_Implementation_Guide.md`). No V2 feature built yet. |
