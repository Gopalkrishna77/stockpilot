package com.stockpilot.forecasting;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import com.stockpilot.forecasting.Methods.Kind;

/**
 * Forecasts one weekly series: tests every method that applies on past weeks it never saw
 * (rolling origin), then forecasts with the chosen one. Pure arithmetic, no database.
 */
final class ForecastEngine {

	/** Number of rolling origins in a backtest. */
	static final int ORIGINS = 8;

	/** Below this many weeks a forecast is still made, but marked low confidence. */
	static final int CONFIDENT_HISTORY = 26;

	/** An 80% range is the forecast ± this many backtest RMSEs. */
	static final double Z_80 = 1.2816;

	record Metrics(double mae, double rmse, Double wape, Double bias, int origins) {
	}

	record Candidate(String method, boolean applies, String reason, Metrics metrics) {
	}

	/** One forecast with the actual it is compared to, at the last backtest origin. */
	record Point(int week, double forecast, double actual) {
	}

	record Result(Kind method, Map<String, Object> parameters, double[] forecast, double[] low, double[] high,
			Metrics metrics, List<Candidate> candidates, List<Point> backtest, boolean lowConfidence, String note,
			int zeroWeeks) {
	}

	private ForecastEngine() {
	}

	/**
	 * @param y weekly demand, oldest first, ending with the last complete week
	 * @param requested a method, or null for "auto": the one with the lowest backtest WAPE
	 */
	static Result forecast(double[] y, int h, Kind requested) {
		int zeros = (int) java.util.Arrays.stream(y).filter(v -> v == 0).count();
		if (y.length == 0 || zeros == y.length) {
			return new Result(null, Map.of(), new double[0], new double[0], new double[0], null, List.of(), List.of(),
					true, y.length == 0 ? "No sales history yet." : "No sales in the history, so nothing to forecast.",
					zeros);
		}
		boolean intermittent = zeros * 2 > y.length;
		List<Candidate> candidates = new ArrayList<>();
		for (Kind kind : Kind.values()) {
			String reason = reasonNotApplicable(kind, y, h, intermittent);
			if (requested != null && kind != requested) {
				continue;
			}
			candidates.add(reason == null ? new Candidate(kind.name(), true, null, backtest(kind, y, h).metrics())
					: new Candidate(kind.name(), false, reason, null));
		}

		Kind chosen = candidates.stream()
			.filter(c -> c.applies() && c.metrics() != null)
			.min(Comparator.comparingDouble((Candidate c) -> c.metrics().wape() == null ? c.metrics().mae()
					: c.metrics().wape()).thenComparingInt(c -> Kind.valueOf(c.method()).ordinal()))
			.map(c -> Kind.valueOf(c.method()))
			.orElse(null);
		String note = null;
		boolean low = y.length < CONFIDENT_HISTORY;
		if (chosen == null) {
			if (requested != null) {
				String reason = candidates.isEmpty() ? "" : candidates.getFirst().reason();
				return new Result(null, Map.of(), new double[0], new double[0], new double[0], null, candidates,
						List.of(), true, reason, zeros);
			}
			// Too little history to test anything: fall back to the average of what there is.
			chosen = Kind.MOVING_AVERAGE;
			low = true;
			note = "Only " + y.length + (y.length == 1 ? " week" : " weeks")
					+ " of history, too few to measure accuracy. Shown as the average of those weeks.";
		}
		else if (low) {
			note = "Only " + y.length + " weeks of history, so this is less certain.";
		}

		boolean fallback = note != null && metricsMissing(candidates, chosen);
		Methods.Fit fit = fallback
				? new Methods.Fit(Methods.flat(Methods.mean(y, 0, y.length), h), Methods.params("window", y.length))
				: chosen.fit(y, h);
		Kind finalChoice = chosen;
		Candidate picked = candidates.stream().filter(c -> c.method().equals(finalChoice.name())).findFirst().orElse(null);
		Metrics metrics = picked == null ? null : picked.metrics();
		List<Point> points = metrics == null ? List.of() : backtest(chosen, y, h).points();
		if (metrics != null && metrics.wape() != null && metrics.wape() > 0.5) {
			low = true;
			note = "Past forecasts for this item were often far off (WAPE above 50%), so treat this one with care.";
		}
		double sigma = metrics == null ? 0 : metrics.rmse();
		double[] lower = new double[h];
		double[] upper = new double[h];
		for (int i = 0; i < h; i++) {
			lower[i] = Math.max(0, fit.forecast()[i] - Z_80 * sigma);
			upper[i] = fit.forecast()[i] + Z_80 * sigma;
		}
		return new Result(chosen, fit.parameters(), fit.forecast(), lower, upper, metrics, candidates, points, low,
				note, zeros);
	}

