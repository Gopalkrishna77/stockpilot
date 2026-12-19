package com.stockpilot.analytics;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Works out, for every product in every warehouse, how long its stock will last and whether
 * that is too short (a stockout risk), too long (excess) or not moving at all (slow). The rules
 * are in docs/FORECASTING.md section 7. Everything is read-only and recomputed on request.
 */
@Service
class AnalyticsService {

	/** More cover than this is excess. */
	static final int EXCESS_DAYS = 90;
	/** No sale for this long makes an item slow. */
	static final int NO_SALE_DAYS = 56;
	/** More stock than this many weeks of recent sales makes an item slow. */
	static final int SLOW_WEEKS = 26;

	enum Risk {
		/** Nothing available, while it is still selling. */
		OUT,
		/** Runs out before an order placed today would arrive. */
		AT_RISK,
		/** Runs out before the order after next could arrive. */
		LOW,
		OK
	}

	/** Everything known about one product in one warehouse. */
	record Item(UUID productId, String sku, String name, String unit, String category, UUID warehouseId,
			String warehouseCode, BigDecimal onHand, BigDecimal reserved, BigDecimal averageCost, BigDecimal inTransit,
			BigDecimal onOrder, BigDecimal forecastWeekly, BigDecimal sold13Weeks, LocalDate lastSold,
			String supplierName, Integer leadTimeDays) {

		BigDecimal available() {
			return onHand.subtract(reserved);
		}

		BigDecimal value() {
			return onHand.signum() > 0 ? onHand.multiply(averageCost).setScale(2, RoundingMode.HALF_UP)
					: BigDecimal.ZERO.setScale(2);
		}

		/** Expected sales a week: the forecast when there is one, otherwise the last 13 weeks' average. */
		BigDecimal weeklyDemand() {
			if (forecastWeekly != null) {
				return forecastWeekly;
			}
			return sold13Weeks.signum() > 0 ? sold13Weeks.divide(BigDecimal.valueOf(13), 3, RoundingMode.HALF_UP)
					: BigDecimal.ZERO;
		}

		String demandSource() {
			return forecastWeekly != null ? "FORECAST" : sold13Weeks.signum() > 0 ? "RECENT_SALES" : "NONE";
		}

		/** Days the available stock lasts at the expected rate, or null when it isn't selling. */
		BigDecimal coverDays() {
			BigDecimal weekly = weeklyDemand();
			if (weekly.signum() <= 0) {
				return null;
			}
			return available().max(BigDecimal.ZERO).multiply(BigDecimal.valueOf(7)).divide(weekly, 1, RoundingMode.HALF_UP);
		}

		/** Days that available stock plus everything on its way would last. */
		BigDecimal coverDaysWithIncoming() {
			BigDecimal weekly = weeklyDemand();
			if (weekly.signum() <= 0) {
				return null;
			}
			return available().add(inTransit).add(onOrder).max(BigDecimal.ZERO).multiply(BigDecimal.valueOf(7))
				.divide(weekly, 1, RoundingMode.HALF_UP);
		}
	}

	record Classified(Item item, Risk risk, int leadTimeDays, boolean incomingCovers, BigDecimal excessQuantity,
			BigDecimal excessValue, String slowReason, BigDecimal weeksOfStock) {
	}

	private final JdbcClient jdbc;

