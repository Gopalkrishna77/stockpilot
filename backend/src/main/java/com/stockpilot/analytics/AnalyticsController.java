package com.stockpilot.analytics;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.analytics.AnalyticsService.Classified;
import com.stockpilot.analytics.AnalyticsService.Risk;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.shared.ApiException;

/** Read-only figures about stock, risk, suppliers and forecasts. Everyone in the organisation can see them. */
@RestController
class AnalyticsController {

	record Amount(String label, BigDecimal value, long items) {
	}

	record RiskCounts(long out, long atRisk, long low, long coveredByIncoming) {
	}

	record Total(long items, BigDecimal value) {
	}

	record ReceiptCounts(long late, long nextSevenDays, long notSent, BigDecimal openValue) {
	}

	record AccuracySummary(UUID runId, Instant createdAt, BigDecimal medianWape, long series, long lowConfidence) {
	}

	record Overview(String currency, BigDecimal stockValue, long itemsInStock, List<Amount> byCategory,
			List<Amount> byWarehouse, RiskCounts risk, Total excess, Total slow, ReceiptCounts receipts,
			AccuracySummary accuracy, int excessDays, int noSaleDays, int slowWeeks) {
	}

	record RiskRow(UUID productId, String sku, String productName, String unit, String warehouseCode,
			BigDecimal available, BigDecimal inTransit, BigDecimal onOrder, BigDecimal weeklyDemand,
			String demandSource, BigDecimal coverDays, int leadTimeDays, String supplierName, String risk,
			boolean coveredByIncoming) {
	}

	record ExcessRow(UUID productId, String sku, String productName, String unit, String category,
			String warehouseCode, BigDecimal available, BigDecimal weeklyDemand, BigDecimal coverDays,
			BigDecimal excessQuantity, BigDecimal averageCost, BigDecimal excessValue) {
	}

	record SlowRow(UUID productId, String sku, String productName, String unit, String category, String warehouseCode,
			BigDecimal onHand, BigDecimal value, BigDecimal soldLast13Weeks, LocalDate lastSold, BigDecimal weeksOfStock,
			String reason) {
	}

	record ReceiptRow(UUID orderId, String number, String supplierName, String warehouseCode, String status,
			LocalDate expectedOn, boolean late, long openLines, BigDecimal openValue, String currency) {
	}

	record CategoryAccuracy(String category, long series, BigDecimal medianWape, long lowConfidence) {
	}

	record WorstSeries(UUID seriesId, String sku, String productName, String warehouseCode, String method,
			BigDecimal wape, BigDecimal bias, boolean lowConfidence) {
	}

	record Realised(UUID runId, Instant createdAt, long weeks, BigDecimal backtestWape, BigDecimal actualWape) {
	}

	record Accuracy(AccuracySummary summary, List<CategoryAccuracy> categories, Map<String, Long> methods,
			List<WorstSeries> leastAccurate, List<Realised> realised) {
	}

	private final AnalyticsService analytics;
	private final JdbcClient jdbc;

	AnalyticsController(AnalyticsService analytics, JdbcClient jdbc) {
		this.analytics = analytics;
		this.jdbc = jdbc;
	}

