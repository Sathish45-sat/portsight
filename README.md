# PortSight — Portfolio Analytics Platform

PortSight is a full-stack portfolio analytics and management platform that tracks investments across stocks and mutual funds, calculates real-time valuations, Weighted Average Cost (WAC) profit and loss, allocation distributions, and performance metrics.

---

## Live Demo

- **Frontend (Netlify):** https://portsightt.netlify.app
- **Backend API (Render):** https://portsight-backend-2061.onrender.com
- **Swagger UI:** https://portsight-backend-2061.onrender.com/swagger-ui.html

> **Free Hosting Notes:**
> - **Cold starts:** The backend runs on Render's free tier (with serverless PostgreSQL on Neon), so the first request after ~15 minutes of inactivity can take 30–60 seconds while the backend container wakes up.
> - **Database & demo seed:** The PostgreSQL database is hosted on Neon (persistent, no 30-day expiry). If you ever spin up a fresh database, Flyway automatically recreates the schema on startup (`V1` & `V2`), and you can populate sample user/portfolio/asset/transaction data in one run using [`postman/PortSight.postman_collection.json`](postman/PortSight.postman_collection.json) in Postman's Collection Runner (or register directly in the UI).

---

## Architecture Overview

- **Backend:** Spring Boot 4.1.1, Java 21, Spring Security (Stateless JWT), Spring Data JPA, PostgreSQL, Flyway migrations.
- **Frontend:** React 19, Vite, Tailwind CSS v4, Axios, React Router v7, Recharts.
- **Analytics Engine:** Isolated financial calculations (Valuation, WAC Profit/Loss, Allocation, Performance, Nightly Snapshots) using `BigDecimal`.

```mermaid
graph TD
    A[React Frontend] -->|REST + JWT| B[Controller Layer]
    B --> C[Service Layer]
    C --> D[Analytics Engine]
    C --> E[Repository Layer]
    D --> E
    E --> F[(PostgreSQL)]
    C -.->|price updates| G[PriceProvider Interface]
    G --> H[ManualPriceProvider - V1]
    G -.-> I[LiveMarketPriceProvider - V2]
```

**Detailed Documentation & Diagrams:**
- [Project Plan & Scope](docs/01_Project_Plan.md)
- [System Design (Architecture, Request Sequence & ER Diagrams)](docs/02_System_Design.md)
- [Phase-by-Phase Implementation Guide](docs/03_Implementation.md)
- [Testing, Deployment & v1.0.0 Post-Mortem](docs/04_Testing_Deployment.md)

---

## Design Decisions

1. **Weighted Average Cost (WAC) via `CostBasisStrategy`:**
   - V1 computes realized and unrealized P&L using Weighted Average Cost behind a `CostBasisStrategy` interface (`WeightedAverageCostStrategy`), allowing FIFO lot-tracking to be added in V2 without rewriting analytics consumers.
2. **Cached Holdings on `Asset` Entity:**
   - `quantityHeld` and `avgBuyPrice` are cached on `Asset` and updated transactionally on `BUY`/`SELL` transactions for $O(1)$ dashboard reads without scanning the full ledger on every request.
3. **Append-Only Transactions (V1):**
   - Transactions are immutable once recorded to preserve historical cost-basis consistency and prevent retroactive realized-profit drift.
4. **`PriceProvider` Abstraction & Price Sync:**
   - Asset price sync sits behind a fetch-only `PriceProvider` interface (`AmfiMutualFundPriceProvider` using official AMFI `NAVAll.txt`, and `YahooFinanceStockPriceProvider` for `.NS`/`.BO` INR equities) paired with a targeted price-only `UPDATE` so background sync never collides with `@Version` locks on concurrent trades.
   - New assets default to `MANUAL` until the user explicitly links a verified scheme/ticker; synced `AUTO` prices display source `as-of` dates (4-day stock / 3-day fund staleness thresholds), while manual price updates automatically revert the asset to `MANUAL`.
   - **Data Source Caveat:** Mutual fund NAVs come from official daily AMFI `NAVAll.txt`; stock quotes use an **unofficial, delayed (~15 min), best-effort** Yahoo Finance endpoint intended for demo-scale use (toggleable off via `PRICE_SYNC_STOCKS_ENABLED=false`).
5. **Optimistic Locking (`@Version`):**
   - `@Version` concurrency control on `Asset` prevents oversell race conditions during simultaneous `SELL` submissions.
6. **Token Storage (JWT in `localStorage` vs. `httpOnly` Cookies):**
   - V1 stores the stateless JWT in `localStorage` for straightforward client-side request interception (`axiosInstance`), noting `httpOnly`, `Secure`, `SameSite` cookies with CSRF protection as the hardened V2 path.