	private static boolean metricsMissing(List<Candidate> candidates, Kind kind) {
		return candidates.stream().noneMatch(c -> c.method().equals(kind.name()) && c.metrics() != null);
	}

	/** Why a method can't be tested on this series, or null when it can. */
	static String reasonNotApplicable(Kind kind, double[] y, int h, boolean intermittent) {
		int firstOrigin = y.length - h - (ORIGINS - 1);
		if (kind == Kind.CROSTON && !intermittent) {
			return "Sells in most weeks, so not intermittent.";
		}
		if (kind == Kind.HOLT_WINTERS && intermittent) {
			return "Sells in too few weeks for a seasonal pattern.";
		}
		if (firstOrigin < kind.minimumTraining) {
			return kind == Kind.HOLT_WINTERS
					? "Needs two full years of history before each test week (" + (kind.minimumTraining + h + ORIGINS - 1)
							+ " weeks in all); there are " + y.length + "."
					: "Needs at least " + (kind.minimumTraining + h + ORIGINS - 1) + " weeks of history to test; there are "
							+ y.length + ".";
		}
		return null;
	}

	record Backtest(Metrics metrics, List<Point> points) {
	}

	/**
	 * Rolling-origin evaluation. At each of the last {@link #ORIGINS} origins the method is
	 * fitted on the weeks before the origin only, and its h-week forecast is compared with what
	 * actually sold. Errors are pooled over every origin and horizon.
	 */
	static Backtest backtest(Kind kind, double[] y, int h) {
		int firstOrigin = y.length - h - (ORIGINS - 1);
		Errors errors = new Errors();
		List<Point> last = List.of();
		for (int origin = firstOrigin; origin < firstOrigin + ORIGINS; origin++) {
			// Fitted on the weeks before the origin only: later weeks can't influence it.
			double[] f = kind.fit(java.util.Arrays.copyOfRange(y, 0, origin), h).forecast();
			List<Point> points = new ArrayList<>();
			for (int k = 0; k < h; k++) {
				errors.add(f[k], y[origin + k]);
				points.add(new Point(origin + k, f[k], y[origin + k]));
			}
			last = points;
		}
		return new Backtest(errors.metrics(ORIGINS), last);
	}

	/**
	 * MAE = mean |f − a|; RMSE = √(mean (f − a)²); WAPE = Σ|f − a| ÷ Σa; bias = Σ(f − a) ÷ Σa.
	 * WAPE and bias are undefined (null) when nothing sold.
	 */
	static final class Errors {

		private double absolute;
		private double squared;
		private double signed;
		private double actualTotal;
		private int count;

		void add(double forecast, double actual) {
			double e = forecast - actual;
			absolute += Math.abs(e);
			squared += e * e;
			signed += e;
			actualTotal += actual;
			count++;
		}

		Metrics metrics(int origins) {
			return new Metrics(absolute / count, Math.sqrt(squared / count),
					actualTotal > 0 ? absolute / actualTotal : null, actualTotal > 0 ? signed / actualTotal : null, origins);
		}
	}
}
