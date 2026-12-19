package com.stockpilot.purchasing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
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
import com.stockpilot.identity.Role;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.PageResponse;
import com.stockpilot.shared.Text;

@RestController
class PurchaseOrderController {

	record LineRequest(@NotNull(message = "Choose a product.") UUID productId,
			@NotNull(message = "Enter a quantity.") @Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal quantity,
			@NotNull(message = "Enter a price.") @DecimalMin(value = "0", message = "The price can't be negative.") @Digits(integer = 15, fraction = 4, message = "Use at most 4 decimal places.") BigDecimal unitPrice) {
	}

	record OrderRequest(@NotNull(message = "Choose a supplier.") UUID supplierId,
			@NotNull(message = "Choose the warehouse to deliver to.") UUID warehouseId,
			@Size(max = 1000, message = "Use 1,000 characters or fewer.") String note,
			@NotEmpty(message = "Add at least one product.") @Size(max = 200, message = "Use 200 lines or fewer.") List<@Valid LineRequest> lines,
			@Size(min = 8, max = 100) String idempotencyKey) {
	}

	record ReceiptLine(@NotNull UUID lineId,
			@NotNull(message = "Enter the quantity that arrived.") @Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal quantity) {
	}

	record ReceiptRequest(@NotEmpty(message = "Enter what arrived.") List<@Valid ReceiptLine> lines,
			@Size(max = 40, message = "Use 40 characters or fewer.") String deliveryNote,
			@Size(max = 500, message = "Use 500 characters or fewer.") String note,
			@NotBlank @Size(min = 8, max = 100) String idempotencyKey) {
	}

	record ReasonRequest(@Size(max = 500, message = "Use 500 characters or fewer.") String reason) {
	}

	record SendRequest(@Size(max = 100, message = "Use 100 characters or fewer.") String sentVia) {
	}

	record FromRecommendationsRequest(@NotNull UUID runId) {
	}

	record Created(List<OrderRow> orders) {
	}

	record OrderRow(UUID id, String number, UUID supplierId, String supplierName, String warehouseCode, String status,
			int lines, BigDecimal total, String currency, Instant createdAt, String createdBy, LocalDate expectedOn,
			boolean late) {
	}

	record Summary(long drafts, long approved, long awaiting, long late, BigDecimal openValue, String currency,
			boolean canCreate) {
	}

	record LineView(UUID id, int lineNo, UUID productId, String sku, String productName, String unit,
			String supplierSku, BigDecimal quantity, BigDecimal unitPrice, BigDecimal received, BigDecimal open,
			BigDecimal total, UUID recommendationId) {
	}

	record ReceiptLineView(UUID lineId, String sku, BigDecimal quantity, UUID movementId) {
	}

	record ReceiptView(UUID id, Instant receivedAt, String receivedBy, String deliveryNote, String note,
			List<ReceiptLineView> lines) {
	}

	record Person(String name, Instant at) {
	}

	record OrderView(UUID id, String number, String status, UUID supplierId, String supplierName, String supplierEmail,
			String supplierPhone, UUID warehouseId, String warehouseCode, String warehouseName, String currency,
			int leadTimeDays, LocalDate expectedOn, boolean late, Integer actualLeadTimeDays, Instant firstReceivedAt,
			String note, Person created, Person approved, Person sent, String sentVia, Person closed,
			String closeReason, BigDecimal total, BigDecimal receivedValue, List<LineView> lines,
			List<ReceiptView> receipts, boolean canEdit, boolean canApprove, String approvalNote, boolean canReopen,
			boolean canSend, boolean canCancel, boolean canClose, boolean canReceive) {
	}

	record LeadTime(UUID supplierId, String supplierName, int expectedDays, long orders, BigDecimal averageDays,
			Integer lastDays, long onTime) {
	}

