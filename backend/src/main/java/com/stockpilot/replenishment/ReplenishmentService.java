package com.stockpilot.replenishment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.shared.ApiException;

import tools.jackson.databind.json.JsonMapper;

/**
 * Turns the latest forecast, current stock and supplier terms into order suggestions, and
 * records what people decide about them.
 */
@Service
public class ReplenishmentService {

	record Settings(BigDecimal serviceLevel, int reviewPeriodDays) {
	}

	record Policy(BigDecimal serviceLevel, Integer reviewPeriodDays, BigDecimal minQuantity, BigDecimal maxQuantity,
			boolean excluded) {
	}

	private record Terms(UUID supplierId, String supplierName, int leadTimeDays, boolean leadTimeIsDefault,
			BigDecimal minOrderQty, BigDecimal orderMultiple, BigDecimal unitPrice) {
	}

	private record Forecast(double[] weekly, Double sigma) {
	}

	private final JdbcClient jdbc;
	private final NamedParameterJdbcTemplate batch;
	private final AuditLog audit;
	private final JsonMapper json;

	ReplenishmentService(JdbcClient jdbc, NamedParameterJdbcTemplate batch, AuditLog audit, JsonMapper json) {
		this.jdbc = jdbc;
		this.batch = batch;
		this.audit = audit;
		this.json = json;
	}

	// ---- Settings and rules ----

	Settings settings(UUID organizationId) {
		return jdbc.sql("SELECT service_level, review_period_days FROM replenishment_settings WHERE organization_id = :org")
			.param("org", organizationId)
			.query((rs, n) -> new Settings(rs.getBigDecimal(1), rs.getInt(2)))
			.optional()
			.orElse(new Settings(new BigDecimal("0.9500"), 7));
	}

	@Transactional
	Settings saveSettings(CurrentMember member, BigDecimal serviceLevel, int reviewPeriodDays) {
		member.require(Permission.EDIT_REPLENISHMENT_POLICIES);
		jdbc.sql("""
				INSERT INTO replenishment_settings (organization_id, service_level, review_period_days, updated_at)
				VALUES (:org, :level, :review, now())
				ON CONFLICT (organization_id) DO UPDATE SET service_level = :level, review_period_days = :review, updated_at = now()
				""")
			.param("org", member.organizationId())
			.param("level", serviceLevel)
			.param("review", reviewPeriodDays)
			.update();
		audit.record(member.organizationId(), member.userId(), "replenishment.settings_changed", "organization",
				member.organizationId(), Map.of("serviceLevel", serviceLevel.toPlainString(), "reviewPeriodDays", reviewPeriodDays));
		return settings(member.organizationId());
	}

