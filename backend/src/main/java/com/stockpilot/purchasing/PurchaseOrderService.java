package com.stockpilot.purchasing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.identity.Role;
import com.stockpilot.inventory.Ledger;
import com.stockpilot.inventory.MovementType;
import com.stockpilot.purchasing.PurchaseOrderController.LineRequest;
import com.stockpilot.purchasing.PurchaseOrderController.OrderRequest;
import com.stockpilot.purchasing.PurchaseOrderController.ReceiptRequest;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.Text;

/**
 * Purchase orders from draft to delivery. A draft is approved by someone other than the person
 * who drafted it (the owner excepted), marked as sent, then received in one or more parts. Each
 * receipt posts to the stock ledger at the order's price, which moves the average cost.
 */
@Service
class PurchaseOrderService {

	/** Up to this share more than ordered may be received; beyond it needs a new order. */
	static final BigDecimal OVER_RECEIPT_ALLOWANCE = new BigDecimal("1.1");

	/** A line ready to save: checked, with the suggestion it came from if any. */
	record Line(UUID productId, String sku, BigDecimal quantity, BigDecimal unitPrice, UUID recommendationId) {
	}

	private record Order(UUID id, String number, String status, UUID supplierId, UUID warehouseId, UUID createdBy) {
	}

	private final JdbcClient jdbc;
	private final Ledger ledger;
	private final AuditLog audit;

	PurchaseOrderService(JdbcClient jdbc, Ledger ledger, AuditLog audit) {
		this.jdbc = jdbc;
		this.ledger = ledger;
		this.audit = audit;
	}

	// ---- Drafting ----

	@Transactional
	UUID create(CurrentMember member, OrderRequest body) {
		member.require(Permission.EDIT_PURCHASE_ORDERS);
		if (body.idempotencyKey() == null || body.idempotencyKey().length() < 8) {
			throw ApiException.badRequest("idempotency_key_required", "Reload the page and try again.");
		}
		UUID existing = jdbc.sql("SELECT id FROM purchase_order WHERE organization_id = :org AND idempotency_key = :key")
			.param("org", member.organizationId())
			.param("key", body.idempotencyKey())
			.query(UUID.class)
			.optional()
			.orElse(null);
		if (existing != null) {
			return existing;
		}
		List<Line> lines = lines(member, body.lines(), Map.of());
		return insert(member, body.supplierId(), body.warehouseId(), Text.clean(body.note()), lines,
				body.idempotencyKey(), null);
	}

