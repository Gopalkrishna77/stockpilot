package com.stockpilot.forecasting;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The forecasting methods. Each one is fitted on a training series only and returns a
 * forecast for the next {@code h} weeks, plus the parameters it chose. Parameters are chosen
 * by the smallest in-sample one-step-ahead squared error on that training series, so nothing
 * after the training period can influence them.
 *
 * <p>Formulas follow Hyndman and Athanasopoulos, <i>Forecasting: Principles and Practice</i>
 * (3rd ed., chapters 8 and 13), and Syntetos and Boylan (2005) for the SBA variant of
 * Croston's method. See docs/FORECASTING.md.
 */
final class Methods {

	private Methods() {
	}

	/** A fitted method: its forecast and the parameters it settled on. */
	record Fit(double[] forecast, Map<String, Object> parameters) {
	}

	enum Kind {
		MOVING_AVERAGE(4), SES(4), HOLT_WINTERS(2 * HoltWinters.SEASON), CROSTON(8);

		/** The shortest training series the method can be fitted on. */
		final int minimumTraining;

		Kind(int minimumTraining) {
			this.minimumTraining = minimumTraining;
		}

		Fit fit(double[] y, int h) {
			return switch (this) {
				case MOVING_AVERAGE -> movingAverage(y, h);
				case SES -> simpleExponentialSmoothing(y, h);
				case HOLT_WINTERS -> HoltWinters.fit(y, h);
				case CROSTON -> croston(y, h);
			};
		}
	}

	// ---- Moving average ----

	static final int[] WINDOWS = { 4, 8, 13 };

	/** The mean of the last w weeks, with w (4, 8 or 13) the window that predicted the training data best. */
	static Fit movingAverage(double[] y, int h) {
		int best = Math.min(WINDOWS[0], y.length);
		double bestError = Double.MAX_VALUE;
		for (int w : WINDOWS) {
			if (w >= y.length) {
				continue;
			}
			double sse = 0;
			int count = 0;
			for (int t = w; t < y.length; t++) {
				double e = y[t] - mean(y, t - w, t);
				sse += e * e;
				count++;
			}
			if (count > 0 && sse / count < bestError) {
				bestError = sse / count;
				best = w;
			}
		}
		double level = mean(y, y.length - best, y.length);
		return new Fit(flat(level, h), params("window", best));
	}

	// ---- Simple exponential smoothing ----

	/** level = α·y + (1 − α)·level; the forecast is the last level, flat. */
	static Fit simpleExponentialSmoothing(double[] y, int h) {
		double bestAlpha = 0.1;
		double bestError = Double.MAX_VALUE;
		double bestLevel = y[0];
		for (int i = 1; i <= 19; i++) {
			double alpha = i * 0.05;
			double level = y[0];
			double sse = 0;
			for (int t = 1; t < y.length; t++) {
				double e = y[t] - level;
				sse += e * e;
				level = alpha * y[t] + (1 - alpha) * level;
			}
			if (sse < bestError - 1e-12) {
				bestError = sse;
				bestAlpha = alpha;
				bestLevel = level;
			}
		}
		return new Fit(flat(bestLevel, h), params("alpha", round(bestAlpha)));
	}

	// ---- Croston (SBA) ----

	/**
	 * For items that sell in some weeks only. Smooths the size of the non-zero sales (z) and
	 * the gap between them (p) separately; the weekly rate is (1 − α/2)·z/p, the
	 * Syntetos–Boylan correction for Croston's bias.
	 */
	static Fit croston(double[] y, int h) {
		double bestAlpha = 0.1;
		double bestError = Double.MAX_VALUE;
		double bestRate = 0;
		for (double alpha : new double[] { 0.05, 0.1, 0.2, 0.3 }) {
			double z = -1;
			double p = 0;
			int sinceLast = 0;
			double sse = 0;
			for (double v : y) {
				sinceLast++;
				double rate = z < 0 ? 0 : (1 - alpha / 2) * z / p;
				sse += (v - rate) * (v - rate);
				if (v > 0) {
					if (z < 0) {
						z = v;
						p = sinceLast;
					}
					else {
						z = z + alpha * (v - z);
						p = p + alpha * (sinceLast - p);
					}
					sinceLast = 0;
				}
			}
			double rate = z < 0 ? 0 : (1 - alpha / 2) * z / p;
			if (sse < bestError - 1e-12) {
				bestError = sse;
				bestAlpha = alpha;
				bestRate = rate;
			}
		}
		return new Fit(flat(bestRate, h), params("alpha", bestAlpha));
	}

