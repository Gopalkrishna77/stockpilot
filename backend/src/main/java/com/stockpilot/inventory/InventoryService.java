package com.stockpilot.inventory;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.inventory.InventoryController.AdjustmentRequest;
import com.stockpilot.inventory.InventoryController.MovementRequest;
import com.stockpilot.inventory.InventoryController.ReservationRequest;
import com.stockpilot.inventory.InventoryController.TransferRequest;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.Text;

/**
 * Everything that changes stock: receipts, shipments, returns, adjustments, reversals,
 * transfers and reservations. Each request carries a key chosen by the browser, so sending it
 * twice (a double click, a retry) records it once.
 */
@Service
class InventoryService {

	private final Ledger ledger;
	private final JdbcClient jdbc;
	private final AuditLog audit;

	InventoryService(Ledger ledger, JdbcClient jdbc, AuditLog audit) {
		this.ledger = ledger;
		this.jdbc = jdbc;
		this.audit = audit;
	}

	// ---- Single movements ----

	@Transactional
	UUID receive(CurrentMember member, MovementRequest body) {
		member.require(Permission.RECORD_MOVEMENTS);
		return once(member, body.idempotencyKey(), () -> post(member, body, MovementType.RECEIPT,
				quantity(member, body.productId(), body.quantity()), body.unitCost(), null, null, BigDecimal.ZERO, false));
	}