7. **Strict CORS Policy:**
   - Explicitly restricted to configured origins (`CORS_ALLOWED_ORIGINS`, defaulting to `http://localhost:5173,http://127.0.0.1:5173`) without wildcards.
8. **Unowned Resources Return `404 Not Found` Everywhere:**
   - All owned resource checks (`portfolios`, `assets`, `transactions`, `dashboard`, `imports`) throw `PortfolioNotOwnedException` / `AssetNotFoundException` mapped to `404` so callers cannot enumerate whether an ID belongs to another user.
9. **Dynamic Realized Profit Replay & Consistent Precision:**
   - `ProfitEngine` / `WeightedAverageCostStrategy` replays the chronological transaction ledger (`(transactionDate, id)`) using 10-decimal internal precision so backdated buys update realized profit on later sells accurately without stale cached sale profits; `Asset.avgBuyPrice` caches to 4 decimal places matching DB `NUMERIC(18, 4)` and display profit rounds to 2 decimals.

---

## Supported Import Formats & Ordering Rules

On `/portfolios/{id}/import`, PortSight supports:
- **Browser `.xlsx` & `.csv`/`.tsv` Column Mapper (`POST /api/portfolios/{id}/imports/rows`):** Map any broker export in the browser (Auto-detect, PortSight Template, Zerodha Console, Groww presets), choose `Day first (DD/MM/YYYY)` or `Month first (MM/DD/YYYY)`, optionally map a separate `Trade Time` column, and leave `Symbol` unmapped for Mutual Funds when `Asset / Scheme Name` is provided (`PREFIX_XXXXXX` code generated deterministically).
- **Quick Holdings Setup (`POST /api/portfolios/{id}/imports/holdings`):** Enter opening positions `(Symbol/Name, Asset Type, Qty, Avg Buy Price, optional Current Price, optional As-of Date)`; marks opening entries with `is_opening_balance = true` and blocks subsequent imports dated on or before that opening date.
- **Copy-Paste Spreadsheet Grid (`POST /api/portfolios/{id}/imports/rows`):** Editable grid with direct `Ctrl+V` paste from Excel / Google Sheets.
- **Direct Multipart CSV (`POST /api/portfolios/{id}/imports`):** Accepts UTF-8 `.csv` files (`<= 5 MB`, `<= 5,000` rows) using PortSight canonical headers (`date, symbol, assetType, type, quantity, price`, optional `name, time, externalId`) or aliases (`trade_date`, `trade_time`, `trade_id`, `order_id`, `asset_type`, `transaction_type`, `price_per_unit`, `qty`, `units`, `nav`, `scheme_name`, `isin`).
- **Newest-First Files & Overlapping Exports:** When the first valid row's date is after the last valid row's date, tie-breaking on equal timestamps reverses line order so same-day `BUY`/`SELL` pairs process chronologically; if a `Time` column is present, it is combined with the date. Already-imported identical rows are skipped (while conflicting trade IDs fail validation). Future dates are rejected against today's date in `Asia/Kolkata` (`IST`).

---

## API Overview

