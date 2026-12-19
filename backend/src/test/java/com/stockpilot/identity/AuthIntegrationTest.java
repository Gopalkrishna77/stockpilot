package com.stockpilot.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class AuthIntegrationTest extends IntegrationTest {

	@Test
	void registeringCreatesAnOrganisationWithTheCallerAsOwner() throws Exception {
		Cookie session = register("Acme Studio", "Ada Owner", "Ada@Example.test");

		getAs(session, "/api/v1/auth/me").andExpect(status().isOk())
			.andExpect(jsonPath("$.user.email").value("ada@example.test"))
			.andExpect(jsonPath("$.organization.name").value("Acme Studio"))
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andExpect(jsonPath("$.permissions.length()").value(Permission.values().length))
			.andExpect(jsonPath("$.organizations.length()").value(1));
	}

	@Test
	void passwordsAreStoredAsArgon2Hashes() throws Exception {
		register("Acme", "Ada Owner", "ada@example.test");
		String hash = jdbc.sql("SELECT password_hash FROM app_user").query(String.class).single();
		assertThat(hash).startsWith("$argon2id$").doesNotContain(PASSWORD);
	}

	@Test
	void theSessionCookieIsHardened() throws Exception {
		send(post("/api/v1/auth/register"), null, """
				{"organizationName": "Acme", "fullName": "Ada", "email": "ada@example.test", "password": "%s"}
				""".formatted(PASSWORD))
			.andExpect(cookie().httpOnly("SP_SESSION", true))
			.andExpect(cookie().secure("SP_SESSION", true))
			.andExpect(cookie().sameSite("SP_SESSION", "Lax"));
	}

	@Test
	void sessionsExpireAfterTwoIdleHours() throws Exception {
		register("Acme", "Ada Owner", "ada@example.test");
		assertThat(jdbc.sql("SELECT max_inactive_interval FROM spring_session").query(Integer.class).single())
			.isEqualTo(7200);
	}

	@Test
	void registrationRejectsADuplicateEmailWhateverItsCase() throws Exception {
		register("Acme", "Ada Owner", "ada@example.test");
		send(post("/api/v1/auth/register"), null, """
				{"organizationName": "Other", "fullName": "Ada", "email": "ADA@example.test", "password": "%s"}
				""".formatted(PASSWORD))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("email_taken"));
	}

	@Test
	void registrationExplainsEachInvalidField() throws Exception {
		send(post("/api/v1/auth/register"), null, """
				{"organizationName": "", "fullName": "Ada", "email": "not-an-email", "password": "short"}
				""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("validation_failed"))
			.andExpect(jsonPath("$.errors[?(@.field == 'password')].message").value("Use at least 12 characters."))
			.andExpect(jsonPath("$.errors[?(@.field == 'email')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'organizationName')]").exists());
	}

	@Test
	void signInWorksAndWrongPasswordsGetOneVagueMessage() throws Exception {
		register("Acme", "Ada Owner", "ada@example.test");

		Cookie session = login("ada@example.test", PASSWORD);
		getAs(session, "/api/v1/auth/me").andExpect(status().isOk());

		for (String email : new String[] { "ada@example.test", "nobody@example.test" }) {
			send(post("/api/v1/auth/login"), null, """
					{"email": "%s", "password": "wrong password here"}
					""".formatted(email))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.detail").value("Email or password is incorrect."));
		}
	}

	@Test
	void repeatedWrongPasswordsLockTheAccountForAWhile() throws Exception {
		register("Acme", "Ada Owner", "ada@example.test");
		for (int i = 0; i < 5; i++) {
			send(post("/api/v1/auth/login"), null, """
					{"email": "ada@example.test", "password": "wrong password here"}
					""").andExpect(status().isUnauthorized());
		}
		// Even the right password is refused until the window passes.
		send(post("/api/v1/auth/login"), null, """
				{"email": "ada@example.test", "password": "%s"}
				""".formatted(PASSWORD)).andExpect(status().isTooManyRequests());
	}

	@Test
	void signOutEndsTheSession() throws Exception {
		Cookie session = register("Acme", "Ada Owner", "ada@example.test");
		send(post("/api/v1/auth/logout"), session, "{}").andExpect(status().isNoContent());
		getAs(session, "/api/v1/auth/me").andExpect(status().isUnauthorized());
	}

	@Test
	void protectedEndpointsNeedASession() throws Exception {
		mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/members")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/audit-events")).andExpect(status().isUnauthorized());
	}

	@Test
	void changesWithoutTheCsrfTokenAreRejected() throws Exception {
		Cookie session = register("Acme", "Ada Owner", "ada@example.test");
		mvc.perform(post("/api/v1/invitations").cookie(session)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"email\": \"bo@example.test\", \"role\": \"ANALYST\"}")).andExpect(status().isForbidden());
	}

	@Test
	void sessionsPastTheAbsoluteLimitAreEnded() throws Exception {
		Cookie session = register("Acme", "Ada Owner", "ada@example.test");
		// Backdate the session's sign-in time by rewriting the stored attribute.
		jdbc.sql("DELETE FROM spring_session_attributes WHERE attribute_name = 'ig.signedInAt'").update();
		getAs(session, "/api/v1/auth/me").andExpect(status().isUnauthorized());
	}

	@Test
	void passwordResetWorksOnceAndEndsOtherSessions() throws Exception {
		register("Acme", "Ada Owner", "ada@example.test");
		Cookie otherDevice = login("ada@example.test", PASSWORD);

		send(post("/api/v1/auth/forgot-password"), null, """
				{"email": "ada@example.test"}
				""").andExpect(status().isAccepted());
		String token = lastTokenSentTo("ada@example.test");

		String newPassword = "a brand new passphrase";
		send(post("/api/v1/auth/reset-password"), null, """
				{"token": "%s", "password": "%s"}
				""".formatted(token, newPassword)).andExpect(status().isNoContent());

		getAs(otherDevice, "/api/v1/auth/me").andExpect(status().isUnauthorized());
		login("ada@example.test", newPassword);
		send(post("/api/v1/auth/reset-password"), null, """
				{"token": "%s", "password": "another passphrase!!"}
				""".formatted(token))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("reset_link_invalid"));
	}

	@Test
	void expiredResetLinksAreRefused() throws Exception {
		register("Acme", "Ada Owner", "ada@example.test");
		send(post("/api/v1/auth/forgot-password"), null, "{\"email\": \"ada@example.test\"}");
		String token = lastTokenSentTo("ada@example.test");
		jdbc.sql("UPDATE password_reset_token SET expires_at = now() - interval '1 minute'").update();

		send(post("/api/v1/auth/reset-password"), null, """
				{"token": "%s", "password": "a brand new passphrase"}
				""".formatted(token)).andExpect(status().isBadRequest());
	}

	@Test
	void forgotPasswordDoesNotRevealWhetherAnAccountExists() throws Exception {
		send(post("/api/v1/auth/forgot-password"), null, "{\"email\": \"nobody@example.test\"}")
			.andExpect(status().isAccepted());
		assertThat(jdbc.sql("SELECT count(*) FROM email_message").query(Integer.class).single()).isZero();
	}

	@Test
	void resetEmailsAreLimitedPerAccount() throws Exception {
		register("Acme", "Ada Owner", "ada@example.test");
		for (int i = 0; i < 5; i++) {
			send(post("/api/v1/auth/forgot-password"), null, "{\"email\": \"ada@example.test\"}")
				.andExpect(status().isAccepted());
		}
		assertThat(jdbc.sql("SELECT count(*) FROM email_message").query(Integer.class).single()).isEqualTo(3);
	}

	@Test
	void theDevMailboxListsCapturedEmail() throws Exception {
		register("Acme", "Ada Owner", "ada@example.test");
		send(post("/api/v1/auth/forgot-password"), null, "{\"email\": \"ada@example.test\"}");
		mvc.perform(get("/api/v1/dev/mailbox"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].to").value("ada@example.test"))
			.andExpect(jsonPath("$[0].subject").value("Reset your StockPilot password"));
	}
}
