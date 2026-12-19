# Case study: StockPilot

**Live:** <https://stockpilot-demo.netlify.app> · **Code:** <https://github.com/Gopalkrishna77/stockpilot>

## The problem
Wholesalers and distributors often run stock from spreadsheets and gut feel. Stock counts drift from reality, nobody can say why a number changed, and reorders are either too late (empty shelves) or too big (cash tied up in slow stock). Forecasting tools that exist tend to be black boxes, so buyers don't trust their numbers.

This is an independent portfolio project, not client work. All data in it is fictional.

## The result
One place to keep a traceable stock ledger, forecast weekly demand, decide what to reorder and follow orders to delivery. Every suggestion shows its arithmetic step by step, every forecast shows how accurate it was on weeks it never saw, and every change to stock is a permanent record.

## Decisions that matter

| Risk | What StockPilot does |
|---|---|
| Stock figures nobody can explain | Stock changes only through ledger movements that can't be edited or deleted, even directly in the database. Mistakes are reversed with an opposite movement, and a nightly check compares every balance with the sum of its movements. |
| Two people moving the same stock at once | Each posting locks that product's balance in that warehouse; the database refuses negative stock as a last line of defence. Requests carry a one-time key, so a double click records once. |
| Forecasts that look good but aren't | Four methods (moving average, exponential smoothing, Holt-Winters, Croston for intermittent demand) are tested on 8 rolling origins they never saw. A test proves later weeks can't leak into a backtest. Auto picks the lowest error, and the screen says why. |
| Reorders people can't check | Each suggestion stores the forecast, safety stock, reorder point, stock position and supplier terms it used, written out as sums. Changing one needs a reason, and the audit log keeps the original. |
| One person ordering and approving | The person who drafts a purchase order can't approve it, enforced on the server; only the owner may, and that is recorded. |
| Receipts that don't match orders | Deliveries post to the ledger at the order price (moving average cost), up to 10% over the order, and can't be quietly reversed afterwards. |
| One company seeing another's data | Every table carries the company, with database keys that tie records to it, and tests that try to cross over. |
| A spreadsheet export running a formula | Exported text that starts like a formula is disarmed, and each download is audited. |
| A public demo filling a free database | Each visitor gets a private sandbox (about 10 MB), at most 30 at once, deleted after 6 hours. |

## Found by testing the real deployment
- **The sign-in page promised 24 hours** for a demo while the live site, sized for the free database, deletes them after 6. The server now reports its real setting and the page shows it.
- **A leftover endpoint exception** from the first project switched off cross-site request protection for a path StockPilot doesn't use. It was removed before launch.
- **Measured live:** a demo is ready in about 20 seconds, and its first forecast of 126 product-and-warehouse series plus the reorder suggestions finish about 10 seconds later on the free server. Faked address headers don't get round the sign-in limit, and a backup restored on ordinary PostgreSQL matched the live figures exactly.

## Quality
138 back-end, 38 front-end and 12 browser tests run on every push, including forecast error measures and reorder figures worked out by hand, and automated accessibility checks on every main page in light and dark mode. Those tools find many problems but don't replace testing with real users.

## Built with
Java 21, Spring Boot, PostgreSQL, React, Tailwind CSS, Docker, GitHub Actions. Hosted free on Netlify, Render and Neon.

## Limits
- The free server sleeps when idle, so the first visit can be slow.
- Weekly forecasts only: no promotions, prices or holidays that move, and stock-outs aren't separated from low demand.
- Purchase orders are not emailed to suppliers; "mark as sent" records how they were sent, and the order prints cleanly.
- One currency per organisation; analytics thresholds (90 days excess, 8 weeks without a sale) are fixed.
- The demo's sales history is generated, so its forecast accuracy is better than real data would usually give.
