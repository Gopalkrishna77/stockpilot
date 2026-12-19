# StockPilot: Product Requirements

Status: **draft for approval** · 19 December 2026 · Source: [SPEC.md](SPEC.md)

## 1. What it is

StockPilot helps wholesalers, distributors and retailers know what they have, where it is, what will sell and what to order next. It keeps a traceable stock ledger, imports sales history from CSV, forecasts demand and recommends reorders that explain their own arithmetic.

It is **not** an accounting system, a point-of-sale system or a warehouse robot controller. Forecasts are estimates, and the app says so wherever one is shown.

**Demo story:** *Greenleaf Wholesale Foods* (fictional), a grocery and household-goods wholesaler with 2 warehouses (North Depot and South Depot), about 60 products and 8 suppliers, trading in US dollars. It has 2 years of weekly sales history with a year-end holiday peak, a summer rise in drinks and ice cream, steady staples and a few slow-moving items. All names are invented.

**Why we are building it**
1. A live demo of inventory, forecasting and purchasing, one of the most requested kinds of business software.
2. It reuses InvoiceGuard's tested foundation, so the new work is all in the domain.

## 2. Scope

### Version 1: what we build now

| Area | Included |
|---|---|
| Organisation and team | Sign-in, roles, invitations, audit log, settings, demo sandboxes (reused from InvoiceGuard) |
| Products | SKU, name, category, unit, barcode, active flag, unit cost, supplier links |
| Suppliers | Contacts, products supplied, lead time, minimum order quantity (MOQ), order multiple, supplier SKU and price |
| Warehouses | Several warehouses, optional bin locations |
| Stock ledger | Receipts, shipments, transfers, adjustments, returns and reservations, recorded as permanent movements; balances per product and warehouse; negative stock blocked unless a warehouse allows it |
| CSV imports | Products, opening stock and sales history. Templates, column mapping, preview with errors on each row, duplicate detection, safe repeat of the same file, history, undo of a whole batch |
| Sales history | Date, product, warehouse, quantity, returns, channel and source, with a link back to the import |
| Forecasting | Weekly demand per product and warehouse. Moving average, simple exponential smoothing, Holt-Winters when there are 2 years of history, Croston's method for intermittent demand, and "auto", which picks the method with the best backtest |
| Accuracy | Backtests that never see the future (rolling origin), with MAE, RMSE, WAPE and bias; forecast against actual, tracked over time |
| Replenishment | Policy per product (service level, review period); lead-time demand, safety stock, reorder point and suggested quantity, rounded to MOQ and multiples, with a written explanation. Overrides need a reason and are audited |
| Purchase orders | Draft, approve, mark as sent, receive in parts, close; expected and actual lead time compared |
| Analytics | Stock on hand and value, low-stock and stockout risk, excess and slow movers, forecast accuracy, upcoming receipts, CSV exports |

### Version 1.1: after launch
- Product variants (size, pack)
- Batch and expiry tracking (important for groceries; first in line)
- In-app and email notifications for low stock and late purchase orders
- Supplier performance scorecard

### Out of scope
Accounting entries, invoicing customers (InvoiceGuard does that), barcode scanner hardware, marketplace integrations, multi-currency stock valuation.

## 3. Roles and permissions

| Action | Owner | Inventory manager | Warehouse operator | Demand planner | Buyer (purchasing) | Analyst |
|---|:-:|:-:|:-:|:-:|:-:|:-:|
| Team, roles, organisation settings | ✓ | | | | | |
| Products, categories, warehouses | ✓ | ✓ | | | | |
| Suppliers and supplier terms | ✓ | ✓ | | | ✓ | |
| Record receipts, shipments, transfers, returns | ✓ | ✓ | ✓ | | | |
| Adjustments (stock count corrections) | ✓ | ✓ | | | | |
| Run CSV imports, undo a batch | ✓ | ✓ | | ✓ | | |
| Run and save forecasts | ✓ | | | ✓ | | |
| Replenishment policies | ✓ | ✓ | | ✓ | | |
| Override a recommendation | ✓ | | | ✓ | ✓ | |
| Create and edit draft purchase orders | ✓ | | | | ✓ | |
| Approve purchase orders | ✓ | ✓ | | | | |
| Receive against a purchase order | ✓ | ✓ | ✓ | | ✓ | |
| View everything, analytics and exports | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |
| Audit log | ✓ | ✓ | | | | ✓ |

- Approving a purchase order needs a different person from the one who created it, except for the owner. This is separation of duties.
- An organisation always keeps at least one active owner.
- The server enforces every rule. A record in another organisation returns **404**.

## 4. Stock rules

