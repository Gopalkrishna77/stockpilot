package com.stockpilot.replenishment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.PageResponse;
import com.stockpilot.shared.Text;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@RestController
class ReplenishmentController {

	record SettingsRequest(
			@NotNull(message = "Choose a service level.") @DecimalMin(value = "0.5", message = "Use 50% to 99.9%.") @DecimalMax(value = "0.999", message = "Use 50% to 99.9%.") @Digits(integer = 1, fraction = 4) BigDecimal serviceLevel,
			@NotNull(message = "Enter a review period.") @Min(value = 1, message = "Use 1 to 90 days.") @Max(value = 90, message = "Use 1 to 90 days.") Integer reviewPeriodDays) {
	}

	record SettingsView(BigDecimal serviceLevel, int reviewPeriodDays, boolean editable) {
	}

	record PolicyRequest(
			@DecimalMin(value = "0.5", message = "Use 50% to 99.9%.") @DecimalMax(value = "0.999", message = "Use 50% to 99.9%.") @Digits(integer = 1, fraction = 4) BigDecimal serviceLevel,
			@Min(value = 1, message = "Use 1 to 90 days.") @Max(value = 90, message = "Use 1 to 90 days.") Integer reviewPeriodDays,
			@DecimalMin(value = "0", message = "Use 0 or more.") @Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal minQuantity,
			@DecimalMin(value = "0", inclusive = false, message = "Use a quantity above 0.") @Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal maxQuantity,
			Boolean excluded) {
	}

	record PolicyView(UUID warehouseId, String warehouseCode, String warehouseName, boolean custom,
			BigDecimal serviceLevel, Integer reviewPeriodDays, BigDecimal minQuantity, BigDecimal maxQuantity,
			boolean excluded) {
	}

	record DecisionRequest(
			@NotBlank @Pattern(regexp = "ACCEPTED|OVERRIDDEN|DISMISSED|PENDING", message = "Choose accept, change or dismiss.") String decision,
			@Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal quantity,
			@Size(max = 500, message = "Use 500 characters or fewer.") String reason) {
	}

	record SupplierTotal(UUID supplierId, String supplierName, long items, BigDecimal value) {
	}

	record RunView(UUID id, Instant createdAt, String createdBy, UUID forecastRunId, Instant forecastCreatedAt,
			Map<String, Long> statuses, Map<String, Long> decisions, List<SupplierTotal> suppliers, long readyToOrder,
			long onOrders, boolean canCalculate, boolean canDecide, boolean canOrder) {
	}

	record RecommendationRow(UUID id, UUID productId, String sku, String productName, String unit, String warehouseCode,
			String supplierName, String status, BigDecimal position, BigDecimal reorderPoint,
			BigDecimal suggestedQuantity, BigDecimal unitPrice, String decision, BigDecimal finalQuantity,
			UUID purchaseOrderId, String purchaseOrderNumber) {
	}

	record RecommendationView(UUID id, UUID runId, boolean latest, UUID productId, String sku, String productName,
			String unit, UUID warehouseId, String warehouseCode, String warehouseName, UUID supplierId,
			String supplierName, String status, String method, String note, BigDecimal serviceLevel, BigDecimal z,
			Integer leadTimeDays, Integer reviewPeriodDays, Integer coverDays, BigDecimal sigmaWeekly,
			BigDecimal leadTimeDemand, BigDecimal reviewDemand, BigDecimal safetyStock, BigDecimal reorderPoint,
			BigDecimal onHand, BigDecimal inTransit, BigDecimal onOrder, BigDecimal reserved, BigDecimal position,
			BigDecimal minOrderQty, BigDecimal orderMultiple, BigDecimal unitPrice, BigDecimal rawQuantity,
			BigDecimal suggestedQuantity, List<Map<String, Object>> steps, String decision, BigDecimal finalQuantity,
			String decisionReason, String decidedBy, Instant decidedAt, UUID forecastSeriesId, UUID purchaseOrderId,
			String purchaseOrderNumber, boolean canDecide) {
	}

	private final ReplenishmentService service;
	private final JdbcClient jdbc;
	private final JsonMapper json;

	ReplenishmentController(ReplenishmentService service, JdbcClient jdbc, JsonMapper json) {
		this.service = service;
		this.jdbc = jdbc;
		this.json = json;
	}

	@GetMapping("/api/v1/replenishment/settings")
	SettingsView settings(CurrentMember member) {
		var s = service.settings(member.organizationId());
		return new SettingsView(s.serviceLevel(), s.reviewPeriodDays(), member.can(Permission.EDIT_REPLENISHMENT_POLICIES));
	}