	@Transactional
	UUID ship(CurrentMember member, MovementRequest body) {
		member.require(Permission.RECORD_MOVEMENTS);
		return once(member, body.idempotencyKey(), () -> {
			BigDecimal quantity = quantity(member, body.productId(), body.quantity());
			if (body.reservationId() == null) {
				return post(member, body, MovementType.SHIPMENT, quantity.negate(), null, null, null, BigDecimal.ZERO,
						false);
			}
			Map<String, Object> reservation = lockReservation(member, body.reservationId());
			if (!reservation.get("product_id").equals(body.productId())
					|| !reservation.get("warehouse_id").equals(body.warehouseId())) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "reservation_mismatch", "reservationId",
						"That reservation is for another product or warehouse.");
			}
			BigDecimal remaining = (BigDecimal) reservation.get("remaining");
			if (quantity.compareTo(remaining) > 0) {
				throw ApiException.field(HttpStatus.CONFLICT, "more_than_reserved", "quantity",
						"Only " + remaining.stripTrailingZeros().toPlainString() + " are still reserved for "
								+ reservation.get("reference") + ".");
			}
			UUID id = post(member, body, MovementType.SHIPMENT, quantity.negate(), null, null, body.reservationId(),
					quantity.negate(), true);
			BigDecimal left = remaining.subtract(quantity);
			jdbc.sql("""
					UPDATE reservation SET remaining = :left, version = version + 1,
					       status = CASE WHEN :left = 0 THEN 'FULFILLED' ELSE status END,
					       closed_at = CASE WHEN :left = 0 THEN now() ELSE closed_at END
					WHERE id = :id
					""").param("left", left).param("id", body.reservationId()).update();
			return id;
		});
	}

	@Transactional
	UUID customerReturn(CurrentMember member, MovementRequest body) {
		member.require(Permission.RECORD_MOVEMENTS);
		return once(member, body.idempotencyKey(), () -> post(member, body, MovementType.RETURN,
				quantity(member, body.productId(), body.quantity()), body.unitCost(), null, null, BigDecimal.ZERO, false));
	}

	/**
	 * Corrects stock after a count or a loss. Give either the counted quantity, and the
	 * difference is worked out, or the change itself (negative for a loss).
	 */
	@Transactional
	UUID adjust(CurrentMember member, AdjustmentRequest body) {
		member.require(Permission.ADJUST_STOCK);
		return once(member, body.idempotencyKey(), () -> {
			if ((body.countedQuantity() == null) == (body.change() == null)) {
				throw ApiException.badRequest("count_or_change", "Give either the counted quantity or the change.");
			}
			BigDecimal change;
			if (body.countedQuantity() != null) {
				BigDecimal counted = checkedDecimals(member, body.productId(), body.countedQuantity(), "countedQuantity");
				if (counted.signum() < 0) {
					throw ApiException.field(HttpStatus.BAD_REQUEST, "negative_count", "countedQuantity",
							"A count can't be below zero.");
				}
				Ledger.Balance balance = ledger.lock(member.organizationId(), body.productId(), body.warehouseId());
				change = counted.subtract(balance.onHand());
			}
			else {
				change = checkedDecimals(member, body.productId(), body.change(), "change");
			}
			if (change.signum() == 0) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "nothing_to_adjust",
						body.countedQuantity() != null ? "countedQuantity" : "change",
						"That matches the stock on record, so there is nothing to adjust.");
			}
			MovementRequest movement = new MovementRequest(body.productId(), body.warehouseId(), body.locationId(),
					change.abs(), null, body.reference(), body.note(), null, body.idempotencyKey());
			UUID id = post(member, movement, MovementType.ADJUSTMENT, change, null, body.reason(), null,
					BigDecimal.ZERO, false);
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("sku", sku(member, body.productId()));
			details.put("warehouse", warehouseCode(member, body.warehouseId()));
			details.put("change", change.stripTrailingZeros().toPlainString());
			details.put("reason", body.reason());
			audit.record(member.organizationId(), member.userId(), "stock.adjusted", "movement", id, details);
			return id;
		});
	}

	/** Undoes a receipt, shipment, return or adjustment with an equal and opposite movement. */
	@Transactional
	UUID reverse(CurrentMember member, UUID movementId, String note) {
		member.require(Permission.ADJUST_STOCK);
		Map<String, Object> original = jdbc.sql("""
				SELECT m.product_id, m.warehouse_id, m.location_id, m.type, m.quantity, m.unit_cost,
				       EXISTS (SELECT 1 FROM inventory_movement r WHERE r.reverses_id = m.id) AS reversed
				FROM inventory_movement m WHERE m.id = :id AND m.organization_id = :org
				""")
			.param("id", movementId)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Movement"));
		if (!MovementType.valueOf((String) original.get("type")).reversible()) {
			throw ApiException.conflict("not_reversible",
					"Transfers and reversals can't be reversed. Cancel a transfer while it is still in transit.");
		}
		if ((Boolean) original.get("reversed")) {
			throw ApiException.conflict("already_reversed", "This movement has already been reversed.");
		}
		String order = jdbc.sql("""
				SELECT o.number FROM goods_receipt_line gl
				JOIN purchase_order_line l ON l.id = gl.line_id JOIN purchase_order o ON o.id = l.purchase_order_id
				WHERE gl.movement_id = :id
				""").param("id", movementId).query(String.class).optional().orElse(null);
		if (order != null) {
			throw ApiException.conflict("from_purchase_order", "This was received against purchase order " + order
					+ ", so it can't be reversed. Record an adjustment to correct the stock.");
		}
		UUID productId = (UUID) original.get("product_id");
		UUID warehouseId = (UUID) original.get("warehouse_id");
		BigDecimal quantity = ((BigDecimal) original.get("quantity")).negate();
		Ledger.Posted posted = ledger.post(new Ledger.Posting(member.organizationId(), member.userId(), productId,
				warehouseId, (UUID) original.get("location_id"), MovementType.REVERSAL, quantity,
				(BigDecimal) original.get("unit_cost"), null, null, Text.clean(note), null, null, movementId, null,
				BigDecimal.ZERO, false));
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("sku", sku(member, productId));
		details.put("warehouse", warehouseCode(member, warehouseId));
		details.put("type", original.get("type"));
		details.put("change", quantity.stripTrailingZeros().toPlainString());
		audit.record(member.organizationId(), member.userId(), "stock.reversed", "movement", posted.movementId(),
				details);
		return posted.movementId();
	}

	// ---- Transfers ----

	@Transactional
	UUID startTransfer(CurrentMember member, TransferRequest body) {
		member.require(Permission.RECORD_MOVEMENTS);
		UUID existing = existing("stock_transfer", member, body.idempotencyKey());
		if (existing != null) {
			return existing;
		}
		if (body.fromWarehouseId().equals(body.toWarehouseId())) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "same_warehouse", "toWarehouseId",
					"Choose a different warehouse to send it to.");
		}
		BigDecimal quantity = quantity(member, body.productId(), body.quantity());
		Ledger.Item destination = ledger.item(member.organizationId(), body.productId(), body.toWarehouseId());
		if (destination.warehouseArchived()) {
			throw ApiException.field(HttpStatus.CONFLICT, "warehouse_archived", "toWarehouseId",
					"That warehouse is archived.");
		}
		UUID transferId = UUID.randomUUID();
		// The row exists first so the outgoing movement can point at it; its cost is set from the posting.
		jdbc.sql("""
				INSERT INTO stock_transfer (id, organization_id, product_id, from_warehouse_id, to_warehouse_id,
				    quantity, unit_cost, status, reference, note, idempotency_key, created_by, created_at)
				VALUES (:id, :org, :product, :from, :to, :quantity, 0, 'IN_TRANSIT', :reference, :note, :key, :user, now())
				""")
			.param("id", transferId)
			.param("org", member.organizationId())
			.param("product", body.productId())
			.param("from", body.fromWarehouseId())
			.param("to", body.toWarehouseId())
			.param("quantity", quantity)
			.param("reference", Text.clean(body.reference()))
			.param("note", Text.clean(body.note()))
			.param("key", body.idempotencyKey())
			.param("user", member.userId())
			.update();
		Ledger.Posted out = ledger.post(new Ledger.Posting(member.organizationId(), member.userId(), body.productId(),
				body.fromWarehouseId(), null, MovementType.TRANSFER_OUT, quantity.negate(), null, null,
				Text.clean(body.reference()), Text.clean(body.note()), transferId, null, null, null, BigDecimal.ZERO,
				false));
		jdbc.sql("UPDATE stock_transfer SET unit_cost = :cost WHERE id = :id")
			.param("cost", out.unitCost())
			.param("id", transferId)
			.update();
		return transferId;
	}

	/** The receiving warehouse confirms the goods arrived. */
	@Transactional
	void receiveTransfer(CurrentMember member, UUID transferId) {
		member.require(Permission.RECORD_MOVEMENTS);
		Map<String, Object> t = lockOpenTransfer(member, transferId);
		ledger.post(new Ledger.Posting(member.organizationId(), member.userId(), (UUID) t.get("product_id"),
				(UUID) t.get("to_warehouse_id"), null, MovementType.TRANSFER_IN, (BigDecimal) t.get("quantity"),
				(BigDecimal) t.get("unit_cost"), null, (String) t.get("reference"), null, transferId, null, null, null,
				BigDecimal.ZERO, false));
		close(member, transferId, "RECEIVED");
	}

	/** Puts the goods back where they came from, while still in transit. */
	@Transactional
	void cancelTransfer(CurrentMember member, UUID transferId) {
		member.require(Permission.RECORD_MOVEMENTS);
		Map<String, Object> t = lockOpenTransfer(member, transferId);
		ledger.post(new Ledger.Posting(member.organizationId(), member.userId(), (UUID) t.get("product_id"),
				(UUID) t.get("from_warehouse_id"), null, MovementType.TRANSFER_IN, (BigDecimal) t.get("quantity"),
				(BigDecimal) t.get("unit_cost"), null, (String) t.get("reference"), "Transfer cancelled", transferId,
				null, null, null, BigDecimal.ZERO, false));
		close(member, transferId, "CANCELLED");
		audit.record(member.organizationId(), member.userId(), "transfer.cancelled", "transfer", transferId,
				Map.of("sku", sku(member, (UUID) t.get("product_id")), "quantity",
						((BigDecimal) t.get("quantity")).stripTrailingZeros().toPlainString()));
	}

	// ---- Reservations ----

	@Transactional
	UUID reserve(CurrentMember member, ReservationRequest body) {
		member.require(Permission.RECORD_MOVEMENTS);
		UUID existing = existing("reservation", member, body.idempotencyKey());
		if (existing != null) {
			return existing;
		}
		BigDecimal quantity = quantity(member, body.productId(), body.quantity());
		ledger.reserve(member.organizationId(), body.productId(), body.warehouseId(), quantity);
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO reservation (id, organization_id, product_id, warehouse_id, quantity, remaining, status,
				    reference, note, idempotency_key, created_by, created_at)
				VALUES (:id, :org, :product, :warehouse, :quantity, :quantity, 'OPEN', :reference, :note, :key, :user, now())
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.param("product", body.productId())
			.param("warehouse", body.warehouseId())
			.param("quantity", quantity)
			.param("reference", body.reference().strip())
			.param("note", Text.clean(body.note()))
			.param("key", body.idempotencyKey())
			.param("user", member.userId())
			.update();
		return id;
	}

	@Transactional
	void cancelReservation(CurrentMember member, UUID reservationId) {
		member.require(Permission.RECORD_MOVEMENTS);
		Map<String, Object> r = lockReservation(member, reservationId);
		ledger.reserve(member.organizationId(), (UUID) r.get("product_id"), (UUID) r.get("warehouse_id"),
				((BigDecimal) r.get("remaining")).negate());
		jdbc.sql("UPDATE reservation SET status = 'CANCELLED', closed_at = now(), version = version + 1 WHERE id = :id")
			.param("id", reservationId)
			.update();
		audit.record(member.organizationId(), member.userId(), "reservation.cancelled", "reservation", reservationId,
				Map.of("reference", r.get("reference"), "sku", sku(member, (UUID) r.get("product_id"))));
	}

	// ---- Shared ----

	private UUID post(CurrentMember member, MovementRequest body, MovementType type, BigDecimal quantity,
			BigDecimal unitCost, String reason, UUID reservationId, BigDecimal reservedChange, boolean fromReserved) {
		return ledger.post(new Ledger.Posting(member.organizationId(), member.userId(), body.productId(),
				body.warehouseId(), body.locationId(), type, quantity, unitCost, reason, Text.clean(body.reference()),
				Text.clean(body.note()), null, reservationId, null, body.idempotencyKey(), reservedChange, fromReserved))
			.movementId();
	}

	/** Runs {@code work} unless a movement with this key was already recorded, then returns that one. */
	private UUID once(CurrentMember member, String key, java.util.function.Supplier<UUID> work) {
		UUID existing = existing("inventory_movement", member, key);
		return existing != null ? existing : work.get();
	}

	/** {@code table} is one of our own table names, never user input. */
	private UUID existing(String table, CurrentMember member, String key) {
		return jdbc.sql("SELECT id FROM " + table + " WHERE organization_id = :org AND idempotency_key = :key")
			.param("org", member.organizationId())
			.param("key", key)
			.query(UUID.class)
			.optional()
			.orElse(null);
	}

	/** A quantity above zero, with no more decimal places than the product's unit allows. */
	private BigDecimal quantity(CurrentMember member, UUID productId, BigDecimal quantity) {
		BigDecimal q = checkedDecimals(member, productId, quantity, "quantity");
		if (q.signum() <= 0) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "quantity_not_positive", "quantity",
					"Use a quantity above 0.");
		}
		return q;
	}

	private BigDecimal checkedDecimals(CurrentMember member, UUID productId, BigDecimal quantity, String field) {
		String unit = jdbc.sql("SELECT unit FROM product WHERE id = :id AND organization_id = :org")
			.param("id", productId)
			.param("org", member.organizationId())
			.query(String.class)
			.optional()
			.orElseThrow(() -> ApiException.field(HttpStatus.BAD_REQUEST, "unknown_product", "productId",
					"Choose a product from the list."));
		int decimals = unit.equals("KG") || unit.equals("L") ? 3 : 0;
		if (quantity.stripTrailingZeros().scale() > decimals) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "too_many_decimals", field,
					decimals == 0 ? "Use a whole number for this product." : "Use at most 3 decimal places.");
		}
		return quantity.setScale(3);
	}

	private Map<String, Object> lockReservation(CurrentMember member, UUID id) {
		Map<String, Object> r = jdbc.sql("""
				SELECT product_id, warehouse_id, remaining, reference, status FROM reservation
				WHERE id = :id AND organization_id = :org FOR UPDATE
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.field(HttpStatus.BAD_REQUEST, "unknown_reservation", "reservationId",
					"That reservation doesn't exist."));
		if (!"OPEN".equals(r.get("status"))) {
			throw ApiException.conflict("reservation_closed", "That reservation is already fulfilled or cancelled.");
		}
		return r;
	}

	private Map<String, Object> lockOpenTransfer(CurrentMember member, UUID id) {
		Map<String, Object> t = jdbc.sql("""
				SELECT product_id, from_warehouse_id, to_warehouse_id, quantity, unit_cost, reference, status
				FROM stock_transfer WHERE id = :id AND organization_id = :org FOR UPDATE
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Transfer"));
		if (!"IN_TRANSIT".equals(t.get("status"))) {
			throw ApiException.conflict("transfer_closed", "This transfer has already been received or cancelled.");
		}
		return t;
	}

	private void close(CurrentMember member, UUID transferId, String status) {
		jdbc.sql("""
				UPDATE stock_transfer SET status = :status, closed_by = :user, closed_at = :now, version = version + 1
				WHERE id = :id
				""")
			.param("status", status)
			.param("user", member.userId())
			.param("now", Timestamp.from(Instant.now()))
			.param("id", transferId)
			.update();
	}

	private String sku(CurrentMember member, UUID productId) {
		return jdbc.sql("SELECT sku FROM product WHERE id = :id AND organization_id = :org")
			.param("id", productId)
			.param("org", member.organizationId())
			.query(String.class)
			.single();
	}

	private String warehouseCode(CurrentMember member, UUID warehouseId) {
		return jdbc.sql("SELECT code FROM warehouse WHERE id = :id AND organization_id = :org")
			.param("id", warehouseId)
			.param("org", member.organizationId())
			.query(String.class)
			.single();
	}
}