	@GetMapping("/api/v1/analytics/overview")
	@Transactional(readOnly = true)
	Overview overview(CurrentMember member, @RequestParam(required = false) UUID warehouse) {
		checkWarehouse(member, warehouse);
		List<Classified> all = analytics.classify(member.organizationId(), warehouse);
		BigDecimal stockValue = sum(all.stream().map(c -> c.item().value()).toList());
		Map<String, BigDecimal> categories = new LinkedHashMap<>();
		Map<String, Long> categoryItems = new LinkedHashMap<>();
		Map<String, BigDecimal> warehouses = new LinkedHashMap<>();
		Map<String, Long> warehouseItems = new LinkedHashMap<>();
		for (Classified c : all) {
			if (c.item().onHand().signum() <= 0) {
				continue;
			}
			String category = c.item().category() == null ? "No category" : c.item().category();
			categories.merge(category, c.item().value(), BigDecimal::add);
			categoryItems.merge(category, 1L, Long::sum);
			warehouses.merge(c.item().warehouseCode(), c.item().value(), BigDecimal::add);
			warehouseItems.merge(c.item().warehouseCode(), 1L, Long::sum);
		}
		List<Amount> byCategory = categories.entrySet().stream()
			.map(e -> new Amount(e.getKey(), e.getValue(), categoryItems.get(e.getKey())))
			.sorted(Comparator.comparing(Amount::value).reversed())
			.toList();
		List<Amount> byWarehouse = warehouses.entrySet().stream()
			.map(e -> new Amount(e.getKey(), e.getValue(), warehouseItems.get(e.getKey())))
			.sorted(Comparator.comparing(Amount::label))
			.toList();
		RiskCounts risk = new RiskCounts(count(all, Risk.OUT), count(all, Risk.AT_RISK), count(all, Risk.LOW),
				all.stream().filter(Classified::incomingCovers).count());
		List<Classified> excess = all.stream().filter(c -> c.excessValue().signum() > 0).toList();
		List<Classified> slow = all.stream().filter(c -> c.slowReason() != null).toList();

		Map<String, Object> r = jdbc.sql("""
				SELECT count(*) FILTER (WHERE o.status IN ('SENT', 'PARTLY_RECEIVED') AND o.expected_on < current_date) AS late,
				       count(*) FILTER (WHERE o.status IN ('SENT', 'PARTLY_RECEIVED') AND o.expected_on >= current_date
				                          AND o.expected_on <= current_date + 7) AS soon,
				       count(*) FILTER (WHERE o.status = 'APPROVED') AS not_sent,
				       coalesce(sum((SELECT sum(greatest(l.quantity - l.received_quantity, 0) * l.unit_price)
				                     FROM purchase_order_line l WHERE l.purchase_order_id = o.id)), 0) AS open_value
				FROM purchase_order o
				WHERE o.organization_id = :org AND o.status IN ('APPROVED', 'SENT', 'PARTLY_RECEIVED')
				  AND (CAST(:warehouse AS uuid) IS NULL OR o.warehouse_id = :warehouse)
				""").param("org", member.organizationId()).param("warehouse", warehouse).query().singleRow();
		ReceiptCounts receipts = new ReceiptCounts((Long) r.get("late"), (Long) r.get("soon"), (Long) r.get("not_sent"),
				((BigDecimal) r.get("open_value")).setScale(2, RoundingMode.HALF_UP));
		return new Overview(currency(member), stockValue,
				all.stream().filter(c -> c.item().onHand().signum() > 0).count(), byCategory, byWarehouse, risk,
				new Total(excess.size(), sum(excess.stream().map(Classified::excessValue).toList())),
				new Total(slow.size(), sum(slow.stream().map(c -> c.item().value()).toList())), receipts,
				accuracySummary(member), AnalyticsService.EXCESS_DAYS, AnalyticsService.NO_SALE_DAYS,
				AnalyticsService.SLOW_WEEKS);
	}

	/** Items that will run short, most urgent first. */
	@GetMapping("/api/v1/analytics/stock-risk")
	List<RiskRow> stockRisk(CurrentMember member, @RequestParam(required = false) UUID warehouse) {
		checkWarehouse(member, warehouse);
		return riskRows(analytics.classify(member.organizationId(), warehouse));
	}

	@GetMapping("/api/v1/analytics/excess")
	List<ExcessRow> excess(CurrentMember member, @RequestParam(required = false) UUID warehouse) {
		checkWarehouse(member, warehouse);
		return excessRows(analytics.classify(member.organizationId(), warehouse));
	}

	@GetMapping("/api/v1/analytics/slow-movers")
	List<SlowRow> slowMovers(CurrentMember member, @RequestParam(required = false) UUID warehouse) {
		checkWarehouse(member, warehouse);
		return slowRows(analytics.classify(member.organizationId(), warehouse));
	}

	/** Open orders still to arrive: late ones first, then by expected date; approved but unsent last. */
	@GetMapping("/api/v1/analytics/upcoming-receipts")
	List<ReceiptRow> upcomingReceipts(CurrentMember member, @RequestParam(required = false) UUID warehouse) {
		checkWarehouse(member, warehouse);
		return receiptRows(member, warehouse);
	}

