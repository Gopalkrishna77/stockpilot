package com.stockpilot.demo;

import java.time.Duration;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.DemoAccounts;
import com.stockpilot.identity.OrganizationProfile;
import com.stockpilot.identity.Role;

/**
 * Fills a new demo sandbox with Greenleaf Wholesale Foods, a fictional grocery wholesaler. Everything
 * goes through the normal services, so the audit log and reports are what real use would produce.
 * All names and addresses are made up; email addresses use the reserved {@code .example} domain.
 * Products, stock and sales history are added as those modules are built.
 */
@Component
class DemoSeeder {

	static final String OWNER_NAME = "Demo Visitor";

	private final DemoAccounts accounts;

	DemoSeeder(DemoAccounts accounts) {
		this.accounts = accounts;
	}

	/** Creates and fills a sandbox in one transaction, and returns its owner. */
	@Transactional
	CurrentMember create(Duration lifetime) {
		DemoAccounts.Sandbox sandbox = accounts.create(
				new OrganizationProfile("Greenleaf Wholesale Foods", "Greenleaf Wholesale Foods LLC",
						"orders@greenleaf.example", "+1 555 0100 200", "https://greenleaf.example", null,
						"1200 Market Street", "Building C", "Springfield", null, "10001", "US", "USD", "UTC", "PO-"),
				OWNER_NAME,
				List.of(new DemoAccounts.Teammate("Maya Chen", Role.INVENTORY_MANAGER),
						new DemoAccounts.Teammate("Leo Martins", Role.WAREHOUSE_OPERATOR),
						new DemoAccounts.Teammate("Sara Okafor", Role.DEMAND_PLANNER),
						new DemoAccounts.Teammate("Daniel Novak", Role.PURCHASING),
						new DemoAccounts.Teammate("Priya Raman", Role.ANALYST)),
				lifetime);
		return sandbox.owner();
	}
}
