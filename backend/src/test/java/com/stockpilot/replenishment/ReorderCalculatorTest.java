package com.stockpilot.replenishment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.math.BigDecimal;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.stockpilot.replenishment.ReorderCalculator.Input;
import com.stockpilot.replenishment.ReorderCalculator.Status;

class ReorderCalculatorTest {

	static double[] weekly(double value) {
		double[] f = new double[13];
		Arrays.fill(f, value);
		return f;
	}

	static Input input(double[] forecast, Double sigma, Integer lead, String onHand, String reserved, String min,
			String max, boolean excluded) {
		return new Input("case", 0, forecast, sigma, 0.95, 7, lead, "Riverbend", true, new BigDecimal("10"),
				new BigDecimal("5"), new BigDecimal("6.10"), new BigDecimal(onHand), BigDecimal.ZERO, BigDecimal.ZERO,
				new BigDecimal(reserved), min == null ? null : new BigDecimal(min), max == null ? null : new BigDecimal(max),
				excluded);
	}

	@Test
	void zComesFromTheServiceLevel() {
		assertThat(ReorderCalculator.inverseNormal(0.5)).isCloseTo(0, within(1e-9));
		assertThat(ReorderCalculator.inverseNormal(0.95)).isCloseTo(1.644854, within(1e-6));
		assertThat(ReorderCalculator.inverseNormal(0.99)).isCloseTo(2.326348, within(1e-6));
		assertThat(ReorderCalculator.inverseNormal(0.999)).isCloseTo(3.090232, within(1e-6));
	}

	@Test
	void theOrderMatchesTheSumWorkedOutByHand() {
		var r = ReorderCalculator.calculate(input(weekly(28), 7.0, 5, "19", "12", null, null, false));
		assertThat(r.status()).isEqualTo(Status.ORDER);
		assertThat(r.coverDays()).isEqualTo(12);
		assertThat(r.leadTimeDemand()).isEqualByComparingTo("48");
		// 1.644854 × 7 × √(12/7) = 15.0753
		assertThat(r.safetyStock()).isEqualByComparingTo("15.075");
		assertThat(r.reorderPoint()).isEqualByComparingTo("63.075");
		assertThat(r.position()).isEqualByComparingTo("7");
		assertThat(r.reviewDemand()).isEqualByComparingTo("28");
		// 63.075 + 28 − 7 = 84.075, up to whole cases, already a multiple of 5.
		assertThat(r.rawQuantity()).isEqualByComparingTo("85");
		assertThat(r.suggestedQuantity()).isEqualByComparingTo("85");
		assertThat(r.steps()).extracting(ReorderCalculator.Step::label)
			.containsExactly("Days to cover", "Forecast demand", "Safety stock", "Reorder point", "Position", "Order up to",
					"Supplier terms");
		assertThat(r.steps().get(2).detail()).contains("z 1.645 (95% service level)");
	}

	@Test
	void enoughStockMeansNoOrder() {
		var r = ReorderCalculator.calculate(input(weekly(28), 7.0, 5, "200", "0", null, null, false));
		assertThat(r.status()).isEqualTo(Status.ENOUGH);
		assertThat(r.suggestedQuantity()).isEqualByComparingTo("0");
	}

	@Test
	void ordersAreRaisedToTheMinimumAndRoundedToTheMultiple() {
		assertThat(ReorderCalculator.roundToTerms(new BigDecimal("3"), new BigDecimal("10"), new BigDecimal("5")))
			.isEqualByComparingTo("10");
		assertThat(ReorderCalculator.roundToTerms(new BigDecimal("11"), new BigDecimal("10"), new BigDecimal("5")))
			.isEqualByComparingTo("15");
		assertThat(ReorderCalculator.roundToTerms(new BigDecimal("101"), new BigDecimal("100"), new BigDecimal("25")))
			.isEqualByComparingTo("125");
		assertThat(ReorderCalculator.roundToTerms(new BigDecimal("2.4"), new BigDecimal("1"), new BigDecimal("0.5")))
			.isEqualByComparingTo("2.5");
	}

	@Test
	void demandIsSpreadOverEachWeeksDaysAndTheLastWeekRepeats() {
		double[] f = { 7, 14 };
		assertThat(ReorderCalculator.demandBetween(f, 0, 7)).isCloseTo(7, within(1e-9));
		assertThat(ReorderCalculator.demandBetween(f, 0, 10)).isCloseTo(13, within(1e-9));
		assertThat(ReorderCalculator.demandBetween(f, 14, 21)).isCloseTo(14, within(1e-9));
	}

	@Test
	void withoutAForecastAManualMinimumAndMaximumAreUsed() {
		var r = ReorderCalculator.calculate(input(null, null, 5, "4", "0", "10", "40", false));
		assertThat(r.status()).isEqualTo(Status.ORDER);
		assertThat(r.method()).isEqualTo(ReorderCalculator.Method.MIN_MAX);
		assertThat(r.suggestedQuantity()).isEqualByComparingTo("40");
		var none = ReorderCalculator.calculate(input(null, null, 5, "4", "0", null, null, false));
		assertThat(none.status()).isEqualTo(Status.NO_FORECAST);
		assertThat(none.note()).contains("Run a forecast");
	}

	@Test
	void missingSuppliersAndExcludedItemsSayWhy() {
		assertThat(ReorderCalculator.calculate(input(weekly(28), 7.0, null, "0", "0", null, null, false)).status())
			.isEqualTo(Status.NO_SUPPLIER);
		assertThat(ReorderCalculator.calculate(input(weekly(28), 7.0, 5, "0", "0", null, null, true)).status())
			.isEqualTo(Status.EXCLUDED);
	}

	@Test
	void weighedItemsAreOrderedToTheGram() {
		Input kg = new Input("kg", 3, weekly(70), 0.0, 0.95, 7, 7, "Harvest", false, new BigDecimal("0.5"),
				new BigDecimal("0.001"), null, new BigDecimal("1.2345"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
				null, null, false);
		var r = ReorderCalculator.calculate(kg);
		// 140 (two weeks) + 70 − 1.2345 = 208.7655 → 208.766
		assertThat(r.suggestedQuantity()).isEqualByComparingTo("208.766");
	}
}