Interactive docs are available at [`/swagger-ui.html`](https://portsight-backend-2061.onrender.com/swagger-ui.html), and a ready-to-run collection is in [`postman/PortSight.postman_collection.json`](postman/PortSight.postman_collection.json). All endpoints except `/api/auth/**` and Swagger routes require `Authorization: Bearer <token>`.

| Module | Method & Path | Purpose |
|---|---|---|
| Auth | `POST /api/auth/register` | Register a new user and issue JWT |
| Auth | `POST /api/auth/login` | Authenticate user and issue JWT |
| Portfolio | `GET /api/portfolios` | List portfolios owned by the current user |
| Portfolio | `POST /api/portfolios` | Create a new portfolio |
| Portfolio | `GET /api/portfolios/{id}` | Get portfolio by ID |
| Portfolio | `PUT /api/portfolios/{id}` | Rename portfolio |
| Portfolio | `DELETE /api/portfolios/{id}` | Delete an empty portfolio (`409` if assets exist) |
| Asset | `GET /api/portfolios/{portfolioId}/assets` | List assets in a portfolio |
| Asset | `POST /api/portfolios/{portfolioId}/assets` | Add a `STOCK` or `MUTUAL_FUND` asset |
| Asset | `GET /api/assets/{id}` | Get asset details |
| Asset | `PUT /api/assets/{id}/price` | Manually set current price (switches asset to `MANUAL`) |
| Asset | `PUT /api/assets/{id}/provider-symbol` | Verify & link AMFI scheme code or `.NS`/`.BO` ticker (`AUTO` sync) |
| Asset | `POST /api/assets/{id}/price/refresh` | Manually refresh linked quote (rate-limited) |
| Asset | `PUT /api/assets/{id}/price-mode` | Switch asset pricing mode between `AUTO` and `MANUAL` |
| Price Search | `GET /api/prices/search?q=&assetType=` | Search AMFI mutual fund schemes or verify NSE/BSE tickers |
| Asset | `DELETE /api/assets/{id}` | Delete asset (cascades child transactions) |
| Transaction | `GET /api/assets/{assetId}/transactions` | List asset transaction history |
| Transaction | `POST /api/assets/{assetId}/transactions` | Record a `BUY` or `SELL` transaction |
| Import | `POST /api/portfolios/{portfolioId}/imports` | Preview (`dryRun=true`) or commit (`dryRun=false`) multipart CSV import |
| Import | `POST /api/portfolios/{portfolioId}/imports/rows` | Preview or commit normalized Excel/CSV mapper & grid rows (max 5 MB / 5,000 rows) |
| Import | `POST /api/portfolios/{portfolioId}/imports/holdings` | Preview or commit Quick Holdings opening balances |
| Import | `GET /api/portfolios/{portfolioId}/imports` | List import batch history (imported, skipped & error counts) |
| Dashboard | `GET /api/portfolios/{portfolioId}/dashboard` | Aggregated valuation, P&L, allocation, performance & snapshots |

---

## Project Structure

```text
├── .github/workflows/ci.yml               # CI: backend Maven tests + frontend lint & build
├── backend/                               # Spring Boot Application (Port 8080)
│   ├── Dockerfile                         # Multi-stage Java 21 container build
│   ├── src/main/java/com/portsight/
│   │   ├── analytics/                     # Financial valuation, P&L, allocation & performance engines
│   │   ├── config/                        # Security & CORS configuration
│   │   ├── controller/                    # REST controllers
│   │   ├── dto/                           # Request & response DTOs
│   │   ├── entity/                        # JPA entities
│   │   ├── price/                         # PriceProvider abstraction & ManualPriceProvider
│   │   ├── repository/                    # Spring Data JPA repositories
│   │   ├── scheduler/                     # Nightly PortfolioSnapshotJob
│   │   ├── security/                      # JWT authentication & filters
│   │   └── service/                       # Orchestration & business logic
│   ├── src/main/resources/
│   │   ├── db/migration/                  # Flyway SQL migrations (V1–V5)
│   │   └── application.yml
│   └── src/test/                          # Unit, MockMvc ownership, concurrency & snapshot tests
├── frontend/                              # Vite + React Application (Port 5173)
│   ├── public/_redirects                  # Netlify SPA fallback
│   ├── vercel.json                        # Vercel SPA fallback
│   └── src/
│       ├── api/                           # Axios instance & API client modules
│       ├── components/                    # UI & form components
│       ├── context/                       # AuthContext
│       ├── hooks/                         # Custom React hooks
│       ├── pages/                         # Route page views
│       ├── routes/                        # React Router setup & route guards
│       └── utils/                         # INR & date formatters
├── postman/
│   └── PortSight.postman_collection.json  # End-to-end API test collection
└── docs/                                  # Planning, system design, implementation & testing docs
```

---

## Getting Started

### 1. Clone the repository
```bash
git clone https://github.com/Sathish45-sat/portsight.git
cd portsight
```

### 2. Backend (PostgreSQL + Spring Boot)
Create a local PostgreSQL database named `portsight`, then create `backend/.env` (automatically imported by `application.yml` on local startup and ignored by Git):

```dotenv
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/portsight
DB_USERNAME=postgres
DB_PASSWORD=your_postgres_password
JWT_SECRET=your_base64_encoded_256bit_or_longer_secret
CORS_ALLOWED_ORIGINS=http://localhost:5173,http://127.0.0.1:5173
```

Run the backend (Flyway applies `V1`–`V5` automatically):
```bash
cd backend
./mvnw spring-boot:run
```
Backend runs on `http://localhost:8080` (Swagger UI at `http://localhost:8080/swagger-ui.html`).

### 3. Running Tests (Clean Machine / No `.env` Required)
```bash
cd backend
./mvnw clean test
```
Tests run against H2 in `MODE=PostgreSQL` with Flyway migrations enabled (`application-test.yml`), covering analytics math, realized-profit regression, service validation, JWT & cross-user ownership (`MockMvc`), `@Version` concurrency (`@RepeatedTest(10)`), and the snapshot job.

### 4. Frontend
```bash
cd frontend
cp .env.example .env
npm install
npm run dev
```
Frontend runs on `http://localhost:5173`.
