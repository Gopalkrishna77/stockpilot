package com.stockpilot.catalog;

import java.math.BigDecimal;
import java.util.Arrays;

/** The unit a product is counted in. Weights and volumes allow 3 decimal places. */
public enum Unit {

	EACH(0), CASE(0), PACK(0), BAG(0), BOTTLE(0), KG(3), L(3);

	private final int decimals;

	Unit(int decimals) {
		this.decimals = decimals;
	}

	public int decimals() {
		return decimals;
	}

	/** True when the quantity has no more decimal places than this unit allows. */
	public boolean fits(BigDecimal quantity) {
		return quantity.stripTrailingZeros().scale() <= decimals;
	}

	public static Unit parse(String value) {
		return Arrays.stream(values()).filter(u -> u.name().equals(value)).findFirst().orElse(null);
	}
}
