# Feature B — Automatic Price Sync (Design Note)

**Status:** Parts 1 & 2 Implemented on `feature/price-sync`  
**Companion to:** `05_V2_Implementation_Guide.md` (Section 5)

---

## 1. Rollout Split

To keep changes clean, reviewable, and well-tested, Feature B is built in two parts:
1. **Part 1 (Backend Foundation):** Schema migration (`V5`), fetch-only `PriceProvider` redesign, AMFI `NAVAll.txt` + Yahoo Finance providers, targeted price-only `UPDATE` sync engine, async single-flight startup catch-up + IST schedulers, sleeping-host snapshot lookup fix, and offline fixture + concurrency tests.
2. **Part 2 (REST APIs + Frontend UX + Live Verification):** Search/Link/Refresh/Mode endpoints, `PortfolioDetail` price status + Link Scheme/Ticker confirmation modal, `Dashboard` polling while visible, and live Render + Netlify verification.

---

## 2. Schema Changes (`V5__add_price_sync_support.sql`)

```sql
ALTER TABLE assets ADD COLUMN provider_symbol VARCHAR(32);
ALTER TABLE assets ADD COLUMN price_source VARCHAR(24) NOT NULL DEFAULT 'MANUAL';
ALTER TABLE assets ADD COLUMN price_updated_at TIMESTAMP;
ALTER TABLE assets ADD COLUMN price_mode VARCHAR(16) NOT NULL DEFAULT 'MANUAL';

CREATE INDEX idx_assets_price_mode_type ON assets(price_mode, asset_type);
```

- **Default `price_mode = 'MANUAL'`:** Existing assets and newly imported/created assets stay `MANUAL` until the user explicitly links a `provider_symbol` and confirms `AUTO` mode. We never guess `<symbol>.NS`.

---

## 3. Core Architecture & Safeguards

1. **Fetch-only `PriceProvider` seam:**
   - `PriceProvider` never writes to the database directly. Each provider declares `boolean supports(AssetType)` and `Map<String, PriceQuote> fetchQuotes(List<String> providerSymbols)`.
   - **Mutual Funds (primary: official AMFI `NAVAll.txt`):** Downloaded once per run/search TTL (~2–3 MB semicolon-delimited file), parsed defensively (ignoring headers, blank lines, and non-numeric `N.A.` NAVs), returning Scheme Code, ISIN, Scheme Name (with plan/option), NAV, and the file's NAV date.
   - **Stocks (Yahoo Finance `/v8/finance/chart/{symbol}`):** Best-effort delayed quotes behind an explicit `PRICE_SYNC_STOCKS_ENABLED` kill switch. Validates non-null positive price and `currency == "INR"`, parses `regularMarketTime` into IST `LocalDateTime`, uses an honest `User-Agent`, short HTTP timeouts, polite inter-request delay, and a per-run symbol cap.
2. **Distinct-symbol deduplication & targeted `UPDATE` (`@Version` safety):**
   - `PriceSyncService` collects distinct `provider_symbol` values across all `AUTO` assets so each external ticker is fetched at most once per sync run.
   - Price writes execute via a targeted JPQL `@Modifying` update (`UPDATE Asset a SET a.currentPrice = :price, a.priceSource = :source, a.priceUpdatedAt = :asOf WHERE a.id = :id AND a.priceMode = 'AUTO'`) rather than loading and saving the full `Asset` entity. This avoids `@Version` optimistic-locking collisions with concurrent `BUY`/`SELL` transactions, never overwrites `quantityHeld`/`avgBuyPrice`, and prevents overwriting if a user flips an asset to `MANUAL` mid-fetch.
3. **Source `as-of` timestamps & realistic staleness:**
   - `price_updated_at` stores the quote's own market timestamp / AMFI NAV date rather than local fetch time.
   - `stale` is computed against `Clock` (`Asia/Kolkata`): `> 4 days` for `STOCK`, `> 3 days` for `MUTUAL_FUND`, and `false` for `MANUAL` (which shows `"Set manually on <date>"`).
4. **IST Schedules, async startup catch-up & sleeping-host snapshots:**
   - `@Scheduled` jobs use `zone = "Asia/Kolkata"`: stocks run Mon–Fri `09:15–15:45` + `16:00`; mutual funds run `22:00` + `23:30`; `PortfolioSnapshotJob` runs at `00:15 IST` (`LocalDate.now(clock).minusDays(1)`) so late MF retries finish before midnight snapshotting.
   - Startup catch-up runs asynchronously (`@Async` on `ApplicationReadyEvent`) under a single-flight `AtomicBoolean` guard so free-tier health checks are never blocked and scheduled runs cannot overlap.
   - `DashboardAggregatorService` computes `dailyChange` against `findTopByPortfolioIdAndSnapshotDateBeforeOrderBySnapshotDateDesc(portfolioId, todayIst)` instead of requiring an exact `yesterday` row, so missed overnight snapshots on a sleeping host do not drop Daily Change (and no missed days are fabricated).

---

## 4. Part 1 Test Plan (Offline Only)

- Saved AMFI `NAVAll.txt` fixture tests (section headers, blank lines, `N.A.` NAV rows, valid NAV/date parsing, scheme search).
- Saved Yahoo Finance JSON fixture tests (`INR` valid quote, empty chart result, `null`/zero price, non-`INR` currency rejection, `PRICE_SYNC_STOCKS_ENABLED=false` kill switch).
- `PriceSyncService` tests: symbol deduplication across multiple users/assets, partial batch failures preserving last-known prices, `MANUAL` isolation, and concurrent `PriceSyncService` + `TransactionService` (`@Version`) execution.
- Fixed-`Clock` tests for 4-day stock / 3-day fund staleness, `PortfolioSnapshotJob` IST boundary, and `DashboardAggregatorService` prior-snapshot lookup after missed nights.

---

## 5. Part 2 APIs & Frontend UX

| Method | Path | Behavior |
|---|---|---|
| `GET` | `/api/prices/search?q=...&assetType=MUTUAL_FUND\|STOCK` | Searches AMFI `NAVAll.txt` (scheme code, ISIN, or name showing plan/option/NAV/date) or checks Yahoo NSE/BSE tickers |
| `PUT` | `/api/assets/{id}/provider-symbol` | Verifies live `INR` quote first; links `providerSymbol`, sets `priceMode=AUTO`, and stores quote |
| `POST` | `/api/assets/{id}/price/refresh` | Per-user sliding-window rate-limited (`429`) manual refresh; returns `503` while preserving prior price if upstream fails |
| `PUT` | `/api/assets/{id}/price-mode` | Switches an asset between `AUTO` and `MANUAL` (`400` if `AUTO` requested on unlinked asset) |

- **Frontend (`LinkPriceModal.jsx`, `PortfolioDetail.jsx`, `Dashboard.jsx`):** Explicit link confirmation modal displaying matched name/plan/option/price/as-of date, `AUTO` (`as of <date>` + `Stale` badge) vs `MANUAL` (`Set manually on <date>`), inline refresh/mode controls, and `45s` `Dashboard` polling while visible (`document.visibilityState === 'visible'`).
