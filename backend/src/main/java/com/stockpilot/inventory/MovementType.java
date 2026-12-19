package com.stockpilot.inventory;

public enum MovementType {
	RECEIPT, SHIPMENT, RETURN, ADJUSTMENT, TRANSFER_OUT, TRANSFER_IN, REVERSAL;

	/** Movements a person may undo with a reversal. Transfers are cancelled instead. */
	boolean reversible() {
		return this == RECEIPT || this == SHIPMENT || this == RETURN || this == ADJUSTMENT;
	}
}
