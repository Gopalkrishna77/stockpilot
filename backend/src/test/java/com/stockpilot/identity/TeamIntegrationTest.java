package com.stockpilot.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class TeamIntegrationTest extends IntegrationTest {

	Cookie owner;

	@BeforeEach
	void createOrganisation() throws Exception {
		owner = register("Acme", "Ada Owner", "ada@example.test");
	}

	@Test
	void anInviteeCanJoinAsANewUser() throws Exception {
		send(post("/api/v1/invitations"), owner, """
				{"email": "Bo@Example.test", "role": "WAREHOUSE_OPERATOR"}
				""").andExpect(status().isCreated()).andExpect(jsonPath("$.email").value("bo@example.test"));
		String token = lastTokenSentTo("bo@example.test");

		send(post("/api/v1/invitations/lookup"), null, "{\"token\": \"%s\"}".formatted(token))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.organizationName").value("Acme"))
			.andExpect(jsonPath("$.status").value("VALID"))
			.andExpect(jsonPath("$.accountExists").value(false));

		send(post("/api/v1/invitations/accept"), null, """
				{"token": "%s", "fullName": "Bo Clerk", "password": "%s"}
				""".formatted(token, PASSWORD))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("WAREHOUSE_OPERATOR"))
			.andExpect(jsonPath("$.organization.name").value("Acme"));

		// The link works only once.
		send(post("/api/v1/invitations/accept"), null, """
				{"token": "%s", "fullName": "Bo Clerk", "password": "%s"}
				""".formatted(token, PASSWORD)).andExpect(status().isConflict());
		getAs(owner, "/api/v1/members").andExpect(jsonPath("$.totalItems").value(2));
	}

	@Test
	void anExistingUserJoinsWithTheirOwnPasswordAndCanSwitchOrganisation() throws Exception {
		register("Bo's Shop", "Bo Clerk", "bo@example.test");
		send(post("/api/v1/invitations"), owner, "{\"email\": \"bo@example.test\", \"role\": \"ANALYST\"}");
		String token = lastTokenSentTo("bo@example.test");

		send(post("/api/v1/invitations/accept"), null, """
				{"token": "%s", "password": "wrong password here"}
				""".formatted(token)).andExpect(status().isUnauthorized());

		Cookie bo = cookieOf(send(post("/api/v1/invitations/accept"), null, """
				{"token": "%s", "password": "%s"}
				""".formatted(token, PASSWORD)).andExpect(status().isOk())
			.andExpect(jsonPath("$.organization.name").value("Acme"))
			.andExpect(jsonPath("$.organizations.length()").value(2)));

		String shopId = jdbc.sql("SELECT id::text FROM organization WHERE name = 'Bo''s Shop'")
			.query(String.class)
			.single();
		send(post("/api/v1/auth/switch-organization"), bo, "{\"organizationId\": \"%s\"}".formatted(shopId))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.organization.name").value("Bo's Shop"))
			.andExpect(jsonPath("$.role").value("OWNER"));
	}

	@Test
	void invitingAgainReplacesTheEarlierLink() throws Exception {
		send(post("/api/v1/invitations"), owner, "{\"email\": \"bo@example.test\", \"role\": \"ANALYST\"}");
		String first = lastTokenSentTo("bo@example.test");
		send(post("/api/v1/invitations"), owner, "{\"email\": \"bo@example.test\", \"role\": \"INVENTORY_MANAGER\"}")
			.andExpect(status().isCreated());

		send(post("/api/v1/invitations/lookup"), null, "{\"token\": \"%s\"}".formatted(first))
			.andExpect(jsonPath("$.status").value("REVOKED"));
		getAs(owner, "/api/v1/invitations").andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].role").value("INVENTORY_MANAGER"));
	}

	@Test
	void revokedAndExpiredInvitationsCannotBeUsed() throws Exception {
		send(post("/api/v1/invitations"), owner, "{\"email\": \"bo@example.test\", \"role\": \"ANALYST\"}");
		String token = lastTokenSentTo("bo@example.test");
		jdbc.sql("UPDATE invitation SET expires_at = now() - interval '1 minute'").update();
		send(post("/api/v1/invitations/accept"), null, """
				{"token": "%s", "fullName": "Bo", "password": "%s"}
				""".formatted(token, PASSWORD))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("invitation_unusable"));

		send(post("/api/v1/invitations"), owner, "{\"email\": \"cy@example.test\", \"role\": \"ANALYST\"}");
		String id = jdbc.sql("SELECT id::text FROM invitation WHERE email = 'cy@example.test'")
			.query(String.class)
			.single();
		deleteAs(owner, "/api/v1/invitations/" + id).andExpect(status().isNoContent());
		send(post("/api/v1/invitations/accept"), null, """
				{"token": "%s", "fullName": "Cy", "password": "%s"}
				""".formatted(lastTokenSentTo("cy@example.test"), PASSWORD)).andExpect(status().isConflict());
	}

	@Test
	void existingMembersCannotBeInvitedAgain() throws Exception {
		send(post("/api/v1/invitations"), owner, "{\"email\": \"ada@example.test\", \"role\": \"ANALYST\"}")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("already_member"));
	}

	@ParameterizedTest
	@EnumSource(value = Role.class, names = "OWNER", mode = EnumSource.Mode.EXCLUDE)
	void onlyOwnersManageTheTeam(Role role) throws Exception {
		Cookie member = addMember(owner, "Bo Clerk", "bo@example.test", role.name());
		String adaId = membershipIdOf("ada@example.test");

		send(post("/api/v1/invitations"), member, "{\"email\": \"cy@example.test\", \"role\": \"OWNER\"}")
			.andExpect(status().isForbidden());
		patchAs(member, "/api/v1/members/" + adaId, "{\"role\": \"ANALYST\"}").andExpect(status().isForbidden());
		getAs(member, "/api/v1/invitations").andExpect(status().isForbidden());
		// Seeing who is on the team is fine.
		getAs(member, "/api/v1/members").andExpect(status().isOk());
	}

	@Test
	void anOwnerCanChangeRolesAndTheChangeAppliesImmediately() throws Exception {
		Cookie bo = addMember(owner, "Bo Clerk", "bo@example.test", "ANALYST");
		getAs(bo, "/api/v1/auth/me").andExpect(jsonPath("$.role").value("ANALYST"));

		patchAs(owner, "/api/v1/members/" + membershipIdOf("bo@example.test"), "{\"role\": \"INVENTORY_MANAGER\"}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("INVENTORY_MANAGER"));
		getAs(bo, "/api/v1/auth/me").andExpect(jsonPath("$.role").value("INVENTORY_MANAGER"));
	}

	@Test
	void aDeactivatedMemberLosesAccessOnTheirNextRequest() throws Exception {
		Cookie bo = addMember(owner, "Bo Clerk", "bo@example.test", "WAREHOUSE_OPERATOR");
		patchAs(owner, "/api/v1/members/" + membershipIdOf("bo@example.test"), "{\"status\": \"DEACTIVATED\"}")
			.andExpect(status().isOk());

		getAs(bo, "/api/v1/auth/me").andExpect(status().isUnauthorized());
		send(post("/api/v1/auth/login"), null, """
				{"email": "bo@example.test", "password": "%s"}
				""".formatted(PASSWORD))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("no_active_organization"));
	}

	@Test
	void theLastActiveOwnerCannotBeRemovedOrDemoted() throws Exception {
		String adaId = membershipIdOf("ada@example.test");
		patchAs(owner, "/api/v1/members/" + adaId, "{\"role\": \"ANALYST\"}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("last_owner"));
		patchAs(owner, "/api/v1/members/" + adaId, "{\"status\": \"DEACTIVATED\"}").andExpect(status().isConflict());

		// With a second owner, the first may step down.
		addMember(owner, "Bo Clerk", "bo@example.test", "OWNER");
		patchAs(owner, "/api/v1/members/" + adaId, "{\"role\": \"ANALYST\"}").andExpect(status().isOk());
	}

	private static Cookie cookieOf(org.springframework.test.web.servlet.ResultActions actions) {
		return actions.andReturn().getResponse().getCookie("SP_SESSION");
	}
}
