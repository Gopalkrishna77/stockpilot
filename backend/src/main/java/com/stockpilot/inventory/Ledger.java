package com.stockpilot.inventory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.stockpilot.shared.ApiException;

/**
 * Posts movements to the stock ledger. Each posting locks the balance row for its product and
 * warehouse, checks the rules, writes the permanent movement and updates the balance, all in the
 * caller's transaction. Other modules (purchasing, later) post through here too.
 */
@Component
public class Ledger {

	/** One change to stock. {@code quantity} is signed: positive into the warehouse. */
	public record Posting(UUID organizationId, UUID userId, UUID productId, UUID warehouseId, UUID locationId,
			MovementType type, BigDecimal quantity, BigDecimal unitCost, String reason, String reference, String note,
			UUID transferId, UUID reservationId, UUID reversesId, String idempotencyKey,
			/** Change to the reserved quantity, for reservations and shipments that fulfil one. */
			BigDecimal reservedChange,
			/** When true, the quantity taken out may come from stock already reserved (by this posting's reservation). */
			boolean fromReserved) {
	}

	public record Posted(UUID movementId, BigDecimal onHandAfter, BigDecimal unitCost) {
	}

	/** The parts of a product and warehouse the ledger needs. */
	record Item(String sku, String unit, int decimals, boolean productArchived, BigDecimal standardCost,
			String warehouseCode, boolean warehouseArchived, boolean allowNegative) {
	}

	record Balance(BigDecimal onHand, BigDecimal reserved, BigDecimal averageCost) {

		BigDecimal available() {
			return onHand.subtract(reserved);
		}
	}

	private final JdbcClient jdbc;

	Ledger(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public Posted post(Posting p) {
		Item item = item(p.organizationId(), p.productId(), p.warehouseId());
		boolean correction = p.type() == MovementType.REVERSAL || p.transferId() != null;
		if (!correction && item.productArchived()) {
			throw ApiException.field(HttpStatus.CONFLICT, "product_archived", "productId",
					"This product is archived. Restore it before moving its stock.");
		}
		if (!correction && item.warehouseArchived()) {
			throw ApiException.field(HttpStatus.CONFLICT, "warehouse_archived", "warehouseId",
					"This warehouse is archived. Restore it before moving stock in or out.");
		}
		checkLocation(p);

		Balance before = lock(p.organizationId(), p.productId(), p.warehouseId());
		BigDecimal reservedChange = p.reservedChange() == null ? BigDecimal.ZERO : p.reservedChange();
		BigDecimal onHand = before.onHand().add(p.quantity());
		BigDecimal reserved = before.reserved().add(reservedChange);
		if (!item.allowNegative()) {
			BigDecimal usable = p.fromReserved() ? before.onHand() : before.available();
			if (p.quantity().signum() < 0 && usable.add(p.quantity()).signum() < 0) {
				throw notEnough(item, usable, p.fromReserved() ? "on hand" : "available");
			}
			if (reserved.compareTo(onHand) > 0) {
				throw notEnough(item, before.available(), "available");
			}
		}

		BigDecimal cost = costOf(p, before, item);
		BigDecimal average = averageAfter(before, p.quantity(), cost, p.unitCost() != null);
		UUID id = UUID.randomUUID();
		Instant now = Instant.now();
		jdbc.sql("""
				INSERT INTO inventory_movement (id, organization_id, product_id, warehouse_id, location_id, type,
				    quantity, unit_cost, on_hand_after, reason, reference, note, transfer_id, reservation_id,
				    reverses_id, idempotency_key, created_by, created_at)
				VALUES (:id, :org, :product, :warehouse, :location, :type, :quantity, :cost, :after, :reason,
				    :reference, :note, :transfer, :reservation, :reverses, :key, :user, :now)
				""")
			.param("id", id)
			.param("org", p.organizationId())
			.param("product", p.productId())
			.param("warehouse", p.warehouseId())
			.param("location", p.locationId())
			.param("type", p.type().name())
			.param("quantity", p.quantity())
			.param("cost", cost)
			.param("after", onHand)
			.param("reason", p.reason())
			.param("reference", p.reference())
			.param("note", p.note())
			.param("transfer", p.transferId())
			.param("reservation", p.reservationId())
			.param("reverses", p.reversesId())
			.param("key", p.idempotencyKey())
			.param("user", p.userId())
			.param("now", Timestamp.from(now))
			.update();
		jdbc.sql("""
				UPDATE inventory_balance SET on_hand = :onHand, reserved = :reserved, average_cost = :average,
				       updated_at = :now
				WHERE product_id = :product AND warehouse_id = :warehouse
				""")
			.param("onHand", onHand)
			.param("reserved", reserved)
			.param("average", average)
			.param("now", Timestamp.from(now))
			.param("product", p.productId())
			.param("warehouse", p.warehouseId())
			.update();
		return new Posted(id, onHand, cost);
	}

	/** Changes only the reserved quantity, for placing or cancelling a reservation. */
	@Transactional(propagation = Propagation.MANDATORY)
	void reserve(UUID organizationId, UUID productId, UUID warehouseId, BigDecimal change) {
		Item item = item(organizationId, productId, warehouseId);
		Balance before = lock(organizationId, productId, warehouseId);
		if (change.signum() > 0 && !item.allowNegative() && before.available().compareTo(change) < 0) {
			throw notEnough(item, before.available(), "available");
		}
		jdbc.sql("""
				UPDATE inventory_balance SET reserved = reserved + :change, updated_at = now()
				WHERE product_id = :product AND warehouse_id = :warehouse
				""").param("change", change).param("product", productId).param("warehouse", warehouseId).update();
	}

	/**
	 * Locks the balance row, creating it at zero first if this product has never been in this
	 * warehouse. Concurrent postings for the same product and warehouse wait here, one at a time.
	 */
	Balance lock(UUID organizationId, UUID productId, UUID warehouseId) {
		jdbc.sql("""
				INSERT INTO inventory_balance (organization_id, product_id, warehouse_id, updated_at)
				VALUES (:org, :product, :warehouse, now())
				ON CONFLICT (product_id, warehouse_id) DO NOTHING
				""").param("org", organizationId).param("product", productId).param("warehouse", warehouseId).update();
		return jdbc.sql("""
				SELECT on_hand, reserved, average_cost FROM inventory_balance
				WHERE product_id = :product AND warehouse_id = :warehouse FOR UPDATE
				""")
			.param("product", productId)
			.param("warehouse", warehouseId)
			.query((rs, n) -> new Balance(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3)))
			.single();
	}

