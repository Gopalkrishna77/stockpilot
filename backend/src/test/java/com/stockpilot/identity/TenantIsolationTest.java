package com.stockpilot.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

/** Organisation B must not be able to read or change anything in organisation A, even with A's IDs. */
class TenantIsolationTest extends IntegrationTest {

	Cookie ownerA;
	Cookie ownerB;

	@BeforeEach
	void createTwoOrganisations() throws Exception {
		ownerA = register("Acme", "Ada Owner", "ada@example.test");
		addMember(ownerA, "Bo Clerk", "bo@example.test", "WAREHOUSE_OPERATOR");
		ownerB = register("Rival", "Rex Owner", "rex@example.test");
	}

	@Test
	void membersOfAnotherOrganisationAreInvisible() throws Exception {
		getAs(ownerB, "/api/v1/members").andExpect(jsonPath("$.totalItems").value(1))
			.andExpect(jsonPath("$.items[0].email").value("rex@example.test"));
	}

	@Test
	void anotherOrganisationsMemberCannotBeChanged() throws Exception {
		String boId = membershipIdOf("bo@example.test");
		patchAs(ownerB, "/api/v1/members/" + boId, "{\"status\": \"DEACTIVATED\"}").andExpect(status().isNotFound());
		patchAs(ownerB, "/api/v1/members/" + boId, "{\"role\": \"OWNER\"}").andExpect(status().isNotFound());
		getAs(ownerA, "/api/v1/members").andExpect(jsonPath("$.items[?(@.email == 'bo@example.test')].status")
			.value("ACTIVE"));
	}

	@Test
	void anotherOrganisationsInvitationsAreInvisibleAndCannotBeRevoked() throws Exception {
		send(post("/api/v1/invitations"), ownerA, "{\"email\": \"cy@example.test\", \"role\": \"ANALYST\"}");
		String id = jdbc.sql("SELECT id::text FROM invitation WHERE email = 'cy@example.test'")
			.query(String.class)
			.single();

		getAs(ownerB, "/api/v1/invitations").andExpect(jsonPath("$.length()").value(0));
		deleteAs(ownerB, "/api/v1/invitations/" + id).andExpect(status().isNotFound());
		getAs(ownerA, "/api/v1/invitations").andExpect(jsonPath("$.length()").value(1));
	}

	@Test
	void auditHistoryIsKeptPerOrganisation() throws Exception {
		getAs(ownerB, "/api/v1/audit-events").andExpect(jsonPath("$.items[?(@.action == 'member.invited')]").isEmpty());
		getAs(ownerA, "/api/v1/audit-events").andExpect(jsonPath("$.items[?(@.action == 'member.invited')]").isNotEmpty());
	}

	@Test
	void switchingToAnOrganisationYouDoNotBelongToFails() throws Exception {
		String acmeId = jdbc.sql("SELECT id::text FROM organization WHERE name = 'Acme'").query(String.class).single();
		send(post("/api/v1/auth/switch-organization"), ownerB, "{\"organizationId\": \"%s\"}".formatted(acmeId))
			.andExpect(status().isNotFound());
		getAs(ownerB, "/api/v1/auth/me").andExpect(jsonPath("$.organization.name").value("Rival"));
	}
}
