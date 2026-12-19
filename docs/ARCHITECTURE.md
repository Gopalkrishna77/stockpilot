# StockPilot: Architecture

Status: **draft for approval** · 19 December 2026

## 1. Overview

Same shape as InvoiceGuard: one Spring Boot application (a modular monolith), one PostgreSQL database and a separate React front end. Forecasting runs inside the same application. At this scale a separate Python service would double the hosting and deployment work for no gain.

```mermaid
flowchart LR
    U[Browser] --> N[Netlify<br/>React app]
    N -->|/api proxied| R[Render<br/>Spring Boot]
    G[GitHub Actions<br/>nightly schedule] -->|signed job call| R
    R --> D[(Neon<br/>PostgreSQL)]
```

## 2. Stack

The same versions as InvoiceGuard, so its foundation can be reused as is: Java 21, Spring Boot 4.1, PostgreSQL 16, Flyway, Spring Security with Spring Session JDBC, React 19 in **JavaScript**, Vite, Tailwind CSS, TanStack Query, React Hook Form with Zod, JUnit, Vitest and Playwright.

New for StockPilot:

| Need | Choice | Reason |
|---|---|---|
| CSV parsing | Apache Commons CSV | Streams large files; handles quotes and line breaks inside fields |
| Forecasting maths | Plain Java, own code | The methods are short and must be explainable and testable line by line; no heavy statistics library |
| Background work | Database job table, claimed with `SKIP LOCKED` (InvoiceGuard's outbox pattern) | Imports and forecast runs survive a restart; no extra queue service |

## 3. Reused from InvoiceGuard

Copied in milestone 1 and renamed. Each project stays independent, so there is no shared library to keep in step.

- Identity: sign-in, sessions, password reset, invitations, team page, roles framework
- Audit log with database-enforced append-only rows
- Demo sandboxes: "Try the live demo", deletion after 24 hours, email never really sent
- Rate limits based on the hosts' visitor headers, security headers, CSRF, error format
- UI kit, app shell, wake-up screen, chart components that follow the data-viz rules
- CI (back end, front end, browser, Docker image, secret scan), accessibility tests, deploy and backup scripts

## 4. Free hosting

| Limit | Answer |
|---|---|
| Render's free instance hours are shared by every service in the account (750 a month) | Both demos sleep when idle, so together they stay well under it. Checked monthly in the Render dashboard |
| 512 MB RAM, 0.1 CPU | Forecasts run as background jobs in small batches; the demo catalogue is sized to finish in under 30 seconds |
| Neon free plan storage | Separate Neon project. 2 years of weekly sales for 60 products × 2 warehouses is about 12,500 rows per sandbox; sandboxes are deleted after 24 hours |
| Netlify proxy time limit (about 26 seconds) | Long work runs as a job that the screen polls; no request waits for it |

## 5. Code layout

```
stockpilot/
  backend/src/main/java/com/stockpilot/
    shared/  identity/  audit/  demo/        reused
    catalog/        products, categories, units, suppliers, supplier terms
    warehouse/      warehouses and bin locations
    inventory/      movements, balances, reservations, transfers, ledger check
    importing/      upload, mapping, validation, batches, undo
    sales/          sales history
    forecasting/    demand series, methods, backtests, metrics, runs
    replenishment/  policies, recommendations, overrides
    purchasing/     purchase orders, receipts, lead-time tracking
    analytics/      dashboard figures, reports, CSV exports
    jobs/           background job table and workers
  frontend/src/features/...   one folder per area, as in InvoiceGuard
```

## 6. Data model (main tables)

Every table has `organization_id`; foreign keys include it, so rows can't point into another organisation.

```mermaid
erDiagram
    PRODUCT ||--o{ SUPPLIER_PRODUCT : "bought from"
    SUPPLIER ||--o{ SUPPLIER_PRODUCT : supplies
    WAREHOUSE ||--o{ LOCATION : has
    PRODUCT ||--o{ INVENTORY_MOVEMENT : moves
    WAREHOUSE ||--o{ INVENTORY_MOVEMENT : at
    PRODUCT ||--o{ INVENTORY_BALANCE : "on hand"
    IMPORT_BATCH ||--o{ IMPORT_ROW_ERROR : reports
    IMPORT_BATCH ||--o{ SALES_TRANSACTION : created
    PRODUCT ||--o{ SALES_TRANSACTION : sold
    FORECAST_RUN ||--o{ FORECAST_VALUE : predicts
    FORECAST_RUN ||--o{ FORECAST_METRIC : scores
    REPLENISHMENT_POLICY ||--o{ REORDER_RECOMMENDATION : drives
    REORDER_RECOMMENDATION |o--o| PURCHASE_ORDER_LINE : "turned into"
    PURCHASE_ORDER ||--o{ PURCHASE_ORDER_LINE : contains
    PURCHASE_ORDER ||--o{ GOODS_RECEIPT : "received by"
    GOODS_RECEIPT ||--o{ INVENTORY_MOVEMENT : posts
```

| Table | Notes |
|---|---|
| `inventory_movement` | Append-only (database trigger, as with InvoiceGuard's audit log). Signed quantity, type, reason code, reference to its source document, unit cost on receipts |
| `inventory_balance` | One row per product, warehouse and bin: on hand, reserved, average cost, version. Locked with `SELECT … FOR UPDATE` when changed. `CHECK (on_hand >= 0)` unless the warehouse allows negative stock |
| `import_batch` | File hash, type, mapping, status (validating, ready, committed, undone), counts. Unique on organisation + file hash |
| `sales_transaction` | Unique on organisation + source + external reference, when present |
| `forecast_run` | Method, parameters, training window, horizon, status, created by; values and metrics are stored, not recomputed |
| `reorder_recommendation` | Every input used (forecast, lead time, MOQ, position, z, σ) is stored with the result |
| `job` | Background work: type, payload, status, attempts, progress, error |

## 7. Main design decisions

| Decision | Why |
|---|---|
| Keep a balance table as well as the ledger | Fast reads, and a hard database rule against negative stock. A nightly check compares it with the ledger |
| Lock the balance row, not the product | Two warehouses can move the same product at once without waiting |
| Weekly forecasting granularity | Daily grocery sales are noisy; weekly matches how buyers order |
| Store forecast results | Accuracy is judged later against what was predicted at that time |
| Imports in two steps (validate, then commit) | The user sees every error before anything changes |
| Sales history doesn't move stock | Past sales describe demand; the opening-stock import sets today's stock |

## 8. API outline

`/api/v1/products`, `/suppliers`, `/warehouses`, `/inventory/movements`, `/inventory/balances`, `/inventory/transfers`, `/reservations`, `/imports`, `/sales`, `/forecasts`, `/replenishment`, `/purchase-orders`, `/receipts`, `/analytics`, `/exports`, plus the reused `/auth`, `/members`, `/audit-events`, `/demo`. Lists are paged and sortable, errors use the same format as InvoiceGuard, and OpenAPI docs are generated from the code.

## 9. Screens

Dashboard · Products · Product detail (stock per warehouse, movements, forecast, policy) · Suppliers · Warehouses · Stock (balances and ledger) · Record movement · Transfers · Imports (wizard, history, error report) · Sales history · Forecasts (workspace, forecast against actual, accuracy) · Reorder (recommendations with explanations) · Purchase orders · Receive goods · Analytics · Settings (organisation, team, audit log, sent emails).

## 10. Threat model additions

| Threat | Defence |
|---|---|
| Malicious CSV (formula injection, huge files, odd encodings) | Size and row limits, UTF-8 checks, values treated only as data, formula guard on export |
| Someone faking stock by editing history | Movements are append-only in the database; corrections are visible reversing entries |
| Approving your own large purchase order | Separation of duties, enforced on the server and audited |
| Heavy forecast runs used to overload the server | Per-organisation job limit and rate limit; demo catalogue size capped |
