package com.stockpilot.identity;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

final class IdentityDtos {

	static final String PASSWORD_RULE = "Use at least 12 characters.";

	private IdentityDtos() {
	}

	record RegisterRequest(
			@NotBlank(message = "Enter your organisation's name.") @Size(max = 120, message = "Use 120 characters or fewer.") String organizationName,
			@NotBlank(message = "Enter your name.") @Size(max = 100, message = "Use 100 characters or fewer.") String fullName,
			@NotBlank(message = "Enter your email address.") @Email(message = "Enter a valid email address.") @Size(max = 254) String email,
			@NotNull(message = "Choose a password.") @Size(min = 12, max = 128, message = PASSWORD_RULE) String password) {
	}

	record LoginRequest(@NotBlank(message = "Enter your email address.") @Size(max = 254) String email,
			@NotBlank(message = "Enter your password.") @Size(max = 128) String password) {
	}

	record SwitchOrganizationRequest(@NotNull UUID organizationId) {
	}

	record ForgotPasswordRequest(
			@NotBlank(message = "Enter your email address.") @Email(message = "Enter a valid email address.") @Size(max = 254) String email) {
	}

	record ResetPasswordRequest(@NotBlank @Size(max = 200) String token,
			@NotNull(message = "Choose a password.") @Size(min = 12, max = 128, message = PASSWORD_RULE) String password) {
	}

	record InviteRequest(
			@NotBlank(message = "Enter an email address.") @Email(message = "Enter a valid email address.") @Size(max = 254) String email,
			@NotNull(message = "Choose a role.") Role role) {
	}

	record InvitationTokenRequest(@NotBlank @Size(max = 200) String token) {
	}

	record AcceptInvitationRequest(@NotBlank @Size(max = 200) String token,
			@Size(max = 100, message = "Use 100 characters or fewer.") String fullName,
			@NotBlank(message = "Enter a password.") @Size(max = 128) String password) {
	}

	record UpdateMemberRequest(Role role, MembershipStatus status) {
	}

	record MeResponse(UserInfo user, OrganizationInfo organization, Role role, Set<Permission> permissions,
			List<OrganizationOption> organizations) {

		static MeResponse of(CurrentMember m, List<OrganizationOption> organizations) {
			return new MeResponse(new UserInfo(m.userId(), m.fullName(), m.email()),
					new OrganizationInfo(m.organizationId(), m.organizationName(), m.demoExpiresAt()), m.role(), m.permissions(),
					organizations);
		}
	}

	record UserInfo(UUID id, String fullName, String email) {
	}

	record OrganizationInfo(UUID id, String name, Instant demoExpiresAt) {
	}

	record InvitationView(UUID id, String email, Role role, Instant createdAt, Instant expiresAt, boolean expired) {

		static InvitationView of(Invitation i) {
			return new InvitationView(i.getId(), i.getEmail(), i.getRole(), i.getCreatedAt(), i.getExpiresAt(),
					i.isExpired());
		}
	}

	enum InvitationStatus {
		VALID, EXPIRED, ACCEPTED, REVOKED
	}

	record InvitationLookup(String organizationName, String email, Role role, InvitationStatus status,
			boolean accountExists) {
	}
}
