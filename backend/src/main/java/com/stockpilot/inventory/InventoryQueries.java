package com.stockpilot.inventory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.PageResponse;
import com.stockpilot.shared.Text;

/** What is where, and how it got there. Everyone in the organisation can read stock. */
@Component
class InventoryQueries {

	record BalanceRow(UUID productId, String sku, String name, String unit, UUID warehouseId, String warehouseCode,
			BigDecimal onHand, BigDecimal reserved, BigDecimal available, BigDecimal inTransit,
			BigDecimal averageCost, BigDecimal value) {
	}

	record WarehouseTotal(UUID warehouseId, String code, String name, BigDecimal value) {
	}

	record BalancePage(List<BalanceRow> items, int page, int size, long totalItems, int totalPages,
			List<WarehouseTotal> totals) {
	}

	record WarehouseStock(UUID warehouseId, String code, String name, BigDecimal onHand, BigDecimal reserved,
			BigDecimal available, BigDecimal inTransit, BigDecimal averageCost, BigDecimal value,
			boolean allowNegativeStock) {
	}

	record ProductStock(UUID productId, String sku, String name, String unit, List<WarehouseStock> warehouses,
			BigDecimal onHand, BigDecimal available, BigDecimal value, List<MovementView> recent,
			boolean canRecord, boolean canAdjust) {
	}

	record MovementView(UUID id, Instant createdAt, String type, UUID productId, String sku, String productName,
			String unit, UUID warehouseId, String warehouseCode, String locationCode, BigDecimal quantity,
			BigDecimal onHandAfter, BigDecimal unitCost, BigDecimal value, String reason, String reference,
			String note, String createdBy, UUID reversesId, UUID reversedBy, boolean reversible) {
	}

	record TransferView(UUID id, UUID productId, String sku, String productName, String unit, String fromCode,
			String toCode, BigDecimal quantity, BigDecimal unitCost, String status, String reference, String note,
			String createdBy, Instant createdAt, Instant closedAt) {
	}

	record ReservationView(UUID id, UUID productId, String sku, String productName, String unit, UUID warehouseId,
			String warehouseCode, BigDecimal quantity, BigDecimal remaining, String status, String reference,
			String note, String createdBy, Instant createdAt) {
	}

	private static final Set<String> TYPES = Set.of("RECEIPT", "SHIPMENT", "RETURN", "ADJUSTMENT", "TRANSFER_OUT",
			"TRANSFER_IN", "REVERSAL");

	private final JdbcClient jdbc;

	InventoryQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * One row per active product and warehouse, including those with nothing in stock yet, so
	 * gaps are visible. Goods in transit count towards the receiving warehouse's "in transit".
	 */
	@Transactional(readOnly = true)
	BalancePage balances(CurrentMember member, String query, UUID warehouseId, UUID categoryId, boolean outOfStock,
			int page, int size) {
		int limit = Math.clamp(size, 1, 100);
		int offset = Math.max(page, 0) * limit;
		String from = """
				FROM product p
				JOIN warehouse w ON w.organization_id = p.organization_id AND w.archived_at IS NULL
				LEFT JOIN inventory_balance b ON b.product_id = p.id AND b.warehouse_id = w.id
				LEFT JOIN (SELECT product_id, to_warehouse_id, sum(quantity) AS qty FROM stock_transfer
				           WHERE organization_id = :org AND status = 'IN_TRANSIT' GROUP BY product_id, to_warehouse_id) t
				       ON t.product_id = p.id AND t.to_warehouse_id = w.id
				WHERE p.organization_id = :org AND p.archived_at IS NULL
				  AND (CAST(:warehouse AS uuid) IS NULL OR w.id = :warehouse)
				  AND (CAST(:category AS uuid) IS NULL OR p.category_id = :category)
				  AND (:pattern = '%%' OR lower(p.sku) LIKE :pattern ESCAPE '\\' OR lower(p.name) LIKE :pattern ESCAPE '\\')
				  AND (:outOfStock = false OR coalesce(b.on_hand, 0) - coalesce(b.reserved, 0) <= 0)
				""";
		long total = jdbc.sql("SELECT count(*) " + from)
			.param("org", member.organizationId())
			.param("warehouse", warehouseId)
			.param("category", categoryId)
			.param("pattern", Text.likePattern(query))
			.param("outOfStock", outOfStock)
			.query(Long.class)
			.single();
		List<BalanceRow> rows = jdbc.sql("""
				SELECT p.id AS product_id, p.sku, p.name, p.unit, w.id AS warehouse_id, w.code,
				       coalesce(b.on_hand, 0) AS on_hand, coalesce(b.reserved, 0) AS reserved,
				       coalesce(t.qty, 0) AS in_transit, coalesce(b.average_cost, p.unit_cost, 0) AS average_cost
				""" + from + " ORDER BY lower(p.sku), w.code LIMIT :limit OFFSET :offset")
			.param("org", member.organizationId())
			.param("warehouse", warehouseId)
			.param("category", categoryId)
			.param("pattern", Text.likePattern(query))
			.param("outOfStock", outOfStock)
			.param("limit", limit)
			.param("offset", offset)
			.query((rs, n) -> {
				BigDecimal onHand = rs.getBigDecimal("on_hand");
				BigDecimal reserved = rs.getBigDecimal("reserved");
				BigDecimal cost = rs.getBigDecimal("average_cost");
				return new BalanceRow(rs.getObject("product_id", UUID.class), rs.getString("sku"),
						rs.getString("name"), rs.getString("unit"), rs.getObject("warehouse_id", UUID.class),
						rs.getString("code"), onHand, reserved, onHand.subtract(reserved), rs.getBigDecimal("in_transit"),
						cost, value(onHand, cost));
			})
			.list();
		List<WarehouseTotal> totals = jdbc.sql("""
				SELECT w.id, w.code, w.name, coalesce(sum(b.on_hand * b.average_cost) FILTER (WHERE b.on_hand > 0), 0) AS value
				FROM warehouse w LEFT JOIN inventory_balance b ON b.warehouse_id = w.id
				WHERE w.organization_id = :org AND w.archived_at IS NULL
				GROUP BY w.id, w.code, w.name ORDER BY w.code
				""")
			.param("org", member.organizationId())
			.query((rs, n) -> new WarehouseTotal(rs.getObject("id", UUID.class), rs.getString("code"),
					rs.getString("name"), rs.getBigDecimal("value").setScale(2, RoundingMode.HALF_UP)))
			.list();
		return new BalancePage(rows, Math.max(page, 0), limit, total, (int) ((total + limit - 1) / limit), totals);
	}

	@Transactional(readOnly = true)
	ProductStock productStock(CurrentMember member, UUID productId) {
		var product = jdbc.sql("SELECT sku, name, unit, unit_cost FROM product WHERE id = :id AND organization_id = :org")
			.param("id", productId)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Product"));
		List<WarehouseStock> warehouses = jdbc.sql("""
				SELECT w.id, w.code, w.name, w.allow_negative_stock, coalesce(b.on_hand, 0) AS on_hand,
				       coalesce(b.reserved, 0) AS reserved, coalesce(b.average_cost, :standard) AS average_cost,
				       coalesce((SELECT sum(quantity) FROM stock_transfer t WHERE t.product_id = :product
				                 AND t.to_warehouse_id = w.id AND t.status = 'IN_TRANSIT'), 0) AS in_transit
				FROM warehouse w LEFT JOIN inventory_balance b ON b.warehouse_id = w.id AND b.product_id = :product
				WHERE w.organization_id = :org AND (w.archived_at IS NULL OR b.on_hand <> 0)
				ORDER BY w.code
				""")
			.param("org", member.organizationId())
			.param("product", productId)
			.param("standard", product.get("unit_cost") == null ? BigDecimal.ZERO : product.get("unit_cost"))
			.query((rs, n) -> {
				BigDecimal onHand = rs.getBigDecimal("on_hand");
				BigDecimal reserved = rs.getBigDecimal("reserved");
				BigDecimal cost = rs.getBigDecimal("average_cost");
				return new WarehouseStock(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
						onHand, reserved, onHand.subtract(reserved), rs.getBigDecimal("in_transit"), cost,
						value(onHand, cost), rs.getBoolean("allow_negative_stock"));
			})
			.list();
		BigDecimal onHand = warehouses.stream().map(WarehouseStock::onHand).reduce(BigDecimal.ZERO, BigDecimal::add);
		BigDecimal available = warehouses.stream()
			.map(WarehouseStock::available)
			.reduce(BigDecimal.ZERO, BigDecimal::add);
		BigDecimal value = warehouses.stream().map(WarehouseStock::value).reduce(BigDecimal.ZERO, BigDecimal::add);
		return new ProductStock(productId, (String) product.get("sku"), (String) product.get("name"),
				(String) product.get("unit"), warehouses, onHand, available, value,
				movements(member, productId, null, null, 0, 10).items(), member.can(Permission.RECORD_MOVEMENTS),
				member.can(Permission.ADJUST_STOCK));
	}

