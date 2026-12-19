# StockPilot: Page by page

What each screen is for, who can change things on it, and where its figures come from. The rules behind the numbers are in [FORECASTING.md](FORECASTING.md); who may do what is in [PRD.md](PRD.md) section 3.

The public demo signs every visitor in as the owner of *Greenleaf Wholesale Foods*, a fictional wholesaler with two warehouses, 63 products, 9 suppliers and 2½ years of weekly sales. Each visitor gets their own copy, deleted after a few hours.

## Getting in
- **Sign in** (`/login`) with email and password, or **Try the live demo**.
- **Forgot password** sends a link that works once, for 30 minutes.
- **Invitations** arrive by email; the link sets a name and password and joins the team with the role chosen by the owner.

## Daily work

### Dashboard (`/`)
Stock value, items running short and not covered by orders, suggestions waiting for a decision, and purchase orders to approve (or awaiting delivery, for roles that can't approve). Below: the most urgent shortages, the next deliveries and recent activity.

### Stock (`/stock`)
What is on hand, reserved and available in each warehouse, valued at weighted average cost. From here: **Receive**, **Ship**, **Customer return**, **Count or adjust** (needs a reason), **Transfers** between warehouses, **Reservations** for customer orders, and the **Ledger** of every movement with its running balance. Mistakes are put right with a reversal, never by editing history; receipts against a purchase order are corrected with an adjustment instead.

### Reorder (`/reorder`)
Order suggestions worked out from the latest forecast, stock, goods on the way and supplier terms. Each suggestion opens to show its working step by step. **Accept**, **Change quantity** (needs a reason) or **Dismiss**; then **Create draft orders** turns accepted and changed suggestions into one draft purchase order per supplier and warehouse. **Settings** holds the service level and review period, and each product page can set its own rule per warehouse (forecast-based, minimum and maximum, or not reordered).

### Purchase orders (`/purchase-orders`)
Draft → approved → sent → received (in parts if need be). Whoever drafted an order can't approve it, except the owner, whose self-approval is recorded. An approved order can go back to draft before it is sent. On the order page: **Mark as sent**, **Receive goods** (up to 10% over the order), **Close without the rest** or **Cancel**, each with a reason. Orders past their expected date are marked **Late**. The page prints cleanly for sending to a supplier. **Lead times** compares what each supplier's terms promise with how long deliveries really took.

### Forecasts (`/forecasts`)
Weekly demand forecasts for every product in every warehouse, 13 weeks ahead. Each method is tested on weeks it never saw, and **Auto** picks the most accurate. A forecast page shows the chart (actual sales, forecast and an 80% range) with a table view, the error measures and why the method was chosen.

### Analytics (`/analytics`)
Stock value by category and warehouse; items **running short** (days of cover against lead time); **excess** stock beyond 90 days; **slow movers**; goods **arriving**; and **forecast accuracy** by category and, once later sales arrive, against what actually sold. Every list can be narrowed to one warehouse and **downloaded as CSV**; downloads are recorded in the audit log.

### Sales history (`/sales`) and Imports (`/imports`)
Sales by week, product and warehouse. Imports take CSV files of products, opening stock or sales: upload, match the columns, check every row, then commit. A batch can be undone.

### Products, Suppliers, Warehouses
The catalogue with units and categories; suppliers with their prices, minimum orders, order multiples and lead times (one preferred supplier per product); warehouses and their bins. Archived records stay in history but can't be used for new work.

## Settings
- **Organisation**: company details, currency, time zone, purchase order prefix and logo.
- **Team**: invite people, change roles, remove members.
- **Sent emails**: every email the app has sent or, in the demo, captured instead of sending.
- **Audit log**: who did what and when, in plain words.

## Roles
| Role | Mainly does |
|---|---|
| Owner | Everything, including approving their own orders |
| Inventory manager | Catalogue, stock counts and adjustments, reorder rules, approving orders, receiving |
| Warehouse operator | Receiving, shipping, transfers |
| Demand planner | Imports, forecasts, reorder rules and decisions |
| Buyer | Suppliers, reorder decisions, drafting and sending orders, receiving |
| Analyst | Sees everything, changes nothing |
