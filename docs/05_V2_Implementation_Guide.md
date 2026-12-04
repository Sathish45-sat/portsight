# PortSight — V2 Implementation Guide (v1.1 and v1.2)

**Document Version:** 0.2
**Status:** PLANNED. Nothing in this document is built yet.
**Companion to:** `01_Project_Plan.md`, `02_System_Design.md`, `03_Implementation.md`, `04_Testing_Deployment.md`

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

## 4. Feature A — CSV Transaction Import

### 4.1 User flow

1. User opens a portfolio and chooses "Import transactions".
2. User selects a CSV file.
3. System shows a **preview**: how many rows will be imported, which assets will be created, and every row with an error (line number and reason).
4. User confirms. If any row has an error, confirm is disabled and the user fixes the file and uploads again.
5. System applies all rows and shows a summary.

Nothing is saved at step 3.

### 4.2 API

| Method | Endpoint | Description |
|---|---|---|
| POST | `/api/portfolios/{id}/imports?dryRun=true` | Parse and validate, return the preview, save nothing |
| POST | `/api/portfolios/{id}/imports?dryRun=false` | Parse, validate again, apply everything in one transaction |
| GET | `/api/portfolios/{id}/imports` | List past import batches |

The same file is sent for both calls. Re-parsing on confirm keeps the server stateless and re-validates against current holdings, which may have changed since the preview.

### 4.3 Schema changes (new Flyway migration, never edit `V1__init_schema.sql`)

- `import_batches`: `id`, `portfolio_id`, `file_name`, `rows_total`, `rows_imported`, `created_at`
- `transactions.import_batch_id` (nullable, references `import_batches`)
- `transactions.external_id` (nullable): the broker's trade id when the file has one, otherwise a hash of the row's fields
- `UNIQUE (asset_id, external_id)` constraint so re-uploading the same file cannot create duplicates. *(Use a standard `UNIQUE (asset_id, external_id)` constraint rather than a PostgreSQL `WHERE external_id IS NOT NULL` partial index so the Flyway migration stays compatible with H2 `MODE=PostgreSQL` in `application-test.yml`; multiple `NULL` rows remain allowed in both PostgreSQL and H2.)*

### 4.4 Backend design

- `BrokerCsvParser` interface: `supports(headers)` and `parse(file)` returning a list of normalized rows (date, symbol, type, quantity, price, external id).
- Implementations: `TemplateCsvParser` (PortSight's own format, includes an asset type column so mutual funds work) and one broker adapter. **Choose the broker after looking at a real export file; do not guess column names.**
- `ImportService`:
  1. Parse and normalize rows.
  2. Sort by date and time ascending (files are often in reverse or mixed order, and WAC depends on order).
  3. Dry run: simulate running holdings per asset in memory, starting from each asset's current `quantityHeld`, and collect row errors.
  4. Commit: inside one `@Transactional` method, create missing assets, then push each row through the **existing `TransactionService`** (attaching `importBatch` and `externalId`). Do not write a second validation/accounting code path for imports.
  5. **Backdated import recalculation (chosen approach):** `TransactionService` updates `asset.avgBuyPrice` and `asset.quantityHeld` incrementally assuming new rows are newer than existing ones. To support importing historical broker CSVs into existing assets safely, dry run replays the **full combined ledger** (existing DB transactions + parsed CSV rows sorted chronologically) to verify holdings never dip below zero at any point, and commit recomputes and saves `asset.avgBuyPrice` and `asset.quantityHeld` from that sorted ledger at the end of the batch.
- All-or-nothing. A partial import leaves holdings in a state the user cannot easily reason about.
- Use a CSV library (e.g., Apache Commons CSV). Never split lines on commas.

### 4.4.1 Validation rules

| Rule | Limit or behavior |
|---|---|
| File type | `.csv` only, UTF-8, header row required |
| File size | 5 MB maximum (adjust after testing) |
| Row count | 5,000 maximum per file |
| Quantity and price | Must be positive `BigDecimal`, same decimal places as the existing schema (`18,6` quantity, `18,4` price) |
| Type | Mapped to `BUY` or `SELL`; anything else is a row error |
| Oversell | Row error that says which asset and how many units are missing. Common cause: the file starts after the user's earlier purchases |
| Duplicates | Rows already imported (by `external_id` or identical existing transaction parameters) are reported, not silently skipped |
| Unknown symbol | Creates a new asset with `current_price = 0` (`V1__init_schema.sql` allows `0` at DB level) until a price is set manually or synced in Feature B |

The uploaded file is discarded after processing. Only parsed transactions are stored.

### 4.5 Frontend

- Import page: file input, preview table with summary counts, error list with line numbers, confirm button (disabled while errors exist), result summary.
- Loading state during upload, plain-language error messages, keyboard accessible.
- After a successful import, refetch holdings and the dashboard.

### 4.6 Decision: append-only and undo

V1 transactions are append-only. Imports raise the question "how do I undo a bad import?". For v1.1, keep append-only and rely on the preview step. Storing `import_batch_id` means undo-by-batch can be added later without another migration.

### 4.7 Tests

- Parser unit tests with sample files: valid, bad number, bad date, missing column, empty file, oversized file, wrong encoding.
- Out-of-order rows give the same result as sorted rows.
- Backdated CSV rows relative to existing transactions recompute `avgBuyPrice`, `quantityHeld`, and realized profit identically to chronological entry, and fail cleanly if a backdated `SELL` causes historical holdings to dip below zero.
- Oversell is detected and reported with the right line number.
- Importing the same file twice leaves holdings unchanged the second time.
- A failing row means nothing is saved (check holdings and transaction count afterwards).
- Imported transactions give the same `avgBuyPrice` and realized profit as entering them by hand.
- Ownership: a user cannot import into another user's portfolio.

### 4.8 Exit checklist

- [ ] Real export file from at least one broker imports correctly
- [ ] Preview matches what actually gets saved
- [ ] Re-upload creates no duplicates
- [ ] Analytics numbers after import match a hand calculation
- [ ] README and docs describe only what was built, including supported formats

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
