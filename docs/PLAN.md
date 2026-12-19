# StockPilot: Build Plan and Progress

Update this file at the end of every session. It is the place to resume from.

## Now

- **Stage:** planning. PRD, architecture and plan drafted, waiting for approval
- **Next action:** milestone 1, the foundation copied from InvoiceGuard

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
| 2026-12-19 | Nothing from the user's former employer is used: no code, data, customers or business rules. Methods come from public textbooks and are cited in docs/FORECASTING.md |

## Accounts needed

GitHub, Netlify, Render and Neon: all already set up for InvoiceGuard. StockPilot gets its own Render service, Neon project and Netlify site.

## Progress log

| Date | Done | Tested | Known issues |
|---|---|---|---|
| 2026-12-19 | Specification copied; PRD, architecture and plan drafted | Nothing to test yet | Waiting for approval |