	@PutMapping("/api/v1/replenishment/settings")
	SettingsView saveSettings(CurrentMember member, @Valid @RequestBody SettingsRequest body) {
		var s = service.saveSettings(member, body.serviceLevel(), body.reviewPeriodDays());
		return new SettingsView(s.serviceLevel(), s.reviewPeriodDays(), true);
	}

	/** The rule for this product in each active warehouse: its own, or the defaults. */
	@GetMapping("/api/v1/replenishment/policies/{productId}")
	List<PolicyView> policies(CurrentMember member, @PathVariable UUID productId) {
		boolean exists = jdbc.sql("SELECT count(*) > 0 FROM product WHERE id = :id AND organization_id = :org")
			.param("id", productId)
			.param("org", member.organizationId())
			.query(Boolean.class)
			.single();
		if (!exists) {
			throw ApiException.notFound("Product");
		}
		return jdbc.sql("""
				SELECT w.id, w.code, w.name, p.product_id IS NOT NULL AS custom, p.service_level, p.review_period_days,
				       p.min_quantity, p.max_quantity, coalesce(p.excluded, false) AS excluded
				FROM warehouse w
				LEFT JOIN replenishment_policy p ON p.warehouse_id = w.id AND p.product_id = :product
				WHERE w.organization_id = :org AND w.archived_at IS NULL ORDER BY w.code
				""")
			.param("org", member.organizationId())
			.param("product", productId)
			.query((rs, n) -> new PolicyView(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
					rs.getBoolean("custom"), rs.getBigDecimal("service_level"), (Integer) rs.getObject("review_period_days"),
					rs.getBigDecimal("min_quantity"), rs.getBigDecimal("max_quantity"), rs.getBoolean("excluded")))
			.list();
	}

	@PutMapping("/api/v1/replenishment/policies/{productId}/{warehouseId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void savePolicy(CurrentMember member, @PathVariable UUID productId, @PathVariable UUID warehouseId,
			@Valid @RequestBody PolicyRequest body) {
		service.savePolicy(member, productId, warehouseId, new ReplenishmentService.Policy(body.serviceLevel(),
				body.reviewPeriodDays(), body.minQuantity(), body.maxQuantity(), Boolean.TRUE.equals(body.excluded())));
	}

	@DeleteMapping("/api/v1/replenishment/policies/{productId}/{warehouseId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void removePolicy(CurrentMember member, @PathVariable UUID productId, @PathVariable UUID warehouseId) {
		service.removePolicy(member, productId, warehouseId);
	}

	@PostMapping("/api/v1/replenishment/runs")
	@ResponseStatus(HttpStatus.CREATED)
	RunView calculate(CurrentMember member) {
		return run(member, service.calculate(member));
	}

	@GetMapping("/api/v1/replenishment/runs/latest")
	ResponseEntity<RunView> latest(CurrentMember member) {
		return latestRunId(member).map(id -> ResponseEntity.ok(run(member, id)))
			.orElse(ResponseEntity.noContent().build());
	}