	Item item(UUID organizationId, UUID productId, UUID warehouseId) {
		Item item = jdbc.sql("""
				SELECT p.sku, p.unit, p.archived_at IS NOT NULL AS product_archived, p.unit_cost,
				       w.code, w.archived_at IS NOT NULL AS warehouse_archived, w.allow_negative_stock
				FROM product p, warehouse w
				WHERE p.id = :product AND p.organization_id = :org AND w.id = :warehouse AND w.organization_id = :org
				""")
			.param("org", organizationId)
			.param("product", productId)
			.param("warehouse", warehouseId)
			.query((rs, n) -> new Item(rs.getString("sku"), rs.getString("unit"),
					"KG".equals(rs.getString("unit")) || "L".equals(rs.getString("unit")) ? 3 : 0,
					rs.getBoolean("product_archived"), rs.getBigDecimal("unit_cost"), rs.getString("code"),
					rs.getBoolean("warehouse_archived"), rs.getBoolean("allow_negative_stock")))
			.optional()
			.orElse(null);
		if (item == null) {
			throw ApiException.badRequest("unknown_product_or_warehouse", "Choose a product and a warehouse from the lists.");
		}
		return item;
	}

	private void checkLocation(Posting p) {
		if (p.locationId() == null) {
			return;
		}
		boolean ok = jdbc.sql("""
				SELECT count(*) FROM location
				WHERE id = :id AND warehouse_id = :warehouse AND organization_id = :org AND archived_at IS NULL
				""")
			.param("id", p.locationId())
			.param("warehouse", p.warehouseId())
			.param("org", p.organizationId())
			.query(Integer.class)
			.single() > 0;
		if (!ok) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_location", "locationId",
					"Choose a bin in this warehouse, or leave it empty.");
		}
	}

	/** The price given for goods coming in; otherwise the average cost, or the standard cost if there is none yet. */
	private static BigDecimal costOf(Posting p, Balance before, Item item) {
		if (p.unitCost() != null) {
			return p.unitCost().setScale(4, RoundingMode.HALF_UP);
		}
		if (before.averageCost().signum() > 0) {
			return before.averageCost();
		}
		return item.standardCost() == null ? BigDecimal.ZERO.setScale(4) : item.standardCost();
	}

	/**
	 * Weighted average cost. Goods in at a given price move the average; everything else is valued
	 * at the average and leaves it as it is. When the warehouse was empty or below zero, the new
	 * goods set the average.
	 */
	static BigDecimal averageAfter(Balance before, BigDecimal quantity, BigDecimal cost, boolean priced) {
		if (!priced) {
			return before.averageCost().signum() > 0 ? before.averageCost() : cost;
		}
		BigDecimal onHand = before.onHand();
		BigDecimal after = onHand.add(quantity);
		if (onHand.signum() <= 0 || after.signum() <= 0) {
			return cost;
		}
		BigDecimal value = onHand.multiply(before.averageCost()).add(quantity.multiply(cost));
		return value.divide(after, 4, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
	}

	private static ApiException notEnough(Item item, BigDecimal usable, String what) {
		String unit = item.unit().equals("KG") ? "kg" : item.unit().equals("L") ? "L" : item.unit().toLowerCase();
		return ApiException.field(HttpStatus.CONFLICT, "not_enough_stock", "quantity",
				"Only " + usable.max(BigDecimal.ZERO).stripTrailingZeros().toPlainString() + " " + unit + " of "
						+ item.sku() + " " + what + " in " + item.warehouseCode() + ".");
	}
}
