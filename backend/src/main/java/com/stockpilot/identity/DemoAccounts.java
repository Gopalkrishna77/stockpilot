package com.stockpilot.identity;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.shared.SecureTokens;

/**
 * The accounts behind the public demo. Each visitor gets an organisation of their own with a few
 * fictional teammates. Demo people have no usable password, so the only way in is the demo button,
 * and their email addresses use the reserved {@code .invalid} domain, so nothing can reach anyone.
 */
@Component
public class DemoAccounts {

	/** Teammates added to every sandbox, so roles and account managers have something to show. */
	public record Teammate(String fullName, Role role) {
	}

	public record Sandbox(CurrentMember owner, Map<String, CurrentMember> teammates) {
	}

	/**
	 * Not a valid hash, so no password can ever match it. Hashing a random password instead would
	 * add seconds to every demo start on a small server.
	 */
	private static final String NO_PASSWORD = "demo-account-without-a-password";

	private final OrganizationRepository organizations;
	private final AppUserRepository users;
	private final MembershipRepository memberships;
	private final AuditLog audit;
	private final Sessions sessions;
	private final JdbcClient jdbc;
	private final EntityManager entityManager;

	DemoAccounts(OrganizationRepository organizations, AppUserRepository users, MembershipRepository memberships,
			AuditLog audit, Sessions sessions, JdbcClient jdbc,
			EntityManager entityManager) {
		this.organizations = organizations;
		this.users = users;
		this.memberships = memberships;
		this.audit = audit;
		this.sessions = sessions;
		this.jdbc = jdbc;
		this.entityManager = entityManager;
	}

	@Transactional
	public Sandbox create(OrganizationProfile profile, String ownerName, List<Teammate> teammates,
			Duration lifetime) {
		Organization organization = new Organization(profile.name());
		organization.updateProfile(profile);
		organizations.save(organization);
		entityManager.flush();
		Instant expires = Instant.now().plus(lifetime);
		jdbc.sql("UPDATE organization SET is_demo = true, demo_expires_at = :expires WHERE id = :id")
			.param("expires", java.sql.Timestamp.from(expires))
			.param("id", organization.getId())
			.update();

		CurrentMember owner = addPerson(organization, ownerName, Role.OWNER, expires);
		audit.record(organization.getId(), owner.userId(), "organization.created", "organization",
				organization.getId(), Map.of("name", organization.getName(), "demo", true));
		Map<String, CurrentMember> people = new java.util.LinkedHashMap<>();
		for (Teammate teammate : teammates) {
			people.put(teammate.fullName(), addPerson(organization, teammate.fullName(), teammate.role(), expires));
		}
		return new Sandbox(owner, people);
	}

	private CurrentMember addPerson(Organization organization, String fullName, Role role, Instant expires) {
		String local = fullName.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]+", ".");
		String email = local + "." + SecureTokens.newToken().substring(0, 10).toLowerCase(java.util.Locale.ROOT)
				+ "@demo.stockpilot.invalid";
		AppUser user = users.save(new AppUser(email, fullName, NO_PASSWORD));
		Membership membership = memberships.save(new Membership(organization.getId(), user.getId(), role));
		entityManager.flush();
		jdbc.sql("UPDATE app_user SET is_demo = true WHERE id = :id").param("id", user.getId()).update();
		audit.record(organization.getId(), user.getId(), "member.joined", "membership", membership.getId(),
				Map.of("role", role));
		return new CurrentMember(user.getId(), fullName, email, organization.getId(), organization.getName(),
				membership.getId(), role, expires);
	}

	public void signIn(CurrentMember member, HttpServletRequest request, HttpServletResponse response) {
		sessions.signIn(member.userId(), member.organizationId(), request, response);
	}
}
