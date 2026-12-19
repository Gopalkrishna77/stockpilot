package com.stockpilot.identity;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import com.stockpilot.shared.ApiException;

/**
 * The signed-in person acting within one organisation, loaded fresh from the database on every
 * request. Add it as a controller parameter to require sign-in. The organisation always comes
 * from the session, never from the request, which is what keeps tenants apart.
 */
public record CurrentMember(UUID userId, String fullName, String email, UUID organizationId, String organizationName,
		UUID membershipId, Role role, Instant demoExpiresAt) {

	/** True in a sandbox of the public demo, which is deleted at {@link #demoExpiresAt}. */
	public boolean inDemo() {
		return demoExpiresAt != null;
	}

	public boolean can(Permission permission) {
		return role.can(permission);
	}

	public void require(Permission permission) {
		if (!can(permission)) {
			throw ApiException.forbidden();
		}
	}

	public Set<Permission> permissions() {
		return role.permissions();
	}
}
