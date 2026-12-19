package com.stockpilot.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.stockpilot.analytics.AnalyticsService.Item;
import com.stockpilot.analytics.AnalyticsService.Risk;

/** The stock risk, excess and slow-mover rules, one boundary at a time. */
class AnalyticsRulesTest {

	static final LocalDate TODAY = LocalDate.of(2026, 12, 19);

	static Item item(String onHand, String forecastWeekly, String sold13, LocalDate lastSold, Integer lead) {
		return new Item(UUID.randomUUID(), "SKU-1", "Thing", "EACH", null, UUID.randomUUID(), "NORTH",
				new BigDecimal(onHand), BigDecimal.ZERO, new BigDecimal("2"), BigDecimal.ZERO, BigDecimal.ZERO,
				forecastWeekly == null ? null : new BigDecimal(forecastWeekly), new BigDecimal(sold13), lastSold, "Supplier",
				lead);
	}

	@Test
	void coverIsComparedWithTheLeadTimeThenWithLeadTimePlusReview() {
		// 7 a week is 1 a day.
		assertThat(AnalyticsService.classify(item("0", "7", "0", TODAY, 5), 7, TODAY).risk()).isEqualTo(Risk.OUT);
		assertThat(AnalyticsService.classify(item("4", "7", "0", TODAY, 5), 7, TODAY).risk()).isEqualTo(Risk.AT_RISK);
		assertThat(AnalyticsService.classify(item("5", "7", "0", TODAY, 5), 7, TODAY).risk()).isEqualTo(Risk.LOW);
		assertThat(AnalyticsService.classify(item("11", "7", "0", TODAY, 5), 7, TODAY).risk()).isEqualTo(Risk.LOW);
		assertThat(AnalyticsService.classify(item("12", "7", "0", TODAY, 5), 7, TODAY).risk()).isEqualTo(Risk.OK);
		// Not selling at all is never a stockout risk.
		assertThat(AnalyticsService.classify(item("0", null, "0", null, 5), 7, TODAY).risk()).isEqualTo(Risk.OK);
		// Without a supplier, a week is assumed.
		assertThat(AnalyticsService.classify(item("6", "7", "0", TODAY, null), 7, TODAY).risk()).isEqualTo(Risk.AT_RISK);
	}

	@Test
	void withoutAForecastRecentSalesSetTheRate() {
		// 91 sold in 13 weeks is 7 a week.
		var c = AnalyticsService.classify(item("3", null, "91", TODAY, 5), 7, TODAY);
		assertThat(c.item().demandSource()).isEqualTo("RECENT_SALES");
		assertThat(c.item().coverDays()).isEqualByComparingTo("3.0");
		assertThat(c.risk()).isEqualTo(Risk.AT_RISK);
	}

	@Test
	void stockBeyondNinetyDaysIsExcess() {
		var exactly = AnalyticsService.classify(item("90", "7", "91", TODAY, 5), 7, TODAY);
		assertThat(exactly.excessQuantity()).isEqualByComparingTo("0");
		var over = AnalyticsService.classify(item("100", "7", "91", TODAY, 5), 7, TODAY);
		assertThat(over.excessQuantity()).isEqualByComparingTo("10");
		assertThat(over.excessValue()).isEqualByComparingTo("20.00");
	}

	@Test
	void slowMoversHaveNoRecentSaleOrMoreThanHalfAYearOfStock() {
		assertThat(AnalyticsService.classify(item("5", null, "0", null, 5), 7, TODAY).slowReason()).isEqualTo("NEVER_SOLD");
		assertThat(AnalyticsService.classify(item("5", null, "0", TODAY.minusDays(57), 5), 7, TODAY).slowReason())
			.isEqualTo("NO_RECENT_SALES");
		assertThat(AnalyticsService.classify(item("5", null, "1", TODAY.minusDays(56), 5), 7, TODAY).slowReason())
			.isEqualTo("SELLING_SLOWLY");
		// 13 sold in 13 weeks: 26 weeks of stock is the limit, 27 is over it.
		assertThat(AnalyticsService.classify(item("26", null, "13", TODAY, 5), 7, TODAY).slowReason()).isNull();
		var slow = AnalyticsService.classify(item("27", null, "13", TODAY, 5), 7, TODAY);
		assertThat(slow.slowReason()).isEqualTo("SELLING_SLOWLY");
		assertThat(slow.weeksOfStock()).isEqualByComparingTo("27.0");
		// Nothing on hand is never slow.
		assertThat(AnalyticsService.classify(item("0", null, "0", null, 5), 7, TODAY).slowReason()).isNull();
	}
}
