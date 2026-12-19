package com.stockpilot.inventory;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.stockpilot.identity.CurrentMember;

/** Records the opening stock and a few days of activity in a demo sandbox, through the normal rules. */
@Component
public class DemoInventory {

	private final InventoryService inventory;

	DemoInventory(InventoryService inventory) {
		this.inventory = inventory;
	}

	private static String key() {
		return UUID.randomUUID().toString();
	}

	public UUID receive(CurrentMember member, UUID product, UUID warehouse, String quantity, BigDecimal cost,
			String reference) {
		return inventory.receive(member, new InventoryController.MovementRequest(product, warehouse, null,
				new BigDecimal(quantity), cost, reference, null, null, key()));
	}

	public void ship(CurrentMember member, UUID product, UUID warehouse, String quantity, UUID reservation,
			String reference) {
		inventory.ship(member, new InventoryController.MovementRequest(product, warehouse, null,
				new BigDecimal(quantity), null, reference, null, reservation, key()));
	}

	public UUID reserve(CurrentMember member, UUID product, UUID warehouse, String quantity, String reference) {
		return inventory.reserve(member, new InventoryController.ReservationRequest(product, warehouse,
				new BigDecimal(quantity), reference, null, key()));
	}

	public void adjust(CurrentMember member, UUID product, UUID warehouse, String change, String reason, String note) {
		inventory.adjust(member, new InventoryController.AdjustmentRequest(product, warehouse, null, null,
				new BigDecimal(change), reason, null, note, key()));
	}

	public void transfer(CurrentMember member, UUID product, UUID from, UUID to, String quantity, String reference) {
		inventory.startTransfer(member, new InventoryController.TransferRequest(product, from, to,
				new BigDecimal(quantity), reference, null, key()));
	}

	public void reverse(CurrentMember member, UUID movement, String note) {
		inventory.reverse(member, movement, note);
	}
}