	@Transactional(readOnly = true)
	PageResponse<MovementView> movements(CurrentMember member, UUID productId, UUID warehouseId, String type, int page,
			int size) {
		if (type != null && !type.isBlank() && !TYPES.contains(type)) {
			throw ApiException.badRequest("unknown_type", "Choose a movement type from the list.");
		}
		String typeFilter = type == null || type.isBlank() ? null : type;
		int limit = Math.clamp(size, 1, 100);
		String where = """
				WHERE m.organization_id = :org
				  AND (CAST(:product AS uuid) IS NULL OR m.product_id = :product)
				  AND (CAST(:warehouse AS uuid) IS NULL OR m.warehouse_id = :warehouse)
				  AND (CAST(:type AS text) IS NULL OR m.type = :type)
				""";
		long total = jdbc.sql("SELECT count(*) FROM inventory_movement m " + where)
			.param("org", member.organizationId())
			.param("product", productId)
			.param("warehouse", warehouseId)
			.param("type", typeFilter)
			.query(Long.class)
			.single();
		List<MovementView> items = jdbc.sql(SELECT_MOVEMENT + where
				+ " ORDER BY m.created_at DESC, m.id DESC LIMIT :limit OFFSET :offset")
			.param("org", member.organizationId())
			.param("product", productId)
			.param("warehouse", warehouseId)
			.param("type", typeFilter)
			.param("limit", limit)
			.param("offset", Math.max(page, 0) * limit)
			.query((rs, n) -> movement(rs, member))
			.list();
		return new PageResponse<>(items, Math.max(page, 0), limit, total, (int) ((total + limit - 1) / limit));
	}

	MovementView movement(CurrentMember member, UUID id) {
		return jdbc.sql(SELECT_MOVEMENT + " WHERE m.id = :id AND m.organization_id = :org")
			.param("id", id)
			.param("org", member.organizationId())
			.query((rs, n) -> movement(rs, member))
			.single();
	}