1. **The ledger is the truth.** Every change in stock is a permanent movement: product, warehouse (and bin), quantity, type, reason, reference, who and when. A mistake is corrected by a reversing movement, never by editing or deleting.
2. **Balances follow the ledger.** The on-hand balance for each product and warehouse is updated in the same transaction as the movement, with the balance row locked. A nightly check, plus a test, confirms that every balance equals the sum of its movements.
3. **Negative stock is refused** unless the warehouse explicitly allows it. Two people shipping the last unit at once: one succeeds, the other gets a clear error.
4. **Transfers** are one record that moves stock out of one warehouse and into another in a single transaction. Stock in transit is shown until the receiving warehouse confirms.
5. **Reservations** set stock aside for an order. Available = on hand − reserved. Shipping uses up a reservation.
6. **Quantities** are exact decimals (up to 3 decimal places, for kilograms and litres) in the product's unit.
7. **Stock value** uses weighted average cost per product and warehouse, updated on each receipt. Money is exact decimal, in the organisation's currency.

## 5. Forecasting and replenishment rules

**Demand** is weekly sales minus customer returns, per product and warehouse, in the organisation's time zone. Weeks run Monday to Sunday.

**Methods**

| Method | Used when |
|---|---|
| Moving average (4, 8 or 13 weeks) | Simple, steady items |
| Simple exponential smoothing | Steady items with gradual drift |
| Holt-Winters, additive, 52-week season | At least 104 weeks of history |
| Croston (SBA variant) | More than half the weeks have zero sales |
| Auto | Backtests each method that applies and keeps the lowest WAPE |

**Backtesting:** the model is fitted only on weeks before each test origin (rolling origin, at least 8 origins). Future weeks are never used to choose parameters. Metrics:
- MAE = mean of |actual − forecast|
- RMSE = √(mean of (actual − forecast)²)
- WAPE = Σ|actual − forecast| ÷ Σ actual
- Bias = Σ(forecast − actual) ÷ Σ actual

Every formula is shown in the app and in `docs/FORECASTING.md`, with its limitations.

**Replenishment** (per product and warehouse)
- Lead-time demand = forecast demand over (lead time + review period)
- Safety stock = z × σ × √((lead time + review period in days) ÷ 7), where σ is the backtest RMSE per week and z comes from the service level (for example, 95% gives 1.65)
- Reorder point = lead-time demand + safety stock
- Position = on hand + in transit (transfers in) + on order − reserved
- Suggested quantity = 0 if position is above the reorder point. Otherwise the order brings the position back up to the reorder point plus one review period of demand, raised to at least the MOQ and rounded up to the order multiple.

Each recommendation stores the inputs it used, and the screen shows the sum line by line. An override keeps the original figures, the new quantity, the reason and who made it.

## 6. Acceptance criteria

1. Every balance can be traced to its movements, and the sum check passes after a full demo run.
2. 20 simultaneous shipments of the last units never take stock below zero (concurrency test).
3. Importing the same sales file twice does not double-count, and the second attempt reports it as a duplicate.
4. A file with bad rows shows every error, with row number and column, before anything is saved; nothing is silently skipped.
5. Undoing an import batch removes its effect completely, and the audit log records it.
6. Backtests are tested to prove that no data after the origin is used.
7. MAE, RMSE, WAPE and bias match values worked out by hand in tests.
8. Each recommendation shows its inputs and formula; overrides are audited.
9. Receiving part of a purchase order updates stock, average cost, the open quantity and the actual lead time.
10. Every role is tested against its permissions, and every organisation against isolation.

## 7. Edge cases already decided

| Case | Decision |
|---|---|
| A product has no sales history | No forecast; the screen says why. Replenishment uses a manual minimum and maximum if set |
| Under 8 weeks of history | Moving average only, marked "low confidence" |
| A CSV mentions an unknown SKU | Row error; nothing is created by accident. The product import comes first |
| Same sale in two different files | Detected by source + external reference, or by date + SKU + warehouse + quantity when there is no reference; shown as a duplicate for the user to decide |
| Stock count finds a difference | Adjustment movement with a reason code; needs inventory manager or above |
| Supplier changes lead time | Applies to new recommendations; old ones keep the value they used |
| Purchase order over-received | Allowed up to 10% with a warning; more needs a new order (sent orders can't be edited) |
| Receipt against a purchase order booked wrongly | Can't be reversed; corrected with a stock adjustment, so the order's received quantities stay true |
| Product made inactive | Stays in history and reports; can't be used in new orders or movements |

## 8. Other requirements

- Same security base as InvoiceGuard: hashed passwords, HttpOnly session cookie, CSRF protection, rate limits, security headers, audit log, tenant isolation.
- CSV uploads up to 5 MB and 50,000 rows, checked for type and size; spreadsheet formula injection blocked in exports.
- Forecast runs for the whole demo catalogue finish in under 30 seconds on the free server, with progress shown.
- Works on a phone for warehouse tasks (receive, ship, count); the forecasting screens are built for desktop.
- WCAG 2.1 AA checked with automated tests on every page, in light and dark mode.

## 9. Before real customers use it
Load testing with a realistic catalogue (5,000+ products), a review of the forecasting method by someone with demand-planning experience, a security review, and backup monitoring on a paid database plan.
