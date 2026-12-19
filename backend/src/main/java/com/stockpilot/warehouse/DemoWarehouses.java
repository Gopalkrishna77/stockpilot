package com.stockpilot.warehouse;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.stockpilot.identity.CurrentMember;

/** Adds the warehouses and bins of a demo sandbox. */
@Component
public class DemoWarehouses {

	private final WarehouseController.Warehouses warehouses;

	DemoWarehouses(WarehouseController.Warehouses warehouses) {
		this.warehouses = warehouses;
	}

	public UUID warehouse(CurrentMember member, String code, String name, String addressLine1, String city,
			String region, String postalCode, String countryCode, String... locations) {
		UUID id = warehouses.create(member, new WarehouseController.WarehouseRequest(code, name, addressLine1, city,
				region, postalCode, countryCode, false)).id();
		for (String location : locations) {
			int space = location.indexOf(' ');
			warehouses.saveLocation(member, id, null, new WarehouseController.LocationRequest(
					space < 0 ? location : location.substring(0, space), space < 0 ? null : location.substring(space + 1),
					false));
		}
		return id;
	}
}
