# PortSight — V2 Implementation Guide (v1.1 and v1.2)

**Document Version:** 0.3
**Status:** Feature A SHIPPED on `feature/csv-import` (V3 & V4); Feature B+ PLANNED.
**Companion to:** `01_Project_Plan.md`, `02_System_Design.md`, `03_Implementation.md`, `04_Testing_Deployment.md`, `06_Feature_A_CSV_Import_Design.md`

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

## 5. Feature B — Automatic Price Sync

### 5.1 Data sources (verify availability and terms again before building)

| Asset type | Planned source | Update frequency |
|---|---|---|
| Mutual funds | A community API built on AMFI data, with AMFI's own published NAV file as a fallback | Once per day |
| Stocks | An unofficial Yahoo Finance-based provider for NSE and BSE symbols | Delayed, best-effort |
| Anything else | Manual (existing `ManualPriceProvider`) | When the user edits it |

These are third-party sources and may change, throttle or disappear. Every source sits behind the `PriceProvider` interface so it can be replaced without touching the Analytics Engine. State clearly in the README that the stock source is unofficial and intended for demo-scale use.

### 5.2 Schema changes (new Flyway migration)

- `assets.provider_symbol`: the identifier the source understands (an AMFI scheme code for funds, an exchange-suffixed symbol for stocks)
- `assets.price_source`: `MANUAL`, `MUTUAL_FUND_API`, or `STOCK_API`
- `assets.price_updated_at`: when the price was last refreshed
- `assets.price_mode`: `AUTO` or `MANUAL`, so a price the user typed is not silently overwritten by sync

### 5.3 Provider redesign

- Today's `PriceProvider` interface (`getCurrentPrice(assetId)` and `updatePrice(assetId, newPrice)`) both reads and writes `Asset.currentPrice` directly, and `AssetService.updatePrice` currently calls `priceProvider.updatePrice` alongside setting `asset.setCurrentPrice`. Redesign `PriceProvider` to be read/fetch-only returning a quote (`price`, `asOf`, `source`), allowed to fail, and update `AssetService.updatePrice` accordingly.
- Prefer a batch method (`fetchQuotes(List<Asset>)`) so one sync run makes few external calls.
- Implementations: existing manual provider, a mutual fund provider, a stock provider. A sync service chooses the provider by asset type.
- Inject a `Clock` instead of calling `now()` directly, so schedule and staleness logic can be tested with a fixed time.

### 5.4 Scheduled sync

- Runs in IST (set `zone = "Asia/Kolkata"` explicitly on every `@Scheduled` annotation).
- Update existing `PortfolioSnapshotJob.generateDailySnapshots()` to also specify `zone = "Asia/Kolkata"` and derive the closed date via `LocalDate.now(clock).minusDays(1)`, avoiding UTC vs. IST date drift on Render.
- Stocks: weekdays during market hours at a modest interval, plus one run after the close. Skipping weekends and exchange holidays is normal, not an error.
- Mutual funds: once in the evening, with a retry later, since NAV publish times vary.
- On startup, if prices are stale, run a catch-up sync. Free hosting may put the service to sleep, so jobs must tolerate missed runs.
- The nightly snapshot job must run after the last sync of the day.

### 5.5 Failure handling

- Short timeouts and a small number of retries with backoff.
- One failing symbol must not fail the whole batch. Log per asset.
- On failure keep the last known price and let it become stale; never write 0 or null.
- An asset is shown as stale once its `price_updated_at` is older than a chosen threshold.
- **Rule:** normal user requests never call an external price source. They read stored prices. The only exception is the explicit refresh endpoint below, which is rate-limited per user.

### 5.6 API changes

| Method | Endpoint | Description |
|---|---|---|
| GET | `/api/prices/search?q=` | Find a mutual fund's scheme code by name |
| POST | `/api/assets/{id}/price/refresh` | Manual "refresh now", rate-limited |
| PUT | `/api/assets/{id}/price-mode` | Switch an asset between `AUTO` and `MANUAL` |

Asset responses gain `priceSource`, `priceUpdatedAt` and a `stale` flag. Saving a provider symbol should fetch once to confirm it actually resolves.

### 5.7 Frontend

- Show "as of `<time>`" next to prices and a stale badge when applicable.
- Refresh button on each asset, with a clear message if the source is unavailable.
- Setting a price by hand switches that asset to `MANUAL`, and the UI says so.
- Dashboard refetches every 30 to 60 seconds while the tab is open (pause when `document.visibilityState === 'hidden'` and clean up timers on unmount). No WebSockets.

### 5.8 Tests

- Provider tests use saved sample responses. Tests never call the real network.
- A failing symbol does not stop the others in the batch.
- A failed fetch keeps the old price and eventually marks it stale.
- `MANUAL` assets are not overwritten by sync.
- Schedule logic with a fixed `Clock`: weekday vs weekend, inside vs outside market hours, and `PortfolioSnapshotJob` IST date boundary.
- Analytics after a price change match a hand calculation.

### 5.9 Exit checklist

- [ ] A real fund and a real stock sync end to end on the deployed site
- [ ] Turning off the network source leaves the app working with stale labels, not errors
- [ ] README states the data sources, their limits, and that stock data is unofficial and delayed
- [ ] Deployment doc describes how jobs behave on a sleeping free-tier instance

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
