# StockPilot: Original specification

Copied unchanged from the project prompt pack (December 2026). The PRD records what version 1 builds from it.

```text
COMMON REQUIREMENTS FOR ALL SEVEN - Prefer a modular monolith; do not
introduce microservices without a strong reason. - Multi-tenant
isolation if multiple organizations can use the product. - Server-side
authorization on every protected operation; frontend route guards are
not security. - Versioned database migrations, foreign keys,
constraints, indexes and transactions. - Validate all input on both
frontend and backend. - Consistent API errors, pagination, filtering and
sorting. - UTC timestamps, explicit timezone handling and decimal-safe
money calculations. - Password hashing using a modern algorithm; secure
token/session lifecycle. - Rate limiting, secure headers, safe CORS,
file-upload protections and audit logs. - Never commit secrets. Provide
.env.example with placeholders only. - Unit, integration, authorization,
tenant-isolation and end-to-end tests. - Docker Compose local
environment, CI pipeline, health checks and structured logs. - README,
architecture diagram, ERD, API docs, setup guide, deployment runbook and
backup/restore instructions. - Fictional seed/demo data only. Never use
employer-owned code, private data or credentials. - Clearly identify
assumptions, limitations and any work requiring
legal/security/compliance review. - Never claim tests passed unless they
were actually run.

============================================================ 2.
STOCKPILOT — INVENTORY, REPLENISHMENT & DEMAND FORECASTING
============================================================

ROLE Build StockPilot for retailers, wholesalers and distributors. It
should combine product and warehouse master data, a traceable inventory
ledger, sales imports, demand forecasting and explainable reorder
recommendations.

USERS Owner/admin, inventory manager, warehouse operator, demand
planner, purchasing user and read-only analyst. Define role permissions.

CORE WORKFLOWS 1. Configure products, suppliers, warehouses and stock
locations. 2. Import sales history and stock data from CSV. 3. Preview,
map columns and validate rows before committing. 4. Record receipts,
shipments, transfers, returns and adjustments. 5. View stock balances
and movement history. 6. Run forecasts for selected SKUs and a
configurable horizon. 7. Generate reorder recommendations using lead
time, safety stock and supplier constraints. 8. Review/override
recommendations with a reason. 9. Compare forecast against actual sales
and track accuracy.

MODULES A. Product master: SKU, name, category, unit, barcode, active
status, variants and supplier relationships. B. Supplier master:
supplier contacts, product sourcing, lead time, minimum order quantity
and order multiples. C. Warehouse/location: multiple warehouses and
optional bin locations. D. Inventory ledger: immutable movement records
for receipts, shipments, transfers, adjustments, returns and
reservations. Use transactions to prevent corrupt balances; prevent
negative stock where configured. E. CSV import wizard: downloadable
templates, column mapping, preview, row-level errors, duplicate
detection, idempotent batches, import history and safe retry/rollback
strategy. Never silently discard invalid rows. F. Sales history: source,
SKU, date, quantity, returns/adjustments and import lineage. G.
Forecasting: moving average, simple exponential smoothing and optional
Holt-Winters when history supports seasonality. Optional
intermittent-demand method for sparse demand. Provide backtesting,
MAE/RMSE/WAPE definitions, forecast horizon, training window and
limitations. Prevent data leakage. Label forecasts as estimates, not
certainty. H. Replenishment: lead-time demand, documented safety-stock
method, reorder point, target assumptions, MOQ, order multiples, open
POs, reservations and suggested order quantity. Explain every
recommendation and allow audited overrides. I. Purchase orders and
receipts: draft/approve/receive replenishment POs and compare expected
vs actual lead time. J. Analytics: stock on hand/value, low-stock risk,
stockouts, excess/slow movers, forecast vs actual, accuracy and upcoming
receipts.

SUGGESTED DATA MODEL Organization, User, Role, Product, ProductCategory,
Supplier, SupplierProduct, Warehouse, StockLocation, InventoryMovement,
InventoryBalance (if maintained), Reservation, ImportBatch,
ImportRowError, SalesTransaction, ForecastRun, ForecastValue,
ForecastMetric, ReplenishmentPolicy, ReorderRecommendation,
PurchaseOrder, PurchaseOrderLine, GoodsReceipt, Notification,
AuditEvent.

API AREAS /api/v1/products, /suppliers, /warehouses,
/inventory/movements, /inventory/balances, /imports, /sales, /forecasts,
/replenishment, /purchase-orders, /receipts, /analytics.

FRONTEND SCREENS Dashboard; product catalogue; supplier directory;
warehouse setup; inventory ledger/balances; CSV import wizard and error
report; sales history; forecast workspace; forecast-vs-actual charts;
replenishment recommendations; PO management; analytics and settings.

ACCEPTANCE TESTS - Stock is traceable to movement records. - Concurrent
stock updates cannot corrupt balances. - Duplicate imports do not
double-count sales. - Invalid CSV rows are clearly reported before
commit. - Forecast backtesting avoids leakage and metrics are tested. -
Reorder recommendations explain inputs and formulas. - Manual overrides
are audited. - Tests cover inventory transactions, imports, forecasts
and replenishment.
```
