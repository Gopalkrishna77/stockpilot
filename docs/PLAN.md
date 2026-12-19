# StockPilot: Build Plan and Progress

Update this file at the end of every session. It is the place to resume from.

## Now

- **Stage:** launched at https://stockpilot-demo.netlify.app (milestone 9 done)
- **Next action:** measure the wake-up time after the server has slept; then project 3, SupportPulse

## Milestones

Estimates assume 2–4 hours a day and are rough. Each milestone ends with the app running and its tests passing.

| # | Milestone | Finished when | Days |
|---|---|---|---|
| 1 | **Foundation** | InvoiceGuard's sign-in, team, audit log, settings, UI kit and CI copied and renamed; new roles; repository on GitHub with CI green | 3–4 |
| 2 | **Products, suppliers, warehouses** | Product catalogue, categories, units, suppliers with terms, warehouses and bins, with screens | 4–5 |
| 3 | **Stock ledger** | Receipts, shipments, transfers, adjustments, returns, reservations; balances; concurrency and ledger-sum tests | 6–7 |
| 4 | **CSV imports and sales history** | Wizard with templates, mapping, preview, errors on each row, duplicates, history, undo; sales history screen | 5–6 |
| 5 | **Forecasting** | Demand series, 4 methods and auto, backtests, metrics, background runs, forecast workspace and charts | 7–9 |
| 6 | **Replenishment** | Policies, recommendations with explanations, overrides with reasons | 4–5 |
| 7 | **Purchase orders** | Draft, approve (separation of duties), send, receive in parts, lead-time actuals, recommendations turned into orders | 4–5 |
| 8 | **Analytics and dashboard** | Stock value, risks, slow movers, accuracy, upcoming receipts, exports | 3–4 |
| 9 | **Launch** | Grocery demo data, deployment, security and accessibility pass, restore test, page guide, case study, portfolio entry | 4–5 |

**Total: 40–50 working days**, about 8–10 weeks at 5 days a week.

Each feature follows the same order: migration → back end → tests → screen → end-to-end test.

## Definition of done

- Validated on both sides, authorised on the server, audited where sensitive
- Tests for success, failure, wrong role and wrong organisation
- Loading, empty and error states; works on a phone and by keyboard
- Test results recorded below from an actual run

## Decisions

