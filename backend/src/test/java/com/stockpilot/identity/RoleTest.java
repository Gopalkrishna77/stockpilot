package com.stockpilot.identity;

import static com.stockpilot.identity.Permission.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;

import org.junit.jupiter.api.Test;

/** Pins the permission table in docs/PRD.md, section 3, so a change to it is deliberate. */
class RoleTest {

	@Test
	void ownersCanDoEverything() {
		assertThat(Role.OWNER.permissions()).isEqualTo(EnumSet.allOf(Permission.class));
	}

	@Test
	void onlyOwnersManageTheTeam() {
		for (Role role : Role.values()) {
			assertThat(role.can(MANAGE_TEAM)).as(role.name()).isEqualTo(role == Role.OWNER);
		}
	}

	@Test
	void onlyOwnersChangeOrganisationSettings() {
		for (Role role : Role.values()) {
			assertThat(role.can(MANAGE_SETTINGS)).as(role.name()).isEqualTo(role == Role.OWNER);
		}
	}

	@Test
	void inventoryManagersRunTheWarehouseButDontBuyOrForecast() {
		assertThat(Role.INVENTORY_MANAGER.permissions()).containsExactlyInAnyOrder(EDIT_CATALOG, EDIT_SUPPLIERS,
				RECORD_MOVEMENTS, ADJUST_STOCK, RUN_IMPORTS, EDIT_REPLENISHMENT_POLICIES, APPROVE_PURCHASE_ORDERS,
				RECEIVE_GOODS, VIEW_AUDIT_LOG);
	}

	@Test
	void warehouseOperatorsOnlyMoveAndReceiveStock() {
		assertThat(Role.WAREHOUSE_OPERATOR.permissions()).containsExactlyInAnyOrder(RECORD_MOVEMENTS, RECEIVE_GOODS);
	}

	@Test
	void demandPlannersForecastButDontTouchStock() {
		assertThat(Role.DEMAND_PLANNER.permissions()).containsExactlyInAnyOrder(RUN_IMPORTS, RUN_FORECASTS,
				EDIT_REPLENISHMENT_POLICIES, OVERRIDE_RECOMMENDATIONS);
	}

	@Test
	void purchasingCannotApproveItsOwnOrders() {
		assertThat(Role.PURCHASING.permissions()).containsExactlyInAnyOrder(EDIT_SUPPLIERS, OVERRIDE_RECOMMENDATIONS,
				EDIT_PURCHASE_ORDERS, RECEIVE_GOODS);
	}

	@Test
	void analystsOnlyRead() {
		assertThat(Role.ANALYST.permissions()).containsExactly(VIEW_AUDIT_LOG);
	}
}