	private static final Map<String, List<String>> FILTERS = Map.of(
			"OPEN", List.of("DRAFT", "APPROVED", "SENT", "PARTLY_RECEIVED"),
			"DRAFT", List.of("DRAFT"),
			"APPROVED", List.of("APPROVED"),
			"AWAITING", List.of("SENT", "PARTLY_RECEIVED"),
			"LATE", List.of("SENT", "PARTLY_RECEIVED"),
			"DONE", List.of("RECEIVED", "CLOSED", "CANCELLED"),
			"ALL", List.of("DRAFT", "APPROVED", "SENT", "PARTLY_RECEIVED", "RECEIVED", "CLOSED", "CANCELLED"));

	private final PurchaseOrderService service;
	private final JdbcClient jdbc;

	PurchaseOrderController(PurchaseOrderService service, JdbcClient jdbc) {
		this.service = service;
		this.jdbc = jdbc;
	}

	// ---- Reading ----

	@GetMapping("/api/v1/purchase-orders")
	PageResponse<OrderRow> list(CurrentMember member, @RequestParam(defaultValue = "OPEN") String status,
			@RequestParam(required = false) UUID supplier, @RequestParam(required = false) UUID warehouse,
			@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "25") int size) {
		List<String> statuses = FILTERS.get(status);
		if (statuses == null) {
			throw ApiException.badRequest("unknown_status", "Choose a status from the list.");
		}
		int limit = Math.clamp(size, 1, 100);
		String where = """
				FROM purchase_order o
				JOIN supplier s ON s.id = o.supplier_id
				JOIN warehouse w ON w.id = o.warehouse_id
				JOIN app_user u ON u.id = o.created_by
				WHERE o.organization_id = :org AND o.status IN (:statuses)
				  AND (:late = false OR o.expected_on < current_date)
				  AND (CAST(:supplier AS uuid) IS NULL OR o.supplier_id = :supplier)
				  AND (CAST(:warehouse AS uuid) IS NULL OR o.warehouse_id = :warehouse)
				  AND (:pattern = '%%' OR lower(o.number) LIKE :pattern ESCAPE '\\' OR lower(s.name) LIKE :pattern ESCAPE '\\')
				""";
		long total = jdbc.sql("SELECT count(*) " + where)
			.param("org", member.organizationId())
			.param("statuses", statuses)
			.param("late", status.equals("LATE"))
			.param("supplier", supplier)
			.param("warehouse", warehouse)
			.param("pattern", Text.likePattern(q))
			.query(Long.class)
			.single();
		List<OrderRow> items = jdbc.sql("""
				SELECT o.id, o.number, o.supplier_id, s.name AS supplier, w.code, o.status, o.currency, o.created_at,
				       u.full_name, o.expected_on,
				       (SELECT count(*) FROM purchase_order_line l WHERE l.purchase_order_id = o.id) AS lines,
				       (SELECT coalesce(sum(l.quantity * l.unit_price), 0) FROM purchase_order_line l
				        WHERE l.purchase_order_id = o.id) AS total
				""" + where + """
				 ORDER BY o.created_at DESC, o.number DESC LIMIT :limit OFFSET :offset
				""")
			.param("org", member.organizationId())
			.param("statuses", statuses)
			.param("late", status.equals("LATE"))
			.param("supplier", supplier)
			.param("warehouse", warehouse)
			.param("pattern", Text.likePattern(q))
			.param("limit", limit)
			.param("offset", Math.max(page, 0) * limit)
			.query((rs, n) -> {
				String st = rs.getString("status");
				LocalDate expected = rs.getObject("expected_on", LocalDate.class);
				return new OrderRow(rs.getObject("id", UUID.class), rs.getString("number"),
						rs.getObject("supplier_id", UUID.class), rs.getString("supplier"), rs.getString("code"), st,
						rs.getInt("lines"), money(rs.getBigDecimal("total")), rs.getString("currency"),
						rs.getTimestamp("created_at").toInstant(), rs.getString("full_name"), expected,
						late(st, expected));
			})
			.list();
		return new PageResponse<>(items, Math.max(page, 0), limit, total, (int) ((total + limit - 1) / limit));
	}

	@GetMapping("/api/v1/purchase-orders/summary")
	Summary summary(CurrentMember member) {
		Map<String, Object> row = jdbc.sql("""
				SELECT count(*) FILTER (WHERE o.status = 'DRAFT') AS drafts,
				       count(*) FILTER (WHERE o.status = 'APPROVED') AS approved,
				       count(*) FILTER (WHERE o.status IN ('SENT', 'PARTLY_RECEIVED')) AS awaiting,
				       count(*) FILTER (WHERE o.status IN ('SENT', 'PARTLY_RECEIVED') AND o.expected_on < current_date) AS late,
				       coalesce(sum((SELECT sum(greatest(l.quantity - l.received_quantity, 0) * l.unit_price)
				                     FROM purchase_order_line l WHERE l.purchase_order_id = o.id))
				                FILTER (WHERE o.status IN ('APPROVED', 'SENT', 'PARTLY_RECEIVED')), 0) AS open_value
				FROM purchase_order o WHERE o.organization_id = :org
				""").param("org", member.organizationId()).query().singleRow();
		String currency = jdbc.sql("SELECT default_currency FROM organization WHERE id = :org")
			.param("org", member.organizationId())
			.query(String.class)
			.single();
		return new Summary((Long) row.get("drafts"), (Long) row.get("approved"), (Long) row.get("awaiting"),
				(Long) row.get("late"), money((BigDecimal) row.get("open_value")), currency,
				member.can(Permission.EDIT_PURCHASE_ORDERS));
	}

	/**
	 * Expected against actual lead time for each supplier, over the orders that have had a
	 * delivery. On time means the first delivery came within the lead time the order expected.
	 */
	@GetMapping("/api/v1/purchase-orders/lead-times")
	List<LeadTime> leadTimes(CurrentMember member, @RequestParam(required = false) UUID supplier) {
		return jdbc.sql("""
				SELECT s.id, s.name, s.default_lead_time_days, count(o.id) AS orders,
				       round(avg(o.actual_lead_time_days), 1) AS average,
				       (SELECT o2.actual_lead_time_days FROM purchase_order o2
				        WHERE o2.supplier_id = s.id AND o2.actual_lead_time_days IS NOT NULL
				        ORDER BY o2.first_received_at DESC LIMIT 1) AS last,
				       count(o.id) FILTER (WHERE o.actual_lead_time_days <= o.lead_time_days) AS on_time
				FROM supplier s
				JOIN purchase_order o ON o.supplier_id = s.id AND o.actual_lead_time_days IS NOT NULL
				WHERE s.organization_id = :org AND (CAST(:supplier AS uuid) IS NULL OR s.id = :supplier)
				GROUP BY s.id, s.name, s.default_lead_time_days ORDER BY lower(s.name)
				""")
			.param("org", member.organizationId())
			.param("supplier", supplier)
			.query((rs, n) -> new LeadTime(rs.getObject("id", UUID.class), rs.getString("name"),
					rs.getInt("default_lead_time_days"), rs.getLong("orders"), rs.getBigDecimal("average"),
					(Integer) rs.getObject("last"), rs.getLong("on_time")))
			.list();
	}

	@GetMapping("/api/v1/purchase-orders/{id}")
	OrderView get(CurrentMember member, @PathVariable UUID id) {
		Map<String, Object> o = jdbc.sql("""
				SELECT o.*, s.name AS supplier_name, s.email AS supplier_email, s.phone AS supplier_phone,
				       w.code AS warehouse_code, w.name AS warehouse_name,
				       cu.full_name AS created_name, au.full_name AS approved_name, su.full_name AS sent_name,
				       xu.full_name AS closed_name
				FROM purchase_order o
				JOIN supplier s ON s.id = o.supplier_id
				JOIN warehouse w ON w.id = o.warehouse_id
				JOIN app_user cu ON cu.id = o.created_by
				LEFT JOIN app_user au ON au.id = o.approved_by
				LEFT JOIN app_user su ON su.id = o.sent_by
				LEFT JOIN app_user xu ON xu.id = o.closed_by
				WHERE o.id = :id AND o.organization_id = :org
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Purchase order"));
		List<LineView> lines = jdbc.sql("""
				SELECT l.*, p.sku, p.name, p.unit, sp.supplier_sku
				FROM purchase_order_line l
				JOIN product p ON p.id = l.product_id
				LEFT JOIN supplier_product sp ON sp.product_id = l.product_id AND sp.supplier_id = :supplier
				WHERE l.purchase_order_id = :id ORDER BY l.line_no
				""")
			.param("id", id)
			.param("supplier", o.get("supplier_id"))
			.query((rs, n) -> {
				BigDecimal quantity = rs.getBigDecimal("quantity");
				BigDecimal received = rs.getBigDecimal("received_quantity");
				return new LineView(rs.getObject("id", UUID.class), rs.getInt("line_no"),
						rs.getObject("product_id", UUID.class), rs.getString("sku"), rs.getString("name"),
						rs.getString("unit"), rs.getString("supplier_sku"), quantity, rs.getBigDecimal("unit_price"),
						received, quantity.subtract(received).max(BigDecimal.ZERO),
						money(quantity.multiply(rs.getBigDecimal("unit_price"))),
						rs.getObject("recommendation_id", UUID.class));
			})
			.list();
		Map<UUID, List<ReceiptLineView>> receiptLines = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT gl.receipt_id, gl.line_id, p.sku, gl.quantity, gl.movement_id
				FROM goods_receipt_line gl
				JOIN purchase_order_line l ON l.id = gl.line_id
				JOIN product p ON p.id = l.product_id
				WHERE l.purchase_order_id = :id ORDER BY l.line_no
				""")
			.param("id", id)
			.query((rs, n) -> receiptLines.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
				.add(new ReceiptLineView(rs.getObject(2, UUID.class), rs.getString(3), rs.getBigDecimal(4),
						rs.getObject(5, UUID.class))))
			.list();
		List<ReceiptView> receipts = jdbc.sql("""
				SELECT r.id, r.received_at, u.full_name, r.delivery_note, r.note
				FROM goods_receipt r JOIN app_user u ON u.id = r.received_by
				WHERE r.purchase_order_id = :id ORDER BY r.received_at
				""")
			.param("id", id)
			.query((rs, n) -> {
				UUID receiptId = rs.getObject(1, UUID.class);
				return new ReceiptView(receiptId, rs.getTimestamp(2).toInstant(), rs.getString(3), rs.getString(4),
						rs.getString(5), receiptLines.getOrDefault(receiptId, List.of()));
			})
			.list();

		String status = (String) o.get("status");
		LocalDate expected = o.get("expected_on") == null ? null : ((java.sql.Date) o.get("expected_on")).toLocalDate();
		BigDecimal total = lines.stream().map(LineView::total).reduce(BigDecimal.ZERO, BigDecimal::add);
		BigDecimal receivedValue = money(lines.stream()
			.map(l -> l.received().multiply(l.unitPrice()))
			.reduce(BigDecimal.ZERO, BigDecimal::add));
		boolean edit = member.can(Permission.EDIT_PURCHASE_ORDERS);
		boolean own = member.userId().equals(o.get("created_by"));
		boolean draft = status.equals("DRAFT");
		boolean canApprove = draft && member.can(Permission.APPROVE_PURCHASE_ORDERS) && (!own || member.role() == Role.OWNER);
		String approvalNote = !draft ? null
				: canApprove ? (own ? "You drafted this order. As the owner you may approve it yourself; it is recorded." : null)
						: own && member.can(Permission.APPROVE_PURCHASE_ORDERS)
								? "You drafted this order, so someone else must approve it."
								: "Waiting for approval by an inventory manager or the owner.";
		return new OrderView(id, (String) o.get("number"), status, (UUID) o.get("supplier_id"),
				(String) o.get("supplier_name"), (String) o.get("supplier_email"), (String) o.get("supplier_phone"),
				(UUID) o.get("warehouse_id"), (String) o.get("warehouse_code"), (String) o.get("warehouse_name"),
				(String) o.get("currency"), (Integer) o.get("lead_time_days"), expected, late(status, expected),
				(Integer) o.get("actual_lead_time_days"), instant(o.get("first_received_at")), (String) o.get("note"),
				person(o, "created"), person(o, "approved"), person(o, "sent"), (String) o.get("sent_via"),
				person(o, "closed"), (String) o.get("close_reason"), money(total), receivedValue, lines, receipts,
				edit && draft, canApprove, approvalNote, edit && status.equals("APPROVED"),
				edit && status.equals("APPROVED"), edit && List.of("DRAFT", "APPROVED", "SENT").contains(status),
				edit && status.equals("PARTLY_RECEIVED"),
				member.can(Permission.RECEIVE_GOODS) && List.of("SENT", "PARTLY_RECEIVED").contains(status));
	}

	// ---- Changing ----

	@PostMapping("/api/v1/purchase-orders")
	@ResponseStatus(HttpStatus.CREATED)
	OrderView create(CurrentMember member, @Valid @RequestBody OrderRequest body) {
		return get(member, service.create(member, body));
	}

	@PutMapping("/api/v1/purchase-orders/{id}")
	OrderView update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody OrderRequest body) {
		service.update(member, id, body);
		return get(member, id);
	}

	@PostMapping("/api/v1/purchase-orders/from-recommendations")
	@ResponseStatus(HttpStatus.CREATED)
	Created fromRecommendations(CurrentMember member, @Valid @RequestBody FromRecommendationsRequest body) {
		List<UUID> ids = service.fromRecommendations(member, body.runId());
		return new Created(jdbc.sql("""
				SELECT o.id, o.number, o.supplier_id, s.name, w.code, o.status, o.currency, o.created_at, u.full_name,
				       o.expected_on,
				       (SELECT count(*) FROM purchase_order_line l WHERE l.purchase_order_id = o.id) AS lines,
				       (SELECT sum(l.quantity * l.unit_price) FROM purchase_order_line l WHERE l.purchase_order_id = o.id) AS total
				FROM purchase_order o JOIN supplier s ON s.id = o.supplier_id JOIN warehouse w ON w.id = o.warehouse_id
				JOIN app_user u ON u.id = o.created_by
				WHERE o.id IN (:ids) ORDER BY o.number
				""")
			.param("ids", ids)
			.query((rs, n) -> new OrderRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
					rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt("lines"), money(rs.getBigDecimal("total")),
					rs.getString(7), rs.getTimestamp(8).toInstant(), rs.getString(9), null, false))
			.list());
	}

	@PostMapping("/api/v1/purchase-orders/{id}/approve")
	OrderView approve(CurrentMember member, @PathVariable UUID id) {
		service.approve(member, id);
		return get(member, id);
	}

	@PostMapping("/api/v1/purchase-orders/{id}/reopen")
	OrderView reopen(CurrentMember member, @PathVariable UUID id) {
		service.reopen(member, id);
		return get(member, id);
	}

	@PostMapping("/api/v1/purchase-orders/{id}/send")
	OrderView send(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody SendRequest body) {
		service.send(member, id, body.sentVia());
		return get(member, id);
	}

	@PostMapping("/api/v1/purchase-orders/{id}/cancel")
	OrderView cancel(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ReasonRequest body) {
		service.cancel(member, id, body.reason());
		return get(member, id);
	}

	@PostMapping("/api/v1/purchase-orders/{id}/close")
	OrderView close(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ReasonRequest body) {
		service.close(member, id, body.reason());
		return get(member, id);
	}

	@PostMapping("/api/v1/purchase-orders/{id}/receipts")
	@ResponseStatus(HttpStatus.CREATED)
	OrderView receive(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ReceiptRequest body) {
		service.receive(member, id, body);
		return get(member, id);
	}

	// ---- Helpers ----

	/** Sent or partly received, and the expected date has passed. */
	static boolean late(String status, LocalDate expected) {
		return expected != null && (status.equals("SENT") || status.equals("PARTLY_RECEIVED"))
				&& expected.isBefore(LocalDate.now(java.time.ZoneOffset.UTC));
	}

	private static Person person(Map<String, Object> row, String what) {
		Object at = row.get(what + "_at");
		return at == null ? null : new Person((String) row.get(what + "_name"), instant(at));
	}

	private static Instant instant(Object value) {
		return value == null ? null : ((Timestamp) value).toInstant();
	}

	private static BigDecimal money(BigDecimal value) {
		return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
	}
}