	@GetMapping("/api/v1/analytics/accuracy")
	@Transactional(readOnly = true)
	Accuracy accuracy(CurrentMember member) {
		AccuracySummary summary = accuracySummary(member);
		if (summary == null) {
			return new Accuracy(null, List.of(), Map.of(), List.of(), List.of());
		}
		List<CategoryAccuracy> categories = jdbc.sql("""
				SELECT coalesce(c.name, 'No category') AS category, count(*) AS series,
				       percentile_cont(0.5) WITHIN GROUP (ORDER BY s.wape) AS median,
				       count(*) FILTER (WHERE s.low_confidence) AS low
				FROM forecast_series s JOIN product p ON p.id = s.product_id
				LEFT JOIN product_category c ON c.id = p.category_id
				WHERE s.run_id = :run AND s.wape IS NOT NULL
				GROUP BY 1 ORDER BY median DESC, category
				""")
			.param("run", summary.runId())
			.query((rs, n) -> new CategoryAccuracy(rs.getString("category"), rs.getLong("series"),
					BigDecimal.valueOf(rs.getDouble("median")).setScale(4, RoundingMode.HALF_UP), rs.getLong("low")))
			.list();
		Map<String, Long> methods = new LinkedHashMap<>();
		jdbc.sql("SELECT method, count(*) FROM forecast_series WHERE run_id = :run GROUP BY method ORDER BY count(*) DESC, method")
			.param("run", summary.runId())
			.query((rs, n) -> methods.put(rs.getString(1), rs.getLong(2)))
			.list();
		List<WorstSeries> worst = jdbc.sql("""
				SELECT s.id, p.sku, p.name, w.code, s.method, s.wape, s.bias, s.low_confidence
				FROM forecast_series s JOIN product p ON p.id = s.product_id JOIN warehouse w ON w.id = s.warehouse_id
				WHERE s.run_id = :run AND s.wape IS NOT NULL ORDER BY s.wape DESC, p.sku LIMIT 10
				""")
			.param("run", summary.runId())
			.query((rs, n) -> new WorstSeries(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
					rs.getString(4), rs.getString(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBoolean(8)))
			.list();
		// Earlier forecasts against the sales that have come in since: the real test of a forecast.
		List<Realised> realised = jdbc.sql("""
				WITH last_sale AS (SELECT max(sold_on) AS day FROM sales_transaction WHERE organization_id = :org)
				SELECT r.id, r.created_at, count(DISTINCT v.week_start) AS weeks,
				       (SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY s2.wape) FROM forecast_series s2
				        WHERE s2.run_id = r.id AND s2.wape IS NOT NULL) AS backtest,
				       sum(abs(v.quantity - coalesce(a.quantity, 0))) / nullif(sum(coalesce(a.quantity, 0)), 0) AS actual
				FROM forecast_run r
				JOIN forecast_series s ON s.run_id = r.id
				JOIN forecast_value v ON v.series_id = s.id
				LEFT JOIN LATERAL (
				    SELECT sum(t.quantity - t.returned) AS quantity FROM sales_transaction t
				    WHERE t.organization_id = :org AND t.product_id = s.product_id AND t.warehouse_id = s.warehouse_id
				      AND t.sold_on >= v.week_start AND t.sold_on < v.week_start + 7
				) a ON true
				WHERE r.organization_id = :org AND r.status = 'DONE' AND v.week_start + 6 <= (SELECT day FROM last_sale)
				GROUP BY r.id, r.created_at ORDER BY r.created_at DESC LIMIT 6
				""")
			.param("org", member.organizationId())
			.query((rs, n) -> new Realised(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(), rs.getLong(3),
					rs.getObject(4) == null ? null : BigDecimal.valueOf(rs.getDouble(4)).setScale(4, RoundingMode.HALF_UP),
					rs.getBigDecimal(5) == null ? null : rs.getBigDecimal(5).setScale(4, RoundingMode.HALF_UP)))
			.list();
		return new Accuracy(summary, categories, methods, worst, realised);
	}

	// ---- Shared with the exports ----

	static List<RiskRow> riskRows(List<Classified> all) {
		return all.stream()
			.filter(c -> c.risk() != Risk.OK)
			.sorted(AnalyticsService.BY_URGENCY)
			.map(c -> new RiskRow(c.item().productId(), c.item().sku(), c.item().name(), c.item().unit(),
					c.item().warehouseCode(), c.item().available(), c.item().inTransit(), c.item().onOrder(),
					c.item().weeklyDemand(), c.item().demandSource(), c.item().coverDays(), c.leadTimeDays(),
					c.item().supplierName(), c.risk().name(), c.incomingCovers()))
			.toList();
	}

	static List<ExcessRow> excessRows(List<Classified> all) {
		return all.stream()
			.filter(c -> c.excessValue().signum() > 0)
			.sorted(Comparator.comparing(Classified::excessValue).reversed())
			.map(c -> new ExcessRow(c.item().productId(), c.item().sku(), c.item().name(), c.item().unit(),
					c.item().category(), c.item().warehouseCode(), c.item().available(), c.item().weeklyDemand(),
					c.item().coverDays(), c.excessQuantity(), c.item().averageCost(), c.excessValue()))
			.toList();
	}

	static List<SlowRow> slowRows(List<Classified> all) {
		return all.stream()
			.filter(c -> c.slowReason() != null)
			.sorted(Comparator.comparing((Classified c) -> c.item().value()).reversed())
			.map(c -> new SlowRow(c.item().productId(), c.item().sku(), c.item().name(), c.item().unit(),
					c.item().category(), c.item().warehouseCode(), c.item().onHand(), c.item().value(),
					c.item().sold13Weeks(), c.item().lastSold(), c.weeksOfStock(), c.slowReason()))
			.toList();
	}

	List<ReceiptRow> receiptRows(CurrentMember member, UUID warehouse) {
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		return jdbc.sql("""
				SELECT o.id, o.number, s.name, w.code, o.status, o.expected_on, o.currency,
				       count(l.id) FILTER (WHERE l.quantity > l.received_quantity) AS open_lines,
				       coalesce(sum(greatest(l.quantity - l.received_quantity, 0) * l.unit_price), 0) AS open_value
				FROM purchase_order o
				JOIN supplier s ON s.id = o.supplier_id
				JOIN warehouse w ON w.id = o.warehouse_id
				JOIN purchase_order_line l ON l.purchase_order_id = o.id
				WHERE o.organization_id = :org AND o.status IN ('APPROVED', 'SENT', 'PARTLY_RECEIVED')
				  AND (CAST(:warehouse AS uuid) IS NULL OR o.warehouse_id = :warehouse)
				GROUP BY o.id, o.number, s.name, w.code, o.status, o.expected_on, o.currency
				ORDER BY o.expected_on NULLS LAST, o.number
				""")
			.param("org", member.organizationId())
			.param("warehouse", warehouse)
			.query((rs, n) -> {
				LocalDate expected = rs.getObject("expected_on", LocalDate.class);
				return new ReceiptRow(rs.getObject("id", UUID.class), rs.getString("number"), rs.getString("name"),
						rs.getString("code"), rs.getString("status"), expected, expected != null && expected.isBefore(today),
						rs.getLong("open_lines"), rs.getBigDecimal("open_value").setScale(2, RoundingMode.HALF_UP),
						rs.getString("currency"));
			})
			.list();
	}

	void checkWarehouse(CurrentMember member, UUID warehouse) {
		if (warehouse != null && !jdbc.sql("SELECT count(*) > 0 FROM warehouse WHERE id = :id AND organization_id = :org")
			.param("id", warehouse)
			.param("org", member.organizationId())
			.query(Boolean.class)
			.single()) {
			throw ApiException.notFound("Warehouse");
		}
	}

	String currency(CurrentMember member) {
		return jdbc.sql("SELECT default_currency FROM organization WHERE id = :org")
			.param("org", member.organizationId())
			.query(String.class)
			.single();
	}

	private AccuracySummary accuracySummary(CurrentMember member) {
		return jdbc.sql("""
				SELECT r.id, r.created_at,
				       (SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY s.wape) FROM forecast_series s
				        WHERE s.run_id = r.id AND s.wape IS NOT NULL) AS median,
				       (SELECT count(*) FROM forecast_series s WHERE s.run_id = r.id) AS series,
				       (SELECT count(*) FROM forecast_series s WHERE s.run_id = r.id AND s.low_confidence) AS low
				FROM forecast_run r WHERE r.organization_id = :org AND r.status = 'DONE'
				ORDER BY r.created_at DESC LIMIT 1
				""")
			.param("org", member.organizationId())
			.query((rs, n) -> new AccuracySummary(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(),
					rs.getObject(3) == null ? null : BigDecimal.valueOf(rs.getDouble(3)).setScale(4, RoundingMode.HALF_UP),
					rs.getLong(4), rs.getLong(5)))
			.optional()
			.orElse(null);
	}

	private static long count(List<Classified> all, Risk risk) {
		return all.stream().filter(c -> c.risk() == risk).count();
	}

	private static BigDecimal sum(List<BigDecimal> values) {
		return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
	}
}