	AnalyticsService(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	List<Classified> classify(UUID organizationId, UUID warehouseId) {
		int review = jdbc.sql("SELECT review_period_days FROM replenishment_settings WHERE organization_id = :org")
			.param("org", organizationId)
			.query(Integer.class)
			.optional()
			.orElse(7);
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		List<Classified> out = new ArrayList<>();
		for (Item item : items(organizationId, warehouseId)) {
			out.add(classify(item, review, today));
		}
		return out;
	}

	static Classified classify(Item item, int reviewDays, LocalDate today) {
		int lead = item.leadTimeDays() == null ? 7 : item.leadTimeDays();
		BigDecimal cover = item.coverDays();
		Risk risk = Risk.OK;
		if (cover != null) {
			if (item.available().signum() <= 0) {
				risk = Risk.OUT;
			} else if (cover.compareTo(BigDecimal.valueOf(lead)) < 0) {
				risk = Risk.AT_RISK;
			} else if (cover.compareTo(BigDecimal.valueOf(lead + reviewDays)) < 0) {
				risk = Risk.LOW;
			}
		}
		BigDecimal withIncoming = item.coverDaysWithIncoming();
		boolean incomingCovers = risk != Risk.OK && withIncoming != null
				&& withIncoming.compareTo(BigDecimal.valueOf(lead + reviewDays)) >= 0
				&& item.inTransit().add(item.onOrder()).signum() > 0;

		BigDecimal excessQuantity = BigDecimal.ZERO;
		BigDecimal excessValue = BigDecimal.ZERO.setScale(2);
		if (cover != null && cover.compareTo(BigDecimal.valueOf(EXCESS_DAYS)) > 0) {
			BigDecimal keep = item.weeklyDemand().multiply(BigDecimal.valueOf(EXCESS_DAYS))
				.divide(BigDecimal.valueOf(7), 3, RoundingMode.HALF_UP);
			excessQuantity = item.available().subtract(keep).setScale(3, RoundingMode.HALF_UP);
			excessValue = excessQuantity.multiply(item.averageCost()).setScale(2, RoundingMode.HALF_UP);
		}

		String slowReason = null;
		BigDecimal weeksOfStock = null;
		if (item.onHand().signum() > 0) {
			if (item.sold13Weeks().signum() > 0) {
				weeksOfStock = item.onHand().multiply(BigDecimal.valueOf(13)).divide(item.sold13Weeks(), 1, RoundingMode.HALF_UP);
			}
			if (item.lastSold() == null) {
				// No sales on record, and no forecast expecting any.
				slowReason = item.forecastWeekly() == null || item.forecastWeekly().signum() == 0 ? "NEVER_SOLD" : null;
			} else if (item.lastSold().isBefore(today.minusDays(NO_SALE_DAYS))) {
				slowReason = "NO_RECENT_SALES";
			} else if (weeksOfStock != null && weeksOfStock.compareTo(BigDecimal.valueOf(SLOW_WEEKS)) > 0) {
				slowReason = "SELLING_SLOWLY";
			}
		}
		return new Classified(item, risk, lead, incomingCovers, excessQuantity, excessValue, slowReason, weeksOfStock);
	}

	/** Most urgent first: out of stock, then the shortest cover. */
	static final Comparator<Classified> BY_URGENCY = Comparator.comparing((Classified c) -> c.risk().ordinal())
		.thenComparing(c -> c.item().coverDays() == null ? BigDecimal.valueOf(Long.MAX_VALUE) : c.item().coverDays())
		.thenComparing(c -> c.item().sku());

	/**
	 * Every active product in every active warehouse that has stock, sales, a forecast or goods
	 * on order there.
	 */
	List<Item> items(UUID organizationId, UUID warehouseId) {
		return jdbc.sql("""
				WITH latest AS (
				    SELECT id FROM forecast_run WHERE organization_id = :org AND status = 'DONE'
				    ORDER BY created_at DESC LIMIT 1
				), forecast AS (
				    SELECT s.product_id, s.warehouse_id, avg(v.quantity) AS weekly
				    FROM forecast_series s
				    JOIN LATERAL (SELECT quantity FROM forecast_value WHERE series_id = s.id ORDER BY week_start LIMIT 4) v ON true
				    WHERE s.run_id = (SELECT id FROM latest)
				    GROUP BY s.product_id, s.warehouse_id
				), sold AS (
				    SELECT product_id, warehouse_id,
				           coalesce(sum(quantity - returned) FILTER (WHERE sold_on > current_date - 91), 0) AS sold13,
				           max(sold_on) FILTER (WHERE quantity > returned) AS last_sold
				    FROM sales_transaction WHERE organization_id = :org GROUP BY product_id, warehouse_id
				), transit AS (
				    SELECT product_id, to_warehouse_id AS warehouse_id, sum(quantity) AS quantity FROM stock_transfer
				    WHERE organization_id = :org AND status = 'IN_TRANSIT' GROUP BY product_id, to_warehouse_id
				), ordered AS (
				    SELECT l.product_id, o.warehouse_id, sum(greatest(l.quantity - l.received_quantity, 0)) AS quantity
				    FROM purchase_order_line l JOIN purchase_order o ON o.id = l.purchase_order_id
				    WHERE o.organization_id = :org AND o.status IN ('DRAFT', 'APPROVED', 'SENT', 'PARTLY_RECEIVED')
				    GROUP BY l.product_id, o.warehouse_id
				), terms AS (
				    SELECT sp.product_id, s.name, coalesce(sp.lead_time_days, s.default_lead_time_days) AS lead
				    FROM supplier_product sp JOIN supplier s ON s.id = sp.supplier_id
				    WHERE sp.organization_id = :org AND sp.preferred AND s.archived_at IS NULL
				)
				SELECT p.id AS product_id, p.sku, p.name, p.unit, c.name AS category, w.id AS warehouse_id, w.code,
				       coalesce(b.on_hand, 0) AS on_hand, coalesce(b.reserved, 0) AS reserved,
				       coalesce(nullif(b.average_cost, 0), p.unit_cost, 0) AS cost,
				       coalesce(t.quantity, 0) AS in_transit, coalesce(o.quantity, 0) AS on_order,
				       f.weekly, coalesce(s.sold13, 0) AS sold13, s.last_sold, tr.name AS supplier, tr.lead
				FROM product p
				CROSS JOIN warehouse w
				LEFT JOIN product_category c ON c.id = p.category_id
				LEFT JOIN inventory_balance b ON b.product_id = p.id AND b.warehouse_id = w.id
				LEFT JOIN forecast f ON f.product_id = p.id AND f.warehouse_id = w.id
				LEFT JOIN sold s ON s.product_id = p.id AND s.warehouse_id = w.id
				LEFT JOIN transit t ON t.product_id = p.id AND t.warehouse_id = w.id
				LEFT JOIN ordered o ON o.product_id = p.id AND o.warehouse_id = w.id
				LEFT JOIN terms tr ON tr.product_id = p.id
				WHERE p.organization_id = :org AND w.organization_id = :org
				  AND p.archived_at IS NULL AND w.archived_at IS NULL
				  AND (CAST(:warehouse AS uuid) IS NULL OR w.id = :warehouse)
				  AND (coalesce(b.on_hand, 0) <> 0 OR f.weekly > 0 OR s.sold13 > 0 OR o.quantity > 0 OR t.quantity > 0)
				ORDER BY lower(p.sku), w.code
				""")
			.param("org", organizationId)
			.param("warehouse", warehouseId)
			.query((rs, n) -> new Item(rs.getObject("product_id", UUID.class), rs.getString("sku"), rs.getString("name"),
					rs.getString("unit"), rs.getString("category"), rs.getObject("warehouse_id", UUID.class),
					rs.getString("code"), rs.getBigDecimal("on_hand"), rs.getBigDecimal("reserved"),
					rs.getBigDecimal("cost"), rs.getBigDecimal("in_transit"), rs.getBigDecimal("on_order"),
					rs.getBigDecimal("weekly") == null ? null : rs.getBigDecimal("weekly").setScale(3, RoundingMode.HALF_UP),
					rs.getBigDecimal("sold13"), rs.getObject("last_sold", LocalDate.class), rs.getString("supplier"),
					(Integer) rs.getObject("lead")))
			.list();
	}
}