| Date | Decision |
|---|---|
| 2026-12-19 | StockPilot is project 2. Full specification for version 1; variants, batch and expiry, and notifications move to 1.1 |
| 2026-12-19 | Demo business: Greenleaf Wholesale Foods, a fictional grocery wholesaler with internationally familiar names (North Depot, South Depot), priced in US dollars |
| 2026-12-19 | Same stack and free hosting as InvoiceGuard; its foundation is copied, not shared |
| 2026-12-19 | Forecasting is written in Java inside the app, with weekly buckets |
| 2026-12-19 | Local ports 5190/8090 (browser tests 5191/8091), so StockPilot runs next to InvoiceGuard |
| 2026-12-19 | Own brand colour (navy #163e6b, light blue in dark mode) and a stacked-boxes logo; the PURCHASING role is shown as "Buyer" |
| 2026-12-19 | Units are a fixed list (each, case, pack, bag, bottle, kg, L); kg and L allow 3 decimal places, the rest whole numbers, checked on both sides |
| 2026-12-19 | Products, suppliers and warehouses are archived, never deleted; categories can be deleted only while unused |
| 2026-12-19 | One preferred supplier per product, enforced by a partial unique index; choosing another moves the flag |
| 2026-12-19 | Demo barcodes use the 20 prefix (reserved for internal numbering), so none matches a real product |
| 2026-12-19 | Balances are kept per product and warehouse; bins are recorded on each movement but have no balance of their own (simpler, and enough for the demo) |
| 2026-12-19 | Movements are written with plain SQL under a row lock on the balance; a database trigger refuses negative stock or over-reservation unless the warehouse allows it, as a last line of defence |
| 2026-12-19 | Every stock request carries a browser-made key, so repeats are recorded once |
| 2026-12-19 | Weighted average cost per product and warehouse; priced goods in move it, everything else is valued at it. Each movement stores its own cost |
| 2026-12-19 | Transfers leave the source at once and arrive only when confirmed; cancelling returns them. Transfers are cancelled, not reversed |
| 2026-12-19 | A ledger check (on request and nightly) compares every balance with the sum of its movements |
| 2026-12-19 | Imports run in the request rather than a background job: checking and committing 50,000 rows takes seconds, and the demo files are small. Revisit if real files are slow on the free server |
| 2026-12-19 | Imports are upload → match columns → check every row → commit. Rows with problems block the commit unless the person ticks "skip them", which is recorded |
| 2026-12-19 | Duplicates: the same file (SHA-256) can be committed once unless undone; sales rows match on source + order number, or on date, product, warehouse and quantities |
| 2026-12-19 | Undo: sales rows are removed, opening stock is reversed through the ledger (refused if since shipped or moved), imported products are archived |
| 2026-12-19 | Products import needs EDIT_CATALOG and opening stock needs ADJUST_STOCK, besides RUN_IMPORTS |
| 2026-12-19 | Demo sales history (2 years, weekly, per product and depot) is generated by PostgreSQL from a simple seasonal pattern and stored as a committed import labelled "Sample data" |
| 2026-12-19 | Forecast settings are chosen by in-sample one-step error on the training weeks only; Auto picks the method with the lowest WAPE over 8 rolling origins. A test proves later weeks can't change a backtest forecast |
| 2026-12-19 | Holt-Winters is offered only when every test origin has two full years before it; the demo has 130 weeks of history so it qualifies |
| 2026-12-19 | Forecast runs work on one background thread, one run per organisation; the screen polls. Runs interrupted by a restart are marked failed at start-up. Tests run them inline |
| 2026-12-19 | The forecast range is ± 1.28 × backtest RMSE (about 80% if errors are normal); the same RMSE will be σ for safety stock |
| 2026-12-19 | The forecast chart: actual (blue) and forecast (orange) on one axis, the range as a 12% wash, a dashed "Now" reference line, crosshair tooltip and table view. The pair was validated for both StockPilot surfaces; light orange is 2.88:1 against white, so the legend and table view carry it |
| 2026-12-19 | Replenishment is a periodic review: order when position falls below the reorder point (demand over lead time + review period, plus safety stock), up to the reorder point plus one more review period of demand, then the supplier's minimum and multiple. Rules are in docs/FORECASTING.md section 6 |
| 2026-12-19 | z comes from the inverse normal (Acklam's approximation), so any service level from 50% to 99.9% works, not just a fixed table. Defaults: 95% and a 7-day review, set for the organisation |
| 2026-12-19 | A rule per product and warehouse can change the service level or review period, switch to min/max, or exclude the item |
| 2026-12-19 | Each calculation is stored as a run with every step written out, so a suggestion can be checked later even after the forecast changes. Only the latest run can be decided on; older ones are read-only |
| 2026-12-19 | Accept, change (needs a quantity and a reason) and dismiss are audited. Buyers, demand planners and the owner can decide; inventory managers can edit rules |
| 2026-12-19 | Stock on order is zero until purchase orders exist (milestone 7). The demo works out its first suggestions as soon as its forecast finishes |
| 2026-12-19 | Light-mode "wait" colour darkened from #946200 to #8a5b00 so its badge text passes 4.5:1 on tinted panels too |
| 2026-12-19 | Purchase orders go draft → approved → sent → partly received → received, or are cancelled (nothing received) or closed short (some received), each with a reason. Only drafts can be edited; an approved order can go back to draft before it is sent |
| 2026-12-19 | Separation of duties: the person who drafted an order can't approve it, except the owner, whose self-approval is marked in the audit log. Checked on the server, not just hidden in the screen |
| 2026-12-19 | Order numbers come from a counter per organisation with the organisation's prefix (PO-00001) and are never reused |
| 2026-12-19 | Receiving posts a RECEIPT to the ledger at the order's price, so the average cost moves. Up to 10% over the ordered quantity is accepted; receipts are permanent and can't be reversed from the ledger |
| 2026-12-19 | Actual lead time is the days from sending to the first delivery. On time means within the lead time the order expected (the longest of its lines' terms) |
| 2026-12-19 | Stock on order counts every open order, drafts included, so suggestions already turned into orders aren't suggested again. Cancelling an order frees its suggestions |
| 2026-12-19 | Accepted and changed suggestions become one draft per supplier and warehouse; a suggestion goes on one order at most and is locked once it's on one |
| 2026-12-19 | No emails to suppliers yet: "mark as sent" records how it was sent, and the order page prints cleanly. Sending email from the app to any address typed in would need abuse limits first |
| 2026-12-19 | Analytics are computed on request from the ledger balances, the latest forecast and open orders, not stored: at this size one query per page is fast, and figures are never stale. Rules are in docs/FORECASTING.md section 7 |
| 2026-12-19 | Thresholds are fixed for now (90 days excess, 8 weeks without a sale, 26 weeks of stock); settings can come later if customers ask |
| 2026-12-19 | CSV exports carry a UTF-8 byte-order mark for spreadsheets, prefix formula-like text with an apostrophe, and are recorded in the audit log. The ledger export stops at the newest 50,000 movements |
| 2026-12-19 | The dashboard shows what needs someone today (running short and not covered, suggestions to decide, orders to approve or late, deliveries due) for every role |
| 2026-12-19 | Launch pass: removed InvoiceGuard's unused job endpoint settings (its CSRF exception and secret), so every state-changing request needs the CSRF token. Front-end packages have no known vulnerabilities |
| 2026-12-19 | Each demo sandbox is about 10 MB (mostly sales history), so the public site allows 30 at once for 6 hours each, 5 per address an hour, to stay inside Neon's free 0.5 GB |
| 2026-12-19 | Render's automatic deploys are off; deploys run from this PC after GitHub's checks pass, as for InvoiceGuard |
| 2026-12-19 | Analytics charts: weekly sales at standard cost with the forecast (cases, kilos and packs can only be added as money), items by stock health, and expected against actual lead time. Stock value over time is left out until there is real history to show |
| 2026-12-19 | Nothing from the user's former employer is used: no code, data, customers or business rules. Methods come from public textbooks and are cited in docs/FORECASTING.md |

## Accounts needed

GitHub, Netlify, Render and Neon: all already set up for InvoiceGuard. StockPilot gets its own Render service, Neon project and Netlify site.

## Progress log

| Date | Done | Tested | Known issues |
|---|---|---|---|
| 2026-12-19 | Specification copied; PRD, architecture and plan drafted | Nothing to test yet | Waiting for approval |
| 2026-12-19 | Milestone 1: InvoiceGuard's foundation copied and renamed (sign-in, team, audit log, settings, email outbox, demo sandboxes, CI, accessibility tests); invoicing removed; new roles and permissions; one clean first migration; Greenleaf demo team; own ports, colours and logo | 73 back-end, 22 front-end and 5 browser tests (including accessibility in light and dark mode) passed locally | Deploy scripts are disabled until StockPilot has its own Render and Netlify services (milestone 9) |
| 2026-12-19 | Milestone 2: categories, products (SKU, unit, barcode, standard cost), suppliers with terms (price, lead time, minimum order, multiple, preferred), warehouses with bins; screens for each; Greenleaf demo with 63 products, 9 suppliers and 2 warehouses | 84 back-end and 26 front-end tests passed locally; new browser journey and demo test passed locally; accessibility passed in dark mode locally | All 5 GitHub checks green, including every browser test and accessibility in light and dark mode. The laptop ran out of memory during the full local browser run (OneDrive was using about 3.4 GB) |
| 2026-12-19 | Milestone 3: stock ledger with receipts, shipments, returns, counts and adjustments, reversals, transfers in transit, reservations; balances with value; ledger check; stock, movements, transfers, reservations and record screens; stock section on products; demo opening stock and activity | 96 back-end tests (including 20 simultaneous shipments of the last 10 units: exactly 10 shipped, stock never below zero), 29 front-end and 7 browser tests passed locally, including accessibility on every stock page in light and dark mode | The PC ran out of memory mid-milestone; a restart fixed it |
| 2026-12-19 | Milestone 4: CSV imports of products, opening stock and sales (templates, column suggestions, every row checked, error report as CSV, explicit skipping, duplicate detection, undo); sales history page; demo sales history | 102 back-end, 29 front-end and 9 browser tests passed locally, including accessibility on the new pages in light and dark mode | The light-mode green was darkened slightly (#166a49) after the accessibility check found a badge at 4.4:1 |
| 2026-12-19 | Milestone 5: weekly demand, moving average, exponential smoothing, Holt-Winters and Croston (SBA), rolling-origin backtests with MAE, RMSE, WAPE and bias, Auto choice, stored runs in the background, forecasts list, run results and detail chart; demo starts with a forecast; docs/FORECASTING.md | 114 back-end (including hand-worked measures and a no-leakage test), 31 front-end and 10 browser tests passed locally, including accessibility on the forecast pages in light and dark mode; chart checked by eye in both modes | The demo's generated sales make its accuracy look better than real data would |
| 2026-12-19 | Milestone 6: replenishment settings, rules per product and warehouse (forecast or min/max, or excluded), calculation runs with every step written out, suggestions by supplier with totals, accept, change with a reason, dismiss and undo, all audited; demo gets suggestions after its forecast | 126 back-end (including hand-worked reorder figures), 35 front-end and the browser tests, including accessibility on the reorder pages in light and dark mode | Stock on order counts as zero until purchase orders arrive in milestone 7 |
| 2026-12-19 | Milestone 7: purchase orders with drafting, approval by someone else, sending, receipts in parts that post to the ledger at the order price, closing short and cancelling with reasons; drafts from accepted suggestions; stock on order in replenishment; lead times expected against actual; print view; demo has orders at every stage including a late one | 130 back-end, 37 front-end and the browser tests, including a full order journey and accessibility on the order pages in light and dark mode | Orders are one currency (the organisation's) and one warehouse each |
| 2026-12-19 | Milestone 8: analytics page (stock value by category and warehouse, running short with cover against lead time, excess, slow movers, deliveries due, forecast accuracy by category and against actual sales), CSV downloads with formula guard, dashboard figures for every role | 137 back-end (including hand-worked figures and the rule boundaries), 38 front-end and 12 browser tests including a real CSV download, accessibility in light and dark mode | Actual-versus-forecast accuracy appears only once sales after a forecast are imported; the demo has none yet |
| 2026-12-19 | Milestone 9 launched: Neon, Render and Netlify set up; demo checked live (ready in 19 s, first forecast and suggestions 9 s later, secure cookies, security headers, CSV download); faked-address sign-in limit held; backup restored and figures matched; unused job settings removed; demo limited for the free database; sign-in page shows the real demo lifetime; three more analytics charts; guide, deployment notes and case study; portfolio entry published | 138 back-end, 38 front-end and 12 browser tests; all 5 GitHub checks green | Wake-up time not measured yet: the server stayed awake through the first 21-minute test |
