package com.stockpilot.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class AuditIntegrationTest extends IntegrationTest {

	@Test
	void sensitiveActionsAreRecordedNewestFirst() throws Exception {
		Cookie owner = register("Acme", "Ada Owner", "ada@example.test");
		addMember(owner, "Bo Clerk", "bo@example.test", "ANALYST");
		patchAs(owner, "/api/v1/members/" + membershipIdOf("bo@example.test"), "{\"role\": \"INVENTORY_MANAGER\"}");

		getAs(owner, "/api/v1/audit-events?size=10").andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].action").value("member.role_changed"))
			.andExpect(jsonPath("$.items[0].actorName").value("Ada Owner"))
			.andExpect(jsonPath("$.items[0].details.from").value("ANALYST"))
			.andExpect(jsonPath("$.items[0].details.member").value("Bo Clerk"))
			.andExpect(jsonPath("$.items[0].details.to").value("INVENTORY_MANAGER"))
			.andExpect(jsonPath("$.items[1].action").value("member.joined"))
			.andExpect(jsonPath("$.items[2].action").value("member.invited"))
			.andExpect(jsonPath("$.totalItems").value(5));
	}

	@Test
	void onlyOwnersFinanceAdminsAndAccountantsMayReadIt() throws Exception {
		Cookie owner = register("Acme", "Ada Owner", "ada@example.test");
		Cookie accountant = addMember(owner, "Bo", "bo@example.test", "ANALYST");
		Cookie specialist = addMember(owner, "Cy", "cy@example.test", "WAREHOUSE_OPERATOR");
		Cookie sales = addMember(owner, "Di", "di@example.test", "DEMAND_PLANNER");

		getAs(accountant, "/api/v1/audit-events").andExpect(status().isOk());
		getAs(specialist, "/api/v1/audit-events").andExpect(status().isForbidden());
		getAs(sales, "/api/v1/audit-events").andExpect(status().isForbidden());
	}

	@Test
	void theDatabaseRefusesToChangeOrDeleteEvents() throws Exception {
		register("Acme", "Ada Owner", "ada@example.test");
		assertThatThrownBy(() -> jdbc.sql("UPDATE audit_event SET action = 'tampered'").update())
			.hasMessageContaining("audit events cannot be changed or deleted");
		assertThatThrownBy(() -> jdbc.sql("DELETE FROM audit_event").update())
			.hasMessageContaining("audit events cannot be changed or deleted");
	}

	@Test
	void aFailedActionLeavesNoAuditEvent() throws Exception {
		Cookie owner = register("Acme", "Ada Owner", "ada@example.test");
		long before = jdbc.sql("SELECT count(*) FROM audit_event").query(Long.class).single();
		send(post("/api/v1/invitations"), owner, "{\"email\": \"ada@example.test\", \"role\": \"OWNER\"}")
			.andExpect(status().isConflict());
		assertThat(jdbc.sql("SELECT count(*) FROM audit_event").query(Long.class).single()).isEqualTo(before);
	}
}