	@Transactional
	void update(CurrentMember member, UUID id, OrderRequest body) {
		member.require(Permission.EDIT_PURCHASE_ORDERS);
		Order order = lock(member, id);
		requireStatus(order, "DRAFT", "not_draft",
				"Only drafts can be changed. Move it back to draft first, or cancel it and draft a new one.");
		checkSupplier(member, body.supplierId());
		checkWarehouse(member, body.warehouseId());
		// Lines keep the suggestion they came from while their product stays on the order.
		Map<UUID, UUID> links = new HashMap<>();
		jdbc.sql("SELECT product_id, recommendation_id FROM purchase_order_line WHERE purchase_order_id = :id AND recommendation_id IS NOT NULL")
			.param("id", id)
			.query((rs, n) -> links.put(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)))
			.list();
		List<Line> lines = lines(member, body.lines(), links);
		jdbc.sql("DELETE FROM purchase_order_line WHERE purchase_order_id = :id").param("id", id).update();
		int leadTime = leadTime(member, body.supplierId(), lines);
		jdbc.sql("""
				UPDATE purchase_order SET supplier_id = :supplier, warehouse_id = :warehouse, note = :note,
				       lead_time_days = :lead, updated_at = now(), version = version + 1
				WHERE id = :id
				""")
			.param("supplier", body.supplierId())
			.param("warehouse", body.warehouseId())
			.param("note", Text.clean(body.note()))
			.param("lead", leadTime)
			.param("id", id)
			.update();
		insertLines(member, id, lines);
		Map<String, Object> details = summary(order.number(), lines);
		audit.record(member.organizationId(), member.userId(), "purchase_order.updated", "purchase_order", id, details);
	}

	/**
	 * Turns the accepted and changed suggestions of the latest calculation into draft orders, one
	 * for each supplier and warehouse. Suggestions already on an order are left out, so running
	 * it twice creates nothing new.
	 */
	@Transactional
	List<UUID> fromRecommendations(CurrentMember member, UUID runId) {
		member.require(Permission.EDIT_PURCHASE_ORDERS);
		UUID latest = jdbc.sql("SELECT id FROM replenishment_run WHERE organization_id = :org ORDER BY created_at DESC LIMIT 1")
			.param("org", member.organizationId())
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("Calculation"));
		if (!latest.equals(runId)) {
			throw ApiException.conflict("superseded",
					"A newer calculation has replaced this one. Order from the latest suggestions instead.");
		}
		record Pick(UUID id, UUID productId, String sku, UUID supplierId, UUID warehouseId, BigDecimal quantity,
				BigDecimal unitPrice) {
		}
		List<Pick> picks = jdbc.sql("""
				SELECT r.id, r.product_id, p.sku, r.supplier_id, r.warehouse_id, r.final_quantity,
				       coalesce(r.unit_price, sp.unit_price, p.unit_cost, 0) AS price
				FROM reorder_recommendation r
				JOIN product p ON p.id = r.product_id
				LEFT JOIN supplier_product sp ON sp.supplier_id = r.supplier_id AND sp.product_id = r.product_id
				WHERE r.run_id = :run AND r.organization_id = :org AND r.status = 'ORDER'
				  AND r.decision IN ('ACCEPTED', 'OVERRIDDEN') AND r.final_quantity > 0 AND r.supplier_id IS NOT NULL
				  AND NOT EXISTS (SELECT 1 FROM purchase_order_line l WHERE l.recommendation_id = r.id)
				ORDER BY r.supplier_id, r.warehouse_id, lower(p.sku)
				FOR UPDATE OF r
				""")
			.param("run", runId)
			.param("org", member.organizationId())
			.query((rs, n) -> new Pick(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class),
					rs.getString("sku"), rs.getObject("supplier_id", UUID.class),
					rs.getObject("warehouse_id", UUID.class), rs.getBigDecimal("final_quantity"),
					rs.getBigDecimal("price").setScale(4, RoundingMode.HALF_UP)))
			.list();
		if (picks.isEmpty()) {
			throw ApiException.conflict("nothing_to_order",
					"There are no accepted or changed suggestions waiting to be ordered.");
		}
		Map<String, List<Line>> groups = new LinkedHashMap<>();
		for (Pick p : picks) {
			groups.computeIfAbsent(p.supplierId() + "|" + p.warehouseId(), k -> new ArrayList<>())
				.add(new Line(p.productId(), p.sku(), p.quantity(), p.unitPrice(), p.id()));
		}
		List<UUID> created = new ArrayList<>();
		for (var group : groups.entrySet()) {
			String[] key = group.getKey().split("\\|");
			created.add(insert(member, UUID.fromString(key[0]), UUID.fromString(key[1]), null, group.getValue(),
					UUID.randomUUID().toString(), "reorder suggestions"));
		}
		return created;
	}

	// ---- Approving and sending ----

	@Transactional
	void approve(CurrentMember member, UUID id) {
		member.require(Permission.APPROVE_PURCHASE_ORDERS);
		Order order = lock(member, id);
		requireStatus(order, "DRAFT", "not_draft", "Only drafts wait for approval.");
		boolean own = order.createdBy().equals(member.userId());
		if (own && member.role() != Role.OWNER) {
			throw ApiException.conflict("separation_of_duties",
					"You drafted this order, so someone else must approve it.");
		}
		jdbc.sql("""
				UPDATE purchase_order SET status = 'APPROVED', approved_by = :user, approved_at = now(),
				       updated_at = now(), version = version + 1
				WHERE id = :id
				""").param("user", member.userId()).param("id", id).update();
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("number", order.number());
		if (own) {
			details.put("ownOrder", true);
		}
		audit.record(member.organizationId(), member.userId(), "purchase_order.approved", "purchase_order", id, details);
	}

	/** An approved order goes back to draft, for example to change it before it is sent. */
	@Transactional
	void reopen(CurrentMember member, UUID id) {
		member.require(Permission.EDIT_PURCHASE_ORDERS);
		Order order = lock(member, id);
		requireStatus(order, "APPROVED", "not_approved", "Only approved orders that haven't been sent can go back to draft.");
		jdbc.sql("""
				UPDATE purchase_order SET status = 'DRAFT', approved_by = NULL, approved_at = NULL, updated_at = now(),
				       version = version + 1
				WHERE id = :id
				""").param("id", id).update();
		audit.record(member.organizationId(), member.userId(), "purchase_order.reopened", "purchase_order", id,
				Map.of("number", order.number()));
	}

	@Transactional
	void send(CurrentMember member, UUID id, String sentVia) {
		member.require(Permission.EDIT_PURCHASE_ORDERS);
		Order order = lock(member, id);
		requireStatus(order, "APPROVED", "not_approved", "An order is approved before it is sent.");
		jdbc.sql("""
				UPDATE purchase_order SET status = 'SENT', sent_by = :user, sent_at = now(), sent_via = :via,
				       expected_on = CAST(now() AS date) + lead_time_days, updated_at = now(), version = version + 1
				WHERE id = :id
				""").param("user", member.userId()).param("via", Text.clean(sentVia)).param("id", id).update();
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("number", order.number());
		if (Text.clean(sentVia) != null) {
			details.put("via", Text.clean(sentVia));
		}
		audit.record(member.organizationId(), member.userId(), "purchase_order.sent", "purchase_order", id, details);
	}

	// ---- Ending early ----

	/**
	 * Cancels an order nothing has been received against. Its lines let go of their suggestions,
	 * so they can be ordered again.
	 */
	@Transactional
	void cancel(CurrentMember member, UUID id, String reason) {
		member.require(Permission.EDIT_PURCHASE_ORDERS);
		Order order = lock(member, id);
		if (!Set.of("DRAFT", "APPROVED", "SENT").contains(order.status())) {
			throw ApiException.conflict("cannot_cancel", order.status().equals("PARTLY_RECEIVED")
					? "Goods have already arrived against this order. Close it instead, so the rest is no longer expected."
					: "This order is already finished.");
		}
		String clean = requireReason(reason);
		jdbc.sql("UPDATE purchase_order_line SET recommendation_id = NULL WHERE purchase_order_id = :id")
			.param("id", id)
			.update();
		finish(member, id, "CANCELLED", clean);
		audit.record(member.organizationId(), member.userId(), "purchase_order.cancelled", "purchase_order", id,
				Map.of("number", order.number(), "reason", clean));
	}

	/** Closes a partly received order: the rest is no longer expected. */
	@Transactional
	void close(CurrentMember member, UUID id, String reason) {
		member.require(Permission.EDIT_PURCHASE_ORDERS);
		Order order = lock(member, id);
		requireStatus(order, "PARTLY_RECEIVED", "cannot_close",
				"Only partly received orders are closed. Cancel an order nothing has arrived against.");
		String clean = requireReason(reason);
		finish(member, id, "CLOSED", clean);
		audit.record(member.organizationId(), member.userId(), "purchase_order.closed", "purchase_order", id,
				Map.of("number", order.number(), "reason", clean));
	}

	// ---- Receiving ----

	/**
	 * Records one delivery. Each line posts a receipt to the ledger at the order's price. Up to 10%
	 * more than ordered is accepted; the order is received once every line has arrived in full.
	 */
	@Transactional
	UUID receive(CurrentMember member, UUID id, ReceiptRequest body) {
		member.require(Permission.RECEIVE_GOODS);
		UUID existing = jdbc.sql("SELECT id FROM goods_receipt WHERE organization_id = :org AND idempotency_key = :key")
			.param("org", member.organizationId())
			.param("key", body.idempotencyKey())
			.query(UUID.class)
			.optional()
			.orElse(null);
		if (existing != null) {
			return existing;
		}
		Order order = lock(member, id);
		if (!Set.of("SENT", "PARTLY_RECEIVED").contains(order.status())) {
			throw ApiException.conflict("not_receivable", switch (order.status()) {
				case "DRAFT", "APPROVED" -> "Mark the order as sent before receiving goods against it.";
				default -> "This order is finished, so nothing more can be received against it.";
			});
		}
		record Open(UUID productId, String sku, String unit, BigDecimal quantity, BigDecimal received,
				BigDecimal unitPrice) {
		}
		Map<UUID, Open> open = new HashMap<>();
		jdbc.sql("""
				SELECT l.id, l.product_id, p.sku, p.unit, l.quantity, l.received_quantity, l.unit_price
				FROM purchase_order_line l JOIN product p ON p.id = l.product_id
				WHERE l.purchase_order_id = :id FOR UPDATE OF l
				""")
			.param("id", id)
			.query((rs, n) -> open.put(rs.getObject(1, UUID.class), new Open(rs.getObject(2, UUID.class),
					rs.getString(3), rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7))))
			.list();

		UUID receiptId = UUID.randomUUID();
		Instant now = Instant.now();
		jdbc.sql("""
				INSERT INTO goods_receipt (id, organization_id, purchase_order_id, delivery_note, note, idempotency_key,
				                           received_by, received_at)
				VALUES (:id, :org, :order, :deliveryNote, :note, :key, :user, :now)
				""")
			.param("id", receiptId)
			.param("org", member.organizationId())
			.param("order", id)
			.param("deliveryNote", Text.clean(body.deliveryNote()))
			.param("note", Text.clean(body.note()))
			.param("key", body.idempotencyKey())
			.param("user", member.userId())
			.param("now", Timestamp.from(now))
			.update();

		Set<UUID> seen = new HashSet<>();
		List<String> received = new ArrayList<>();
		for (int i = 0; i < body.lines().size(); i++) {
			var item = body.lines().get(i);
			String field = "lines[" + i + "].quantity";
			Open line = open.get(item.lineId());
			if (line == null || !seen.add(item.lineId())) {
				throw ApiException.badRequest("unknown_line", "Receive against the lines of this order.");
			}
			BigDecimal quantity = item.quantity();
			if (quantity.signum() == 0) {
				continue;
			}
			int decimals = "KG".equals(line.unit()) || "L".equals(line.unit()) ? 3 : 0;
			if (quantity.signum() < 0 || quantity.stripTrailingZeros().scale() > decimals) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_quantity", field,
						decimals == 0 ? "Use a whole number of 0 or more." : "Use 0 or more, with at most 3 decimal places.");
			}
			BigDecimal after = line.received().add(quantity);
			BigDecimal limit = line.quantity().multiply(OVER_RECEIPT_ALLOWANCE);
			if (after.compareTo(limit) > 0) {
				throw ApiException.field(HttpStatus.CONFLICT, "over_received", field,
						"That would make " + plain(after) + " received of " + plain(line.quantity()) + " ordered. Up to 10% "
								+ "more than ordered can be received; raise a new order for the rest.");
			}
			Ledger.Posted posted = ledger.post(new Ledger.Posting(member.organizationId(), member.userId(),
					line.productId(), order.warehouseId(), null, MovementType.RECEIPT, quantity, line.unitPrice(), null,
					reference(order.number(), body.deliveryNote()), null, null, null, null, null, BigDecimal.ZERO,
					false));
			jdbc.sql("""
					INSERT INTO goods_receipt_line (organization_id, receipt_id, line_id, quantity, movement_id)
					VALUES (:org, :receipt, :line, :quantity, :movement)
					""")
				.param("org", member.organizationId())
				.param("receipt", receiptId)
				.param("line", item.lineId())
				.param("quantity", quantity)
				.param("movement", posted.movementId())
				.update();
			jdbc.sql("UPDATE purchase_order_line SET received_quantity = :after WHERE id = :id")
				.param("after", after)
				.param("id", item.lineId())
				.update();
			open.put(item.lineId(), new Open(line.productId(), line.sku(), line.unit(), line.quantity(), after,
					line.unitPrice()));
			received.add(line.sku() + " " + plain(quantity));
		}
		if (received.isEmpty()) {
			throw ApiException.badRequest("nothing_received", "Enter the quantity that arrived on at least one line.");
		}
		boolean complete = open.values().stream().allMatch(l -> l.received().compareTo(l.quantity()) >= 0);
		jdbc.sql("""
				UPDATE purchase_order SET status = :status,
				       first_received_at = coalesce(first_received_at, CAST(:now AS timestamptz)),
				       actual_lead_time_days = coalesce(actual_lead_time_days,
				           greatest(0, CAST(:now AS date) - CAST(sent_at AS date))),
				       closed_at = CASE WHEN :status = 'RECEIVED' THEN CAST(:now AS timestamptz) END,
				       closed_by = CASE WHEN :status = 'RECEIVED' THEN CAST(:user AS uuid) END,
				       updated_at = :now, version = version + 1
				WHERE id = :id
				""")
			.param("status", complete ? "RECEIVED" : "PARTLY_RECEIVED")
			.param("now", Timestamp.from(now))
			.param("user", member.userId())
			.param("id", id)
			.update();
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("number", order.number());
		details.put("received", String.join(", ", received));
		details.put("complete", complete);
		audit.record(member.organizationId(), member.userId(), "purchase_order.received", "purchase_order", id, details);
		return receiptId;
	}

	// ---- Shared ----

	private UUID insert(CurrentMember member, UUID supplierId, UUID warehouseId, String note, List<Line> lines,
			String key, String source) {
		checkSupplier(member, supplierId);
		checkWarehouse(member, warehouseId);
		Map<String, Object> org = jdbc.sql("SELECT purchase_order_prefix, default_currency FROM organization WHERE id = :org")
			.param("org", member.organizationId())
			.query()
			.singleRow();
		int sequence = jdbc.sql("""
				INSERT INTO purchase_order_sequence (organization_id, next_value) VALUES (:org, 2)
				ON CONFLICT (organization_id) DO UPDATE SET next_value = purchase_order_sequence.next_value + 1
				RETURNING next_value - 1
				""").param("org", member.organizationId()).query(Integer.class).single();
		String number = org.get("purchase_order_prefix") + String.format("%05d", sequence);
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO purchase_order (id, organization_id, number, supplier_id, warehouse_id, status, currency,
				                            lead_time_days, note, idempotency_key, created_by, created_at, updated_at)
				VALUES (:id, :org, :number, :supplier, :warehouse, 'DRAFT', :currency, :lead, :note, :key, :user, now(), now())
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.param("number", number)
			.param("supplier", supplierId)
			.param("warehouse", warehouseId)
			.param("currency", org.get("default_currency"))
			.param("lead", leadTime(member, supplierId, lines))
			.param("note", note)
			.param("key", key)
			.param("user", member.userId())
			.update();
		insertLines(member, id, lines);
		Map<String, Object> details = summary(number, lines);
		if (source != null) {
			details.put("from", source);
		}
		audit.record(member.organizationId(), member.userId(), "purchase_order.created", "purchase_order", id, details);
		return id;
	}

	private void insertLines(CurrentMember member, UUID orderId, List<Line> lines) {
		int n = 0;
		for (Line line : lines) {
			jdbc.sql("""
					INSERT INTO purchase_order_line (id, organization_id, purchase_order_id, line_no, product_id, quantity,
					                                 unit_price, recommendation_id)
					VALUES (:id, :org, :order, :no, :product, :quantity, :price, :recommendation)
					""")
				.param("id", UUID.randomUUID())
				.param("org", member.organizationId())
				.param("order", orderId)
				.param("no", ++n)
				.param("product", line.productId())
				.param("quantity", line.quantity())
				.param("price", line.unitPrice())
				.param("recommendation", line.recommendationId())
				.update();
		}
	}

	/** Checks each line: a product in this organisation, a quantity its unit allows, each product once. */
	private List<Line> lines(CurrentMember member, List<LineRequest> requests, Map<UUID, UUID> links) {
		List<Line> lines = new ArrayList<>();
		Set<UUID> seen = new HashSet<>();
		for (int i = 0; i < requests.size(); i++) {
			LineRequest r = requests.get(i);
			Map<String, Object> product = jdbc.sql("""
					SELECT sku, unit, archived_at IS NOT NULL AS archived FROM product WHERE id = :id AND organization_id = :org
					""")
				.param("id", r.productId())
				.param("org", member.organizationId())
				.query()
				.listOfRows()
				.stream()
				.findFirst()
				.orElseThrow(() -> ApiException.badRequest("unknown_product", "Choose products from the list."));
			String sku = (String) product.get("sku");
			if ((Boolean) product.get("archived")) {
				throw ApiException.field(HttpStatus.CONFLICT, "product_archived", "lines[" + i + "].productId",
						sku + " is archived. Restore it before ordering it.");
			}
			if (!seen.add(r.productId())) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "duplicate_product", "lines[" + i + "].productId",
						sku + " is on the order twice. Use one line with the total quantity.");
			}
			String unit = (String) product.get("unit");
			int decimals = "KG".equals(unit) || "L".equals(unit) ? 3 : 0;
			if (r.quantity().signum() <= 0 || r.quantity().stripTrailingZeros().scale() > decimals) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_quantity", "lines[" + i + "].quantity",
						decimals == 0 ? "Use a whole number above 0." : "Use a quantity above 0, with at most 3 decimal places.");
			}
			lines.add(new Line(r.productId(), sku, r.quantity().setScale(3, RoundingMode.UNNECESSARY),
					r.unitPrice().setScale(4, RoundingMode.HALF_UP), links.get(r.productId())));
		}
		return lines;
	}

	/** The longest lead time among the lines, from this supplier's terms or its default. */
	private int leadTime(CurrentMember member, UUID supplierId, List<Line> lines) {
		return jdbc.sql("""
				SELECT greatest(max(sp.lead_time_days), s.default_lead_time_days)
				FROM supplier s LEFT JOIN supplier_product sp ON sp.supplier_id = s.id AND sp.product_id IN (:products)
				WHERE s.id = :supplier AND s.organization_id = :org GROUP BY s.default_lead_time_days
				""")
			.param("products", lines.stream().map(Line::productId).toList())
			.param("supplier", supplierId)
			.param("org", member.organizationId())
			.query(Integer.class)
			.single();
	}

	private void checkSupplier(CurrentMember member, UUID supplierId) {
		Boolean archived = jdbc.sql("SELECT archived_at IS NOT NULL FROM supplier WHERE id = :id AND organization_id = :org")
			.param("id", supplierId)
			.param("org", member.organizationId())
			.query(Boolean.class)
			.optional()
			.orElseThrow(() -> ApiException.field(HttpStatus.BAD_REQUEST, "unknown_supplier", "supplierId",
					"Choose a supplier from the list."));
		if (archived) {
			throw ApiException.field(HttpStatus.CONFLICT, "supplier_archived", "supplierId",
					"This supplier is archived. Restore it before ordering from it.");
		}
	}

	private void checkWarehouse(CurrentMember member, UUID warehouseId) {
		Boolean archived = jdbc.sql("SELECT archived_at IS NOT NULL FROM warehouse WHERE id = :id AND organization_id = :org")
			.param("id", warehouseId)
			.param("org", member.organizationId())
			.query(Boolean.class)
			.optional()
			.orElseThrow(() -> ApiException.field(HttpStatus.BAD_REQUEST, "unknown_warehouse", "warehouseId",
					"Choose a warehouse from the list."));
		if (archived) {
			throw ApiException.field(HttpStatus.CONFLICT, "warehouse_archived", "warehouseId",
					"This warehouse is archived. Choose another one.");
		}
	}

	private Order lock(CurrentMember member, UUID id) {
		return jdbc.sql("""
				SELECT id, number, status, supplier_id, warehouse_id, created_by FROM purchase_order
				WHERE id = :id AND organization_id = :org FOR UPDATE
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query((rs, n) -> new Order(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
					rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getObject(6, UUID.class)))
			.optional()
			.orElseThrow(() -> ApiException.notFound("Purchase order"));
	}

	private void finish(CurrentMember member, UUID id, String status, String reason) {
		jdbc.sql("""
				UPDATE purchase_order SET status = :status, closed_by = :user, closed_at = now(), close_reason = :reason,
				       updated_at = now(), version = version + 1
				WHERE id = :id
				""").param("status", status).param("user", member.userId()).param("reason", reason).param("id", id).update();
	}

	private static void requireStatus(Order order, String status, String code, String message) {
		if (!order.status().equals(status)) {
			throw ApiException.conflict(code, message);
		}
	}

	private static String requireReason(String reason) {
		String clean = Text.clean(reason);
		if (clean == null) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "reason_required", "reason", "Say why. It is kept with the order.");
		}
		return clean;
	}

	private static Map<String, Object> summary(String number, List<Line> lines) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("number", number);
		details.put("lines", lines.size());
		details.put("total", lines.stream()
			.map(l -> l.quantity().multiply(l.unitPrice()))
			.reduce(BigDecimal.ZERO, BigDecimal::add)
			.setScale(2, RoundingMode.HALF_UP)
			.toPlainString());
		return details;
	}

	private static String reference(String number, String deliveryNote) {
		String note = Text.clean(deliveryNote);
		String reference = note == null ? number : number + " · " + note;
		return reference.length() <= 60 ? reference : reference.substring(0, 60);
	}

	static String plain(BigDecimal value) {
		return value.stripTrailingZeros().toPlainString();
	}
}