	// ---- Helpers ----

	static double mean(double[] y, int from, int to) {
		double sum = 0;
		for (int i = from; i < to; i++) {
			sum += y[i];
		}
		return to > from ? sum / (to - from) : 0;
	}

	static double[] flat(double level, int h) {
		double[] f = new double[h];
		java.util.Arrays.fill(f, Math.max(0, level));
		return f;
	}

	static Map<String, Object> params(Object... pairs) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			map.put((String) pairs[i], pairs[i + 1]);
		}
		return map;
	}

	static double round(double v) {
		return Math.round(v * 100) / 100.0;
	}

	/** Additive Holt-Winters with a 52-week season, for items with a yearly pattern. */
	static final class HoltWinters {

		static final int SEASON = 52;

		private static final double[] ALPHAS = { 0.05, 0.1, 0.2, 0.3, 0.5 };
		private static final double[] BETAS = { 0, 0.01, 0.05 };
		private static final double[] GAMMAS = { 0.05, 0.1, 0.2, 0.3 };

		private HoltWinters() {
		}

		/**
		 * Starts from the first two seasons (level from the first year's mean, trend from the
		 * change between the two years' means, seasonal terms from both years), then updates
		 * week by week:
		 * level = α(y − s) + (1 − α)(level + trend); trend = β(Δlevel) + (1 − β)trend;
		 * s = γ(y − level) + (1 − γ)s. The forecast k weeks ahead is level + k·trend + s.
		 */
		static Fit fit(double[] y, int h) {
			int m = SEASON;
			double mean1 = mean(y, 0, m);
			double mean2 = mean(y, m, 2 * m);
			double initialTrend = (mean2 - mean1) / m;
			// Each year's mean belongs to the middle of that year; take the trend out of the
			// seasonal terms, and start the level at the end of the first year.
			double middle = (m - 1) / 2.0;
			double[] initialSeason = new double[m];
			for (int i = 0; i < m; i++) {
				double offset = initialTrend * (i - middle);
				initialSeason[i] = ((y[i] - mean1 - offset) + (y[i + m] - mean2 - offset)) / 2;
			}
			double initialLevel = mean1 + initialTrend * middle;

			double bestError = Double.MAX_VALUE;
			double[] best = null;
			double[] bestForecast = null;
			for (double alpha : ALPHAS) {
				for (double beta : BETAS) {
					for (double gamma : GAMMAS) {
						double level = initialLevel;
						double trend = initialTrend;
						double[] season = initialSeason.clone();
						double sse = 0;
						for (int t = m; t < y.length; t++) {
							double s = season[t % m];
							double e = y[t] - (level + trend + s);
							sse += e * e;
							double newLevel = alpha * (y[t] - s) + (1 - alpha) * (level + trend);
							trend = beta * (newLevel - level) + (1 - beta) * trend;
							level = newLevel;
							season[t % m] = gamma * (y[t] - level) + (1 - gamma) * s;
						}
						if (sse < bestError - 1e-9) {
							bestError = sse;
							best = new double[] { alpha, beta, gamma };
							double[] f = new double[h];
							for (int k = 1; k <= h; k++) {
								f[k - 1] = Math.max(0, level + k * trend + season[(y.length - 1 + k) % m]);
							}
							bestForecast = f;
						}
					}
				}
			}
			return new Fit(bestForecast, params("alpha", best[0], "beta", best[1], "gamma", best[2], "season", m));
		}
	}
}