	@Transactional(readOnly = true)
	List<TransferView> transfers(CurrentMember member, String status) {
		return jdbc.sql("""
				SELECT t.id, t.product_id, p.sku, p.name, p.unit, f.code AS from_code, d.code AS to_code, t.quantity,
				       t.unit_cost, t.status, t.reference, t.note, u.full_name, t.created_at, t.closed_at
				FROM stock_transfer t
				JOIN product p ON p.id = t.product_id
				JOIN warehouse f ON f.id = t.from_warehouse_id
				JOIN warehouse d ON d.id = t.to_warehouse_id
				JOIN app_user u ON u.id = t.created_by
				WHERE t.organization_id = :org AND (:status = 'ALL' OR t.status = :status)
				ORDER BY t.created_at DESC LIMIT 100
				""")
			.param("org", member.organizationId())
			.param("status", status)
			.query((rs, n) -> new TransferView(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class),
					rs.getString("sku"), rs.getString("name"), rs.getString("unit"), rs.getString("from_code"),
					rs.getString("to_code"), rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_cost"),
					rs.getString("status"), rs.getString("reference"), rs.getString("note"), rs.getString("full_name"),
					rs.getTimestamp("created_at").toInstant(),
					rs.getTimestamp("closed_at") == null ? null : rs.getTimestamp("closed_at").toInstant()))
			.list();
	}

	@Transactional(readOnly = true)
	List<ReservationView> reservations(CurrentMember member, String status, UUID productId) {
		return jdbc.sql("""
				SELECT r.id, r.product_id, p.sku, p.name, p.unit, r.warehouse_id, w.code, r.quantity, r.remaining,
				       r.status, r.reference, r.note, u.full_name, r.created_at
				FROM reservation r
				JOIN product p ON p.id = r.product_id
				JOIN warehouse w ON w.id = r.warehouse_id
				JOIN app_user u ON u.id = r.created_by
				WHERE r.organization_id = :org AND (:status = 'ALL' OR r.status = :status)
				  AND (CAST(:product AS uuid) IS NULL OR r.product_id = :product)
				ORDER BY r.created_at DESC LIMIT 100
				""")
			.param("org", member.organizationId())
			.param("status", status)
			.param("product", productId)
			.query((rs, n) -> new ReservationView(rs.getObject("id", UUID.class),
					rs.getObject("product_id", UUID.class), rs.getString("sku"), rs.getString("name"),
					rs.getString("unit"), rs.getObject("warehouse_id", UUID.class), rs.getString("code"),
					rs.getBigDecimal("quantity"), rs.getBigDecimal("remaining"), rs.getString("status"),
					rs.getString("reference"), rs.getString("note"), rs.getString("full_name"),
					rs.getTimestamp("created_at").toInstant()))
			.list();
	}

	private static final String SELECT_MOVEMENT = """
			SELECT m.id, m.created_at, m.type, m.product_id, p.sku, p.name, p.unit, m.warehouse_id, w.code,
			       l.code AS location_code, m.quantity, m.on_hand_after, m.unit_cost, m.reason, m.reference, m.note,
			       u.full_name, m.reverses_id, r.id AS reversed_by,
			       EXISTS (SELECT 1 FROM goods_receipt_line g WHERE g.movement_id = m.id) AS from_order
			FROM inventory_movement m
			JOIN product p ON p.id = m.product_id
			JOIN warehouse w ON w.id = m.warehouse_id
			LEFT JOIN location l ON l.id = m.location_id
			JOIN app_user u ON u.id = m.created_by
			LEFT JOIN inventory_movement r ON r.reverses_id = m.id
			""";

	private static MovementView movement(java.sql.ResultSet rs, CurrentMember member) throws java.sql.SQLException {
		String type = rs.getString("type");
		BigDecimal quantity = rs.getBigDecimal("quantity");
		BigDecimal cost = rs.getBigDecimal("unit_cost");
		UUID reversedBy = rs.getObject("reversed_by", UUID.class);
		return new MovementView(rs.getObject("id", UUID.class), rs.getTimestamp("created_at").toInstant(), type,
				rs.getObject("product_id", UUID.class), rs.getString("sku"), rs.getString("name"), rs.getString("unit"),
				rs.getObject("warehouse_id", UUID.class), rs.getString("code"), rs.getString("location_code"), quantity,
				rs.getBigDecimal("on_hand_after"), cost, quantity.multiply(cost).setScale(2, RoundingMode.HALF_UP),
				rs.getString("reason"), rs.getString("reference"), rs.getString("note"), rs.getString("full_name"),
				rs.getObject("reverses_id", UUID.class), reversedBy,
				reversedBy == null && !rs.getBoolean("from_order") && MovementType.valueOf(type).reversible()
						&& member.can(Permission.ADJUST_STOCK));
	}

	private static BigDecimal value(BigDecimal onHand, BigDecimal cost) {
		return onHand.signum() <= 0 ? BigDecimal.ZERO.setScale(2) : onHand.multiply(cost).setScale(2, RoundingMode.HALF_UP);
	}
}