	@Transactional
	void savePolicy(CurrentMember member, UUID productId, UUID warehouseId, Policy p) {
		member.require(Permission.EDIT_REPLENISHMENT_POLICIES);
		String sku = sku(member, productId);
		String code = warehouseCode(member, warehouseId);
		if (p.minQuantity() != null && p.maxQuantity() != null && p.maxQuantity().compareTo(p.minQuantity()) < 0) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "max_below_min", "maxQuantity",
					"The maximum can't be below the minimum.");
		}
		if ((p.minQuantity() == null) != (p.maxQuantity() == null)) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "min_max_pair", p.minQuantity() == null ? "minQuantity" : "maxQuantity",
					"Give both a minimum and a maximum, or neither.");
		}
		jdbc.sql("""
				INSERT INTO replenishment_policy (organization_id, product_id, warehouse_id, service_level, review_period_days,
				    min_quantity, max_quantity, excluded, updated_by, updated_at)
				VALUES (:org, :product, :warehouse, :level, :review, :min, :max, :excluded, :user, now())
				ON CONFLICT (product_id, warehouse_id) DO UPDATE SET service_level = :level, review_period_days = :review,
				    min_quantity = :min, max_quantity = :max, excluded = :excluded, updated_by = :user, updated_at = now()
				""")
			.param("org", member.organizationId())
			.param("product", productId)
			.param("warehouse", warehouseId)
			.param("level", p.serviceLevel())
			.param("review", p.reviewPeriodDays())
			.param("min", p.minQuantity())
			.param("max", p.maxQuantity())
			.param("excluded", p.excluded())
			.param("user", member.userId())
			.update();
		audit.record(member.organizationId(), member.userId(), "replenishment.policy_changed", "product", productId,
				Map.of("sku", sku, "warehouse", code, "excluded", p.excluded()));
	}

	@Transactional
	void removePolicy(CurrentMember member, UUID productId, UUID warehouseId) {
		member.require(Permission.EDIT_REPLENISHMENT_POLICIES);
		String sku = sku(member, productId);
		String code = warehouseCode(member, warehouseId);
		int removed = jdbc.sql("""
				DELETE FROM replenishment_policy WHERE organization_id = :org AND product_id = :product AND warehouse_id = :warehouse
				""").param("org", member.organizationId()).param("product", productId).param("warehouse", warehouseId).update();
		if (removed > 0) {
			audit.record(member.organizationId(), member.userId(), "replenishment.policy_removed", "product", productId,
					Map.of("sku", sku, "warehouse", code));
		}
	}

	// ---- Calculating ----

	/** Works out a suggestion for every active product and warehouse that has stock, a forecast or a rule. */
	@Transactional
	UUID calculate(CurrentMember member) {
		if (!member.can(Permission.EDIT_REPLENISHMENT_POLICIES) && !member.can(Permission.OVERRIDE_RECOMMENDATIONS)) {
			throw ApiException.forbidden();
		}
		return calculateFor(member.organizationId(), member.userId());
	}

	/**
	 * For the demo: the first suggestions, once its first forecast is done. Always in a fresh
	 * transaction, because it can be called straight after another one commits.
	 */
	@Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
	public void calculateForDemo(UUID organizationId, UUID userId) {
		boolean none = jdbc.sql("SELECT NOT EXISTS (SELECT 1 FROM replenishment_run WHERE organization_id = :org)")
			.param("org", organizationId)
			.query(Boolean.class)
			.single();
		if (none) {
			calculateFor(organizationId, userId);
		}
	}

	private UUID calculateFor(UUID org, UUID userId) {
		UUID forecastRun = jdbc.sql("""
				SELECT id FROM forecast_run WHERE organization_id = :org AND status = 'DONE' ORDER BY created_at DESC LIMIT 1
				""").param("org", org).query(UUID.class).optional().orElse(null);
		Settings defaults = settings(org);

		Map<String, Forecast> forecasts = new HashMap<>();
		if (forecastRun != null) {
			Map<UUID, List<Double>> values = new HashMap<>();
			jdbc.sql("""
					SELECT v.series_id, v.quantity FROM forecast_value v JOIN forecast_series s ON s.id = v.series_id
					WHERE s.run_id = :run ORDER BY v.series_id, v.week_start
					""")
				.param("run", forecastRun)
				.query((rs, n) -> values.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
					.add(rs.getDouble(2)))
				.list();
			jdbc.sql("""
					SELECT id, product_id, warehouse_id, rmse FROM forecast_series WHERE run_id = :run AND method IS NOT NULL
					""")
				.param("run", forecastRun)
				.query((rs, n) -> {
					List<Double> weekly = values.getOrDefault(rs.getObject(1, UUID.class), List.of());
					BigDecimal rmse = rs.getBigDecimal(4);
					return forecasts.put(rs.getObject(2, UUID.class) + "|" + rs.getObject(3, UUID.class),
							new Forecast(weekly.stream().mapToDouble(Double::doubleValue).toArray(),
									rmse == null ? null : rmse.doubleValue()));
				})
				.list();
		}

		Map<String, BigDecimal[]> stock = new HashMap<>();
		jdbc.sql("SELECT product_id, warehouse_id, on_hand, reserved FROM inventory_balance WHERE organization_id = :org")
			.param("org", org)
			.query((rs, n) -> stock.put(rs.getObject(1, UUID.class) + "|" + rs.getObject(2, UUID.class),
					new BigDecimal[] { rs.getBigDecimal(3), rs.getBigDecimal(4) }))
			.list();
		Map<String, BigDecimal> inTransit = new HashMap<>();
		jdbc.sql("""
				SELECT product_id, to_warehouse_id, sum(quantity) FROM stock_transfer
				WHERE organization_id = :org AND status = 'IN_TRANSIT' GROUP BY product_id, to_warehouse_id
				""")
			.param("org", org)
			.query((rs, n) -> inTransit.put(rs.getObject(1, UUID.class) + "|" + rs.getObject(2, UUID.class), rs.getBigDecimal(3)))
			.list();
		Map<String, BigDecimal> onOrder = onOrder(org);
		Map<UUID, Terms> terms = new HashMap<>();
		jdbc.sql("""
				SELECT sp.product_id, s.id, s.name, coalesce(sp.lead_time_days, s.default_lead_time_days) AS lead,
				       sp.lead_time_days IS NULL AS uses_default, sp.min_order_qty, sp.order_multiple, sp.unit_price
				FROM supplier_product sp JOIN supplier s ON s.id = sp.supplier_id
				WHERE sp.organization_id = :org AND sp.preferred AND s.archived_at IS NULL
				""")
			.param("org", org)
			.query((rs, n) -> terms.put(rs.getObject(1, UUID.class), new Terms(rs.getObject(2, UUID.class),
					rs.getString(3), rs.getInt(4), rs.getBoolean(5), rs.getBigDecimal(6), rs.getBigDecimal(7),
					rs.getBigDecimal(8))))
			.list();
		Map<String, Policy> policies = new HashMap<>();
		jdbc.sql("""
				SELECT product_id, warehouse_id, service_level, review_period_days, min_quantity, max_quantity, excluded
				FROM replenishment_policy WHERE organization_id = :org
				""")
			.param("org", org)
			.query((rs, n) -> policies.put(rs.getObject(1, UUID.class) + "|" + rs.getObject(2, UUID.class),
					new Policy(rs.getBigDecimal(3), (Integer) rs.getObject(4), rs.getBigDecimal(5), rs.getBigDecimal(6),
							rs.getBoolean(7))))
			.list();
		Map<UUID, String> units = new HashMap<>();
		jdbc.sql("SELECT id, unit FROM product WHERE organization_id = :org AND archived_at IS NULL")
			.param("org", org)
			.query((rs, n) -> units.put(rs.getObject(1, UUID.class), rs.getString(2)))
			.list();
		Set<UUID> warehouses = new LinkedHashSet<>(jdbc.sql("""
				SELECT id FROM warehouse WHERE organization_id = :org AND archived_at IS NULL
				""").param("org", org).query(UUID.class).list());

		// Every pair worth a suggestion: something in stock, a forecast, or a rule.
		Set<String> pairs = new LinkedHashSet<>();
		pairs.addAll(forecasts.keySet());
		pairs.addAll(stock.keySet());
		pairs.addAll(policies.keySet());
		pairs.addAll(inTransit.keySet());

		UUID runId = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO replenishment_run (id, organization_id, forecast_run_id, created_by, created_at)
				VALUES (:id, :org, :forecast, :user, now())
				""").param("id", runId).param("org", org).param("forecast", forecastRun).param("user", userId).update();

		List<MapSqlParameterSource> rows = new ArrayList<>();
		for (String pair : pairs) {
			String[] ids = pair.split("\\|");
			UUID product = UUID.fromString(ids[0]);
			UUID warehouse = UUID.fromString(ids[1]);
			String unit = units.get(product);
			if (unit == null || !warehouses.contains(warehouse)) {
				continue;
			}
			Policy policy = policies.get(pair);
			Terms t = terms.get(product);
			Forecast f = forecasts.get(pair);
			BigDecimal[] s = stock.getOrDefault(pair, new BigDecimal[] { BigDecimal.ZERO, BigDecimal.ZERO });
			double level = (policy != null && policy.serviceLevel() != null ? policy.serviceLevel()
					: defaults.serviceLevel()).doubleValue();
			int review = policy != null && policy.reviewPeriodDays() != null ? policy.reviewPeriodDays()
					: defaults.reviewPeriodDays();
			ReorderCalculator.Input input = new ReorderCalculator.Input(unitName(unit), decimals(unit),
					f == null ? null : f.weekly(), f == null ? null : f.sigma(), level, review,
					t == null ? null : t.leadTimeDays(), t == null ? null : t.supplierName(),
					t != null && t.leadTimeIsDefault(), t == null ? null : t.minOrderQty(),
					t == null ? null : t.orderMultiple(), t == null ? null : t.unitPrice(), s[0],
					inTransit.getOrDefault(pair, BigDecimal.ZERO), onOrder.getOrDefault(pair, BigDecimal.ZERO), s[1],
					policy == null ? null : policy.minQuantity(), policy == null ? null : policy.maxQuantity(),
					policy != null && policy.excluded());
			ReorderCalculator.Result r = ReorderCalculator.calculate(input);
			rows.add(new MapSqlParameterSource().addValue("id", UUID.randomUUID())
				.addValue("org", org)
				.addValue("run", runId)
				.addValue("product", product)
				.addValue("warehouse", warehouse)
				.addValue("supplier", t == null ? null : t.supplierId())
				.addValue("status", r.status().name())
				.addValue("method", r.method().name())
				.addValue("level", BigDecimal.valueOf(level).setScale(4, RoundingMode.HALF_UP))
				.addValue("z", r.z() == null ? null : BigDecimal.valueOf(r.z()).setScale(4, RoundingMode.HALF_UP))
				.addValue("lead", t == null ? null : t.leadTimeDays())
				.addValue("review", review)
				.addValue("cover", r.coverDays())
				.addValue("sigma", f == null || f.sigma() == null ? null : BigDecimal.valueOf(f.sigma()).setScale(4, RoundingMode.HALF_UP))
				.addValue("leadDemand", r.leadTimeDemand())
				.addValue("reviewDemand", r.reviewDemand())
				.addValue("safety", r.safetyStock())
				.addValue("rop", r.reorderPoint())
				.addValue("onHand", s[0])
				.addValue("inTransit", inTransit.getOrDefault(pair, BigDecimal.ZERO))
				.addValue("onOrder", onOrder.getOrDefault(pair, BigDecimal.ZERO))
				.addValue("reserved", s[1])
				.addValue("position", r.position())
				.addValue("moq", t == null ? null : t.minOrderQty())
				.addValue("multiple", t == null ? null : t.orderMultiple())
				.addValue("price", t == null ? null : t.unitPrice())
				.addValue("raw", r.rawQuantity())
				.addValue("suggested", r.suggestedQuantity())
				.addValue("steps", json.writeValueAsString(r.steps()))
				.addValue("note", r.note()));
		}
		batch.batchUpdate("""
				INSERT INTO reorder_recommendation (id, organization_id, run_id, product_id, warehouse_id, supplier_id, status,
				    method, service_level, z, lead_time_days, review_period_days, cover_days, sigma_weekly, lead_time_demand,
				    review_demand, safety_stock, reorder_point, on_hand, in_transit, on_order, reserved, position,
				    min_order_qty, order_multiple, unit_price, raw_quantity, suggested_quantity, steps, note)
				VALUES (:id, :org, :run, :product, :warehouse, :supplier, :status, :method, :level, :z, :lead, :review, :cover,
				    :sigma, :leadDemand, :reviewDemand, :safety, :rop, :onHand, :inTransit, :onOrder, :reserved, :position,
				    :moq, :multiple, :price, :raw, :suggested, CAST(:steps AS jsonb), :note)
				""", rows.toArray(MapSqlParameterSource[]::new));
		audit.record(org, userId, "replenishment.calculated", "replenishment", runId,
				Map.of("items", rows.size(), "toOrder", rows.stream().filter(x -> "ORDER".equals(x.getValue("status"))).count()));
		return runId;
	}

	/**
	 * Goods ordered from suppliers but not yet received, on every open purchase order. Drafts
	 * count too, so suggestions already turned into orders are not suggested again.
	 */
	Map<String, BigDecimal> onOrder(UUID organizationId) {
		Map<String, BigDecimal> onOrder = new HashMap<>();
		jdbc.sql("""
				SELECT l.product_id, o.warehouse_id, sum(greatest(l.quantity - l.received_quantity, 0))
				FROM purchase_order_line l JOIN purchase_order o ON o.id = l.purchase_order_id
				WHERE o.organization_id = :org AND o.status IN ('DRAFT', 'APPROVED', 'SENT', 'PARTLY_RECEIVED')
				GROUP BY l.product_id, o.warehouse_id
				""")
			.param("org", organizationId)
			.query((rs, n) -> onOrder.put(rs.getObject(1, UUID.class) + "|" + rs.getObject(2, UUID.class), rs.getBigDecimal(3)))
			.list();
		return onOrder;
	}

	// ---- Deciding ----

	/**
	 * Accept, change or dismiss one suggestion. Changing it needs a reason, which is kept with the
	 * original figures. Only the latest calculation can be decided on.
	 */
	@Transactional
	void decide(CurrentMember member, UUID id, String decision, BigDecimal quantity, String reason) {
		member.require(Permission.OVERRIDE_RECOMMENDATIONS);
		Map<String, Object> r = jdbc.sql("""
				SELECT r.run_id, r.status, r.suggested_quantity, r.decision, p.sku, p.unit, w.code,
				       (SELECT id FROM replenishment_run WHERE organization_id = :org ORDER BY created_at DESC LIMIT 1) AS latest
				FROM reorder_recommendation r JOIN product p ON p.id = r.product_id JOIN warehouse w ON w.id = r.warehouse_id
				WHERE r.id = :id AND r.organization_id = :org FOR UPDATE OF r
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Suggestion"));
		if (!r.get("run_id").equals(r.get("latest"))) {
			throw ApiException.conflict("superseded",
					"A newer calculation has replaced this one. Decide on the latest suggestions instead.");
		}
		String order = jdbc.sql("""
				SELECT o.number FROM purchase_order_line l JOIN purchase_order o ON o.id = l.purchase_order_id
				WHERE l.recommendation_id = :id
				""").param("id", id).query(String.class).optional().orElse(null);
		if (order != null) {
			throw ApiException.conflict("on_order",
					"This suggestion is on purchase order " + order + ". Change the order instead.");
		}
		String clean = reason == null || reason.isBlank() ? null : reason.strip();
		BigDecimal suggested = (BigDecimal) r.get("suggested_quantity");
		BigDecimal finalQuantity;
		switch (decision) {
			case "ACCEPTED" -> {
				if (!"ORDER".equals(r.get("status"))) {
					throw ApiException.conflict("nothing_to_accept", "There is no suggested order to accept here.");
				}
				finalQuantity = suggested;
			}
			case "OVERRIDDEN" -> {
				if (quantity == null) {
					throw ApiException.field(HttpStatus.BAD_REQUEST, "quantity_required", "quantity", "Enter the quantity to order.");
				}
				if (clean == null) {
					throw ApiException.field(HttpStatus.BAD_REQUEST, "reason_required", "reason",
							"Say why you are changing the suggestion. It is kept with the original figures.");
				}
				int decimals = decimals((String) r.get("unit"));
				if (quantity.signum() < 0 || quantity.stripTrailingZeros().scale() > decimals) {
					throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_quantity", "quantity",
							decimals == 0 ? "Use a whole number of 0 or more." : "Use 0 or more, with at most 3 decimal places.");
				}
				finalQuantity = quantity.setScale(3);
			}
			case "DISMISSED" -> finalQuantity = BigDecimal.ZERO.setScale(3);
			case "PENDING" -> finalQuantity = null;
			default -> throw ApiException.badRequest("unknown_decision", "Choose accept, change or dismiss.");
		}
		jdbc.sql("""
				UPDATE reorder_recommendation SET decision = :decision, final_quantity = :final, decision_reason = :reason,
				       decided_by = CASE WHEN :decision = 'PENDING' THEN NULL ELSE CAST(:user AS uuid) END,
				       decided_at = CASE WHEN :decision = 'PENDING' THEN NULL ELSE now() END
				WHERE id = :id
				""")
			.param("decision", decision)
			.param("final", finalQuantity)
			.param("reason", "PENDING".equals(decision) ? null : clean)
			.param("user", member.userId())
			.param("id", id)
			.update();
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("sku", r.get("sku"));
		details.put("warehouse", r.get("code"));
		details.put("decision", decision);
		details.put("suggested", suggested.stripTrailingZeros().toPlainString());
		if (finalQuantity != null) {
			details.put("quantity", finalQuantity.stripTrailingZeros().toPlainString());
		}
		if (clean != null) {
			details.put("reason", clean);
		}
		audit.record(member.organizationId(), member.userId(), "replenishment.decided", "recommendation", id, details);
	}

	// ---- Shared ----

	static int decimals(String unit) {
		return "KG".equals(unit) || "L".equals(unit) ? 3 : 0;
	}

	static String unitName(String unit) {
		return switch (unit) {
			case "KG" -> "kg";
			case "L" -> "L";
			default -> unit.toLowerCase(java.util.Locale.ROOT);
		};
	}

	private String sku(CurrentMember member, UUID productId) {
		return jdbc.sql("SELECT sku FROM product WHERE id = :id AND organization_id = :org")
			.param("id", productId)
			.param("org", member.organizationId())
			.query(String.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("Product"));
	}

	private String warehouseCode(CurrentMember member, UUID warehouseId) {
		return jdbc.sql("SELECT code FROM warehouse WHERE id = :id AND organization_id = :org")
			.param("id", warehouseId)
			.param("org", member.organizationId())
			.query(String.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("Warehouse"));
	}
}
