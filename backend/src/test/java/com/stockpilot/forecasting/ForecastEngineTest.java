package com.stockpilot.forecasting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.stockpilot.forecasting.Methods.Kind;

class ForecastEngineTest {

	static double[] repeat(double value, int n) {
		double[] y = new double[n];
		Arrays.fill(y, value);
		return y;
	}

	/** 100 + 30·sin(2πt/52) plus a gentle upward trend: a clean yearly pattern. */
	static double[] seasonal(int n) {
		double[] y = new double[n];
		for (int t = 0; t < n; t++) {
			y[t] = 100 + 0.2 * t + 30 * Math.sin(2 * Math.PI * t / 52);
		}
		return y;
	}

	@Test
	void theMeasuresMatchFiguresWorkedOutByHand() {
		ForecastEngine.Errors errors = new ForecastEngine.Errors();
		errors.add(10, 8);
		errors.add(12, 12);
		errors.add(8, 10);
		ForecastEngine.Metrics m = errors.metrics(1);
		assertThat(m.mae()).isCloseTo(4.0 / 3, within(1e-9));
		assertThat(m.rmse()).isCloseTo(Math.sqrt(8.0 / 3), within(1e-9));
		assertThat(m.wape()).isCloseTo(4.0 / 30, within(1e-9));
		assertThat(m.bias()).isCloseTo(0.0, within(1e-9));

		ForecastEngine.Errors nothingSold = new ForecastEngine.Errors();
		nothingSold.add(3, 0);
		assertThat(nothingSold.metrics(1).wape()).isNull();
		assertThat(nothingSold.metrics(1).bias()).isNull();
	}

	@Test
	void eachMethodFitsTheObviousCases() {
		assertThat(Methods.movingAverage(repeat(10, 20), 3).forecast()).containsExactly(10, 10, 10);
		assertThat(Methods.simpleExponentialSmoothing(repeat(7, 30), 2).forecast()[0]).isCloseTo(7, within(1e-9));
		// A step up: the moving average catches up within its window.
		double[] step = new double[30];
		Arrays.fill(step, 15, 30, 20);
		Arrays.fill(step, 0, 15, 10);
		assertThat(Methods.movingAverage(step, 1).forecast()[0]).isEqualTo(20);
		// Croston: 12 sold every 4th week is 3 a week; SBA trims that by α/2.
		double[] lumpy = new double[40];
		for (int t = 3; t < 40; t += 4) {
			lumpy[t] = 12;
		}
		Methods.Fit croston = Methods.croston(lumpy, 1);
		double alpha = (double) croston.parameters().get("alpha");
		assertThat(croston.forecast()[0]).isCloseTo((1 - alpha / 2) * 3, within(0.01));
	}

	@Test
	void holtWintersLearnsAYearlyPatternAndAutoPicksIt() {
		double[] y = seasonal(156);
		ForecastEngine.Result r = ForecastEngine.forecast(y, 13, null);
		assertThat(r.method()).isEqualTo(Kind.HOLT_WINTERS);
		assertThat(r.metrics().wape()).isLessThan(0.03);
		double truth = 100 + 0.2 * 156 + 30 * Math.sin(2 * Math.PI * 156 / 52);
		assertThat(r.forecast()[0]).isCloseTo(truth, within(truth * 0.05));
		assertThat(r.lowConfidence()).isFalse();
		assertThat(r.candidates()).extracting(ForecastEngine.Candidate::method)
			.containsExactly("MOVING_AVERAGE", "SES", "HOLT_WINTERS", "CROSTON");
	}

	@Test
	void holtWintersNeedsTwoYearsBeforeEveryTestWeek() {
		ForecastEngine.Result r = ForecastEngine.forecast(seasonal(110), 8, null);
		assertThat(r.method()).isNotEqualTo(Kind.HOLT_WINTERS);
		assertThat(r.candidates().stream().filter(c -> c.method().equals("HOLT_WINTERS")).findFirst().orElseThrow()
			.reason()).contains("two full years");
	}

	@Test
	void intermittentItemsAreForecastWithCroston() {
		double[] lumpy = new double[60];
		for (int t = 2; t < 60; t += 5) {
			lumpy[t] = 10;
		}
		ForecastEngine.Result r = ForecastEngine.forecast(lumpy, 4, null);
		assertThat(r.candidates().stream().filter(c -> c.method().equals("CROSTON")).findFirst().orElseThrow().applies())
			.isTrue();
		assertThat(r.candidates().stream().filter(c -> c.method().equals("HOLT_WINTERS")).findFirst().orElseThrow()
			.applies()).isFalse();
		assertThat(r.zeroWeeks()).isEqualTo(48);
	}

	@Test
	void theBacktestNeverSeesTheWeeksItForecasts() {
		double[] y = seasonal(140);
		double[] changed = y.clone();
		int lastOrigin = y.length - 8;
		for (int t = lastOrigin; t < y.length; t++) {
			changed[t] = y[t] * 10;
		}
		for (Kind kind : new Kind[] { Kind.MOVING_AVERAGE, Kind.SES, Kind.HOLT_WINTERS }) {
			var before = ForecastEngine.backtest(kind, y, 8).points();
			var after = ForecastEngine.backtest(kind, changed, 8).points();
			for (int k = 0; k < before.size(); k++) {
				assertThat(after.get(k).forecast()).as(kind + " forecast").isEqualTo(before.get(k).forecast());
				assertThat(after.get(k).actual()).as(kind + " actual").isNotEqualTo(before.get(k).actual());
			}
		}
	}

	@Test
	void shortOrEmptyHistoryIsHandledAndSaidPlainly() {
		ForecastEngine.Result five = ForecastEngine.forecast(new double[] { 3, 5, 4, 6, 2 }, 4, null);
		assertThat(five.method()).isEqualTo(Kind.MOVING_AVERAGE);
		assertThat(five.lowConfidence()).isTrue();
		assertThat(five.forecast()[0]).isEqualTo(4);
		assertThat(five.metrics()).isNull();
		assertThat(five.note()).contains("too few to measure accuracy");

		ForecastEngine.Result none = ForecastEngine.forecast(new double[0], 4, null);
		assertThat(none.method()).isNull();
		assertThat(none.note()).isEqualTo("No sales history yet.");

		ForecastEngine.Result zeros = ForecastEngine.forecast(repeat(0, 30), 4, null);
		assertThat(zeros.method()).isNull();
	}

	@Test
	void theRangeWidensWithPastErrorsAndNeverGoesBelowZero() {
		double[] noisy = new double[80];
		for (int t = 0; t < 80; t++) {
			noisy[t] = t % 2 == 0 ? 2 : 18;
		}
		ForecastEngine.Result r = ForecastEngine.forecast(noisy, 4, Kind.MOVING_AVERAGE);
		assertThat(r.low()[0]).isGreaterThanOrEqualTo(0);
		assertThat(r.high()[0] - r.forecast()[0]).isCloseTo(ForecastEngine.Z_80 * r.metrics().rmse(), within(1e-9));
	}
}