	@GetMapping("/api/v1/replenishment/runs/{id}/recommendations")
	PageResponse<RecommendationRow> recommendations(CurrentMember member, @PathVariable UUID id,
			@RequestParam(defaultValue = "ORDER") String status, @RequestParam(required = false) UUID supplier,
			@RequestParam(required = false) UUID warehouse, @RequestParam(defaultValue = "") String q,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
		run(member, id);
		int limit = Math.clamp(size, 1, 100);
		String where = """
				FROM reorder_recommendation r
				JOIN product p ON p.id = r.product_id
				JOIN warehouse w ON w.id = r.warehouse_id
				LEFT JOIN supplier s ON s.id = r.supplier_id
				LEFT JOIN purchase_order_line pl ON pl.recommendation_id = r.id
				LEFT JOIN purchase_order po ON po.id = pl.purchase_order_id
				WHERE r.run_id = :run AND (:status = 'ALL' OR r.status = :status)
				  AND (CAST(:supplier AS uuid) IS NULL OR r.supplier_id = :supplier)
				  AND (CAST(:warehouse AS uuid) IS NULL OR r.warehouse_id = :warehouse)
				  AND (:pattern = '%%' OR lower(p.sku) LIKE :pattern ESCAPE '\\' OR lower(p.name) LIKE :pattern ESCAPE '\\')
				""";
		long total = jdbc.sql("SELECT count(*) " + where)
			.param("run", id)
			.param("status", status)
			.param("supplier", supplier)
			.param("warehouse", warehouse)
			.param("pattern", Text.likePattern(q))
			.query(Long.class)
			.single();
		List<RecommendationRow> items = jdbc.sql("""
				SELECT r.id, r.product_id, p.sku, p.name, p.unit, w.code, s.name AS supplier, r.status, r.position,
				       r.reorder_point, r.suggested_quantity, r.unit_price, r.decision, r.final_quantity, po.id AS po_id,
				       po.number AS po_number
				""" + where + " ORDER BY s.name NULLS LAST, lower(p.sku), w.code LIMIT :limit OFFSET :offset")
			.param("run", id)
			.param("status", status)
			.param("supplier", supplier)
			.param("warehouse", warehouse)
			.param("pattern", Text.likePattern(q))
			.param("limit", limit)
			.param("offset", Math.max(page, 0) * limit)
			.query((rs, n) -> new RecommendationRow(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class),
					rs.getString("sku"), rs.getString("name"), rs.getString("unit"), rs.getString("code"),
					rs.getString("supplier"), rs.getString("status"), rs.getBigDecimal("position"),
					rs.getBigDecimal("reorder_point"), rs.getBigDecimal("suggested_quantity"),
					rs.getBigDecimal("unit_price"), rs.getString("decision"), rs.getBigDecimal("final_quantity"),
					rs.getObject("po_id", UUID.class), rs.getString("po_number")))
			.list();
		return new PageResponse<>(items, Math.max(page, 0), limit, total, (int) ((total + limit - 1) / limit));
	}

	@GetMapping("/api/v1/replenishment/recommendations/{id}")
	RecommendationView recommendation(CurrentMember member, @PathVariable UUID id) {
		Map<String, Object> r = jdbc.sql("""
				SELECT r.*, p.sku, p.name AS product_name, p.unit, w.code, w.name AS warehouse_name, s.name AS supplier_name,
				       u.full_name AS decided_by_name, rr.forecast_run_id, po.id AS po_id, po.number AS po_number,
				       r.run_id = (SELECT id FROM replenishment_run WHERE organization_id = :org ORDER BY created_at DESC LIMIT 1) AS latest
				FROM reorder_recommendation r
				JOIN replenishment_run rr ON rr.id = r.run_id
				JOIN product p ON p.id = r.product_id
				JOIN warehouse w ON w.id = r.warehouse_id
				LEFT JOIN supplier s ON s.id = r.supplier_id
				LEFT JOIN app_user u ON u.id = r.decided_by
				LEFT JOIN purchase_order_line pl ON pl.recommendation_id = r.id
				LEFT JOIN purchase_order po ON po.id = pl.purchase_order_id
				WHERE r.id = :id AND r.organization_id = :org
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Suggestion"));
		UUID series = r.get("forecast_run_id") == null ? null : jdbc.sql("""
				SELECT id FROM forecast_series WHERE run_id = :run AND product_id = :p AND warehouse_id = :w
				""")
			.param("run", r.get("forecast_run_id"))
			.param("p", r.get("product_id"))
			.param("w", r.get("warehouse_id"))
			.query(UUID.class)
			.optional()
			.orElse(null);
		boolean latest = (Boolean) r.get("latest");
		return new RecommendationView(id, (UUID) r.get("run_id"), latest, (UUID) r.get("product_id"),
				(String) r.get("sku"), (String) r.get("product_name"), (String) r.get("unit"),
				(UUID) r.get("warehouse_id"), (String) r.get("code"), (String) r.get("warehouse_name"),
				(UUID) r.get("supplier_id"), (String) r.get("supplier_name"), (String) r.get("status"),
				(String) r.get("method"), (String) r.get("note"), (BigDecimal) r.get("service_level"),
				(BigDecimal) r.get("z"), (Integer) r.get("lead_time_days"), (Integer) r.get("review_period_days"),
				(Integer) r.get("cover_days"), (BigDecimal) r.get("sigma_weekly"), (BigDecimal) r.get("lead_time_demand"),
				(BigDecimal) r.get("review_demand"), (BigDecimal) r.get("safety_stock"), (BigDecimal) r.get("reorder_point"),
				(BigDecimal) r.get("on_hand"), (BigDecimal) r.get("in_transit"), (BigDecimal) r.get("on_order"),
				(BigDecimal) r.get("reserved"), (BigDecimal) r.get("position"), (BigDecimal) r.get("min_order_qty"),
				(BigDecimal) r.get("order_multiple"), (BigDecimal) r.get("unit_price"), (BigDecimal) r.get("raw_quantity"),
				(BigDecimal) r.get("suggested_quantity"),
				json.readValue(r.get("steps").toString(), new TypeReference<List<Map<String, Object>>>() {
				}), (String) r.get("decision"), (BigDecimal) r.get("final_quantity"), (String) r.get("decision_reason"),
				(String) r.get("decided_by_name"),
				r.get("decided_at") == null ? null : ((java.sql.Timestamp) r.get("decided_at")).toInstant(), series,
				(UUID) r.get("po_id"), (String) r.get("po_number"),
				latest && r.get("po_id") == null && member.can(Permission.OVERRIDE_RECOMMENDATIONS));
	}

	@PostMapping("/api/v1/replenishment/recommendations/{id}/decision")
	RecommendationView decide(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody DecisionRequest body) {
		service.decide(member, id, body.decision(), body.quantity(), body.reason());
		return recommendation(member, id);
	}

	private java.util.Optional<UUID> latestRunId(CurrentMember member) {
		return jdbc.sql("SELECT id FROM replenishment_run WHERE organization_id = :org ORDER BY created_at DESC LIMIT 1")
			.param("org", member.organizationId())
			.query(UUID.class)
			.optional();
	}

	private RunView run(CurrentMember member, UUID id) {
		Map<String, Object> run = jdbc.sql("""
				SELECT r.created_at, u.full_name, r.forecast_run_id, f.created_at AS forecast_created_at
				FROM replenishment_run r JOIN app_user u ON u.id = r.created_by
				LEFT JOIN forecast_run f ON f.id = r.forecast_run_id
				WHERE r.id = :id AND r.organization_id = :org
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Calculation"));
		Map<String, Long> statuses = new java.util.LinkedHashMap<>();
		jdbc.sql("SELECT status, count(*) FROM reorder_recommendation WHERE run_id = :id GROUP BY status")
			.param("id", id)
			.query((rs, n) -> statuses.put(rs.getString(1), rs.getLong(2)))
			.list();
		Map<String, Long> decisions = new java.util.LinkedHashMap<>();
		jdbc.sql("""
				SELECT decision, count(*) FROM reorder_recommendation WHERE run_id = :id AND status = 'ORDER' GROUP BY decision
				""").param("id", id).query((rs, n) -> decisions.put(rs.getString(1), rs.getLong(2))).list();
		List<SupplierTotal> suppliers = jdbc.sql("""
				SELECT s.id, s.name, count(*),
				       sum(coalesce(CASE WHEN r.decision IN ('ACCEPTED', 'OVERRIDDEN') THEN r.final_quantity END,
				                    CASE WHEN r.decision = 'DISMISSED' THEN 0 END, r.suggested_quantity)
				           * coalesce(r.unit_price, 0)) AS value
				FROM reorder_recommendation r JOIN supplier s ON s.id = r.supplier_id
				WHERE r.run_id = :id AND r.status = 'ORDER' GROUP BY s.id, s.name ORDER BY value DESC
				""")
			.param("id", id)
			.query((rs, n) -> new SupplierTotal(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3),
					rs.getBigDecimal(4).setScale(2, RoundingMode.HALF_UP)))
			.list();
		Map<String, Object> ordering = jdbc.sql("""
				SELECT count(*) FILTER (WHERE l.id IS NULL AND r.decision IN ('ACCEPTED', 'OVERRIDDEN')
				                          AND r.final_quantity > 0 AND r.supplier_id IS NOT NULL) AS ready,
				       count(l.id) AS on_orders
				FROM reorder_recommendation r LEFT JOIN purchase_order_line l ON l.recommendation_id = r.id
				WHERE r.run_id = :id AND r.status = 'ORDER'
				""").param("id", id).query().singleRow();
		return new RunView(id, ((java.sql.Timestamp) run.get("created_at")).toInstant(), (String) run.get("full_name"),
				(UUID) run.get("forecast_run_id"),
				run.get("forecast_created_at") == null ? null : ((java.sql.Timestamp) run.get("forecast_created_at")).toInstant(),
				statuses, decisions, suppliers, (Long) ordering.get("ready"), (Long) ordering.get("on_orders"),
				member.can(Permission.EDIT_REPLENISHMENT_POLICIES) || member.can(Permission.OVERRIDE_RECOMMENDATIONS),
				member.can(Permission.OVERRIDE_RECOMMENDATIONS), member.can(Permission.EDIT_PURCHASE_ORDERS));
	}
}
