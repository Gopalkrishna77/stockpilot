# StockPilot: How forecasts are made

Forecasts are **estimates**. Every screen that shows one says so, and shows how accurate the same method has been on this item's own past.

The code is in `backend/src/main/java/com/stockpilot/forecasting/`. `Methods.java` holds the methods; `ForecastEngine.java` holds the testing and the choice.

## 1. Demand

- **What counts:** for each product and warehouse, weekly demand = quantity sold − quantity returned, from the imported sales history.
- **Weeks:** they run Monday to Sunday.
- **Gaps:** weeks with no sales between the first sale and the last complete week count as zero.
- **The current week:** it is left out because it is not finished. Sales so far this week would make it look low.
- **Sales history does not move stock.** It describes what customers wanted.

## 2. Methods

Every method is fitted on a **training series only**. Its settings are chosen by the smallest in-sample one-step-ahead squared error on that training series, so nothing after the training period can influence them.

| Method | Formula | Settings tried | Used for |
|---|---|---|---|
| Moving average | Mean of the last *w* weeks, flat | *w* = 4, 8 or 13 | Steady items |
| Simple exponential smoothing | level = α·y + (1 − α)·level; forecast = last level, flat | α = 0.05 to 0.95 | Steady items that drift |
| Holt-Winters, additive, 52-week season | level = α(y − s) + (1 − α)(level + trend); trend = β(Δlevel) + (1 − β)trend; s = γ(y − level) + (1 − γ)s; forecast *k* weeks ahead = level + *k*·trend + s | α ∈ {0.05, 0.1, 0.2, 0.3, 0.5}, β ∈ {0, 0.01, 0.05}, γ ∈ {0.05, 0.1, 0.2, 0.3} | Items with a yearly pattern |
| Croston, SBA variant | Smooths the size of non-zero sales (*z*) and the gap between them (*p*) separately; weekly rate = (1 − α/2)·*z*/*p* | α ∈ {0.05, 0.1, 0.2, 0.3} | Items with no sales in more than half the weeks |

**Holt-Winters starting values** come from the first two years:
- the trend from the change between the two years' means;
- the level at the end of the first year;
- the seasonal terms as the average of both years' deviations from their own (trend-adjusted) mean.

All forecasts are floored at zero.

## 3. Testing on weeks the method never saw

For each method that applies, the test uses **8 rolling origins**: the last 8 possible starting weeks. At each origin:
1. The method is fitted on the weeks **before** the origin only.
2. It forecasts the next *h* weeks, where *h* is the run's horizon.
3. Those forecasts are compared with what actually sold.

Errors are pooled over every origin and horizon:

| Measure | Formula | Reading |
|---|---|---|
| MAE | mean of \|forecast − actual\| | Average miss per week, in units |
| RMSE | √(mean of (forecast − actual)²) | Like MAE, but large misses count more |
| WAPE | Σ\|forecast − actual\| ÷ Σ actual | Total miss as a share of total sold; 0% is perfect |
| Bias | Σ(forecast − actual) ÷ Σ actual | Above zero: forecasts ran high. Below: low |

WAPE and bias are not defined when nothing was sold in the tested weeks.

**Leakage:** a test (`ForecastEngineTest.theBacktestNeverSeesTheWeeksItForecasts`) changes every week after the last origin and checks that the forecasts made at that origin are unchanged.

## 4. Choosing a method ("Auto")

| Situation | What happens |
|---|---|
| Normal | Every method that applies is tested as above; the one with the **lowest WAPE** is used. Ties go to the simpler method |
| Holt-Winters | Applies only when every test origin has two full years before it: at least 104 + *h* + 7 weeks of history |
| Croston | Applies only to intermittent items |
| Too little history to test anything | The forecast is the average of all the weeks there are, marked **less certain** |
| Fewer than 26 weeks of history, or a tested WAPE above 50% | The forecast is also marked less certain |

## 5. The range

The forecast range shown is forecast ± 1.28 × RMSE, floored at zero. It is roughly an 80% range if errors are normal and steady over time, which is an assumption: treat it as a guide. The same RMSE is the σ used for safety stock in replenishment.

## 6. From forecast to reorder suggestion

Replenishment uses the latest finished forecast run. For each product in each warehouse:

| Step | Rule |
| --- | --- |
| Days to cover | supplier lead time (the preferred supplier's, or the product's own if set) + review period (default 7 days) |
| Forecast demand | forecast over those days; each week's forecast is spread evenly over its 7 days, and the last week repeats past the 13-week horizon |
| Safety stock | z × σ × √(days to cover ÷ 7), where σ is the backtest RMSE per week and z is the inverse normal of the service level (95% → 1.645), computed with Acklam's approximation |
| Reorder point | forecast demand + safety stock |
| Position | on hand + in transit + on order − reserved, where on order is what is still due on open purchase orders, drafts included |
| Order | none if position ≥ reorder point; otherwise reorder point + one more review period of demand − position, raised to the supplier's minimum order and rounded up to its order multiple |

The extra review period of demand means an order lasts until the review after it arrives, so the same item is not ordered again every week. Quantities for units without decimals are rounded up. A per-warehouse rule can replace this with a simple **min/max** (order up to max when position falls below min) or exclude the item. Every step is stored as text with the numbers used, so a suggestion can be checked by hand later even after the forecast changes.

## 7. Stock health (Analytics)

Worked out on request for every active product in every active warehouse that has stock, sales, a forecast or goods on order there.

| Figure | Rule |
| --- | --- |
| Expected weekly sales | Average of the first 4 weeks of the latest finished forecast; without one, the last 13 weeks' sales ÷ 13 |
| Days of cover | available (on hand − reserved) × 7 ÷ expected weekly sales; blank when the item isn't selling |
| Out of stock | nothing available while it is still selling |
| Runs out before a new order arrives | days of cover below the preferred supplier's lead time (7 days if there is no supplier) |
| Low | days of cover below lead time + review period |
| Covered by orders | the same, counting goods in transit and still due on open purchase orders, reaches lead time + review period |
| Excess | stock beyond 90 days of expected sales, valued at average cost |
| Slow mover | stock on hand and either no sale for 8 weeks, never sold (and no forecast), or more than 26 weeks of stock at the last 13 weeks' rate |
| Stock value | on hand × weighted average cost (the product's standard cost if nothing has been received at a price) |
| Accuracy | median tested WAPE of the latest forecast, by category; and, once later sales arrive, each earlier forecast's actual WAPE over the weeks that have happened |

An item can be both excess and a slow mover; they answer different questions. CSV downloads use the same figures, and text that a spreadsheet would treat as a formula starts with an apostrophe.

## 8. Limitations

- **Weekly only.** Daily patterns (weekday versus weekend) are not modelled.
- **No promotions, prices, holidays that move date, or stock-outs.** A week where the item was out of stock shows low sales, which understates demand.
- **One season length (52 weeks).** Leap weeks are ignored.
- **The settings grids are small** on purpose, so a run finishes quickly on a small server. A larger search might fit slightly better.
- **The demo's sales history is generated** from a simple seasonal pattern with noise, so its accuracy figures are better than real data would usually give.

## Sources

- R. J. Hyndman and G. Athanasopoulos, *Forecasting: Principles and Practice*, 3rd edition, OTexts, 2021: chapters 5 (accuracy measures, time-series cross-validation), 8 (exponential smoothing, Holt-Winters).
- A. A. Syntetos and J. E. Boylan, "The accuracy of intermittent demand estimates", *International Journal of Forecasting* 21 (2005) 303–314 (the SBA correction).
- J. D. Croston, "Forecasting and stock control for intermittent demands", *Operational Research Quarterly* 23 (1972) 289–303.
