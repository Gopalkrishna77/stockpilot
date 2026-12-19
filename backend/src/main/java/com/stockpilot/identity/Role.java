package com.stockpilot.identity;

import static com.stockpilot.identity.Permission.*;

import java.util.EnumSet;
import java.util.Set;

/** Roles and what each may do. This is the permission table in docs/PRD.md, section 3. */
public enum Role {

	OWNER(EnumSet.allOf(Permission.class)),

	INVENTORY_MANAGER(EnumSet.of(EDIT_CATALOG, EDIT_SUPPLIERS, RECORD_MOVEMENTS, ADJUST_STOCK,
			RUN_IMPORTS, EDIT_REPLENISHMENT_POLICIES, APPROVE_PURCHASE_ORDERS, RECEIVE_GOODS, VIEW_AUDIT_LOG)),

	WAREHOUSE_OPERATOR(EnumSet.of(RECORD_MOVEMENTS, RECEIVE_GOODS)),

	DEMAND_PLANNER(EnumSet.of(RUN_IMPORTS, RUN_FORECASTS, EDIT_REPLENISHMENT_POLICIES, OVERRIDE_RECOMMENDATIONS)),

	PURCHASING(EnumSet.of(EDIT_SUPPLIERS, OVERRIDE_RECOMMENDATIONS, EDIT_PURCHASE_ORDERS, RECEIVE_GOODS)),

	/** Sees everything, changes nothing. */
	ANALYST(EnumSet.of(VIEW_AUDIT_LOG));

	private final Set<Permission> permissions;

	Role(Set<Permission> permissions) {
		this.permissions = Set.copyOf(permissions);
	}

	public Set<Permission> permissions() {
		return permissions;
	}

	public boolean can(Permission permission) {
		return permissions.contains(permission);
	}
}
