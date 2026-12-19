package com.stockpilot.identity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.identity.IdentityDtos.InvitationLookup;
import com.stockpilot.identity.IdentityDtos.InvitationStatus;
import com.stockpilot.mail.MailOutbox;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.SecureTokens;

/** Team members and invitations. Every lookup is limited to the caller's own organisation. */
@Service
class TeamService {

	private final OrganizationRepository organizations;
	private final AppUserRepository users;
	private final MembershipRepository memberships;
	private final InvitationRepository invitations;
	private final AccountService accounts;
	private final PasswordEncoder passwordEncoder;
	private final AuthRateLimits limits;
	private final AuditLog audit;
	private final MailOutbox mail;
	private final String webOrigin;

	TeamService(OrganizationRepository organizations, AppUserRepository users, MembershipRepository memberships,
			InvitationRepository invitations, AccountService accounts, PasswordEncoder passwordEncoder,
			AuthRateLimits limits, AuditLog audit, MailOutbox mail, @Value("${app.web-origin}") String webOrigin) {
		this.organizations = organizations;
		this.users = users;
		this.memberships = memberships;
		this.invitations = invitations;
		this.accounts = accounts;
		this.passwordEncoder = passwordEncoder;
		this.limits = limits;
		this.audit = audit;
		this.mail = mail;
		this.webOrigin = webOrigin;
	}

	// ---- Members ----

	@Transactional(readOnly = true)
	Page<MemberView> members(CurrentMember member, int page, int size) {
		return memberships.findMembers(member.organizationId(),
				PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100)));
	}

	@Transactional
	MemberView updateMember(CurrentMember member, UUID membershipId, IdentityDtos.UpdateMemberRequest change) {
		member.require(Permission.MANAGE_TEAM);
		organizations.lockById(member.organizationId());
		Membership target = memberships.findByIdAndOrganizationId(membershipId, member.organizationId())
			.orElseThrow(() -> ApiException.notFound("Team member"));

		Role newRole = change.role() == null ? target.getRole() : change.role();
		MembershipStatus newStatus = change.status() == null ? target.getStatus() : change.status();
		boolean losesOwner = target.isActive() && target.getRole() == Role.OWNER
				&& (newRole != Role.OWNER || newStatus != MembershipStatus.ACTIVE);
		if (losesOwner && memberships.countByOrganizationIdAndRoleAndStatus(member.organizationId(), Role.OWNER,
				MembershipStatus.ACTIVE) == 1) {
			throw ApiException.conflict("last_owner", "An organisation needs at least one active owner.");
		}

		AppUser user = users.findById(target.getUserId()).orElseThrow();
		if (newRole != target.getRole()) {
			audit.record(member.organizationId(), member.userId(), "member.role_changed", "membership", target.getId(),
					Map.of("member", user.getFullName(), "from", target.getRole(), "to", newRole));
			target.changeRole(newRole);
		}
		if (newStatus != target.getStatus()) {
			String action = newStatus == MembershipStatus.ACTIVE ? "member.reactivated" : "member.deactivated";
			audit.record(member.organizationId(), member.userId(), action, "membership", target.getId(),
					Map.of("member", user.getFullName()));
			target.changeStatus(newStatus);
		}
		return new MemberView(target.getId(), user.getId(), user.getFullName(), user.getEmail(), target.getRole(),
				target.getStatus(), target.getCreatedAt());
	}

	// ---- Invitations ----

	@Transactional(readOnly = true)
	List<Invitation> openInvitations(CurrentMember member) {
		member.require(Permission.MANAGE_TEAM);
		return invitations.findAllOpen(member.organizationId());
	}

	@Transactional
	Invitation invite(CurrentMember member, IdentityDtos.InviteRequest body) {
		member.require(Permission.MANAGE_TEAM);
		organizations.lockById(member.organizationId());
		String email = AccountService.normalizeEmail(body.email());

		boolean alreadyMember = users.findByEmail(email)
			.flatMap(u -> memberships.findByOrganizationIdAndUserId(member.organizationId(), u.getId()))
			.filter(Membership::isActive)
			.isPresent();
		if (alreadyMember) {
			throw ApiException.conflict("already_member", "This person is already on your team.");
		}

		// Inviting again replaces the earlier link. Flush first, because only one open invitation may exist.
		invitations.findOpen(member.organizationId(), email).ifPresent(previous -> {
			previous.revoke();
			invitations.saveAndFlush(previous);
		});

		String token = SecureTokens.newToken();
		Invitation invitation = invitations
			.save(new Invitation(member.organizationId(), email, body.role(), SecureTokens.hash(token), member.userId()));
		mail.capture(member.organizationId(), "invitation", email,
				"%s invited you to %s on StockPilot".formatted(member.fullName(), member.organizationName()), """
						Hello,

						%s has invited you to join %s on StockPilot as %s.

						Accept the invitation within 7 days:

						%s/invite#token=%s
						""".formatted(member.fullName(), member.organizationName(), describe(body.role()), webOrigin,
						token));
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("email", email);
		details.put("role", body.role());
		audit.record(member.organizationId(), member.userId(), "member.invited", "invitation", invitation.getId(),
				details);
		return invitation;
	}

	@Transactional
	void revokeInvitation(CurrentMember member, UUID invitationId) {
		member.require(Permission.MANAGE_TEAM);
		Invitation invitation = invitations.findByIdAndOrganizationId(invitationId, member.organizationId())
			.filter(Invitation::isOpen)
			.orElseThrow(() -> ApiException.notFound("Invitation"));
		invitation.revoke();
		audit.record(member.organizationId(), member.userId(), "invitation.revoked", "invitation", invitation.getId(),
				Map.of("email", invitation.getEmail()));
	}

	@Transactional(readOnly = true)
	InvitationLookup lookup(String token) {
		Invitation invitation = invitations.findByTokenHash(SecureTokens.hash(token))
			.orElseThrow(() -> ApiException.notFound("Invitation"));
		Organization organization = organizations.findById(invitation.getOrganizationId()).orElseThrow();
		return new InvitationLookup(organization.getName(), invitation.getEmail(), invitation.getRole(),
				statusOf(invitation), users.existsByEmail(invitation.getEmail()));
	}

	/** Accepts an invitation, creating the account if needed. Returns where to sign the person in. */
	@Transactional
	AccountService.SignInTarget accept(IdentityDtos.AcceptInvitationRequest body, String clientAddress) {
		if (!limits.attemptsPerAddress().tryAcquire(clientAddress)) {
			throw ApiException.tooManyRequests();
		}
		Invitation invitation = invitations.findByTokenHash(SecureTokens.hash(body.token()))
			.orElseThrow(() -> ApiException.notFound("Invitation"));
		if (statusOf(invitation) != InvitationStatus.VALID) {
			throw ApiException.conflict("invitation_unusable",
					"This invitation has expired or was already used. Ask for a new one.");
		}
		organizations.lockById(invitation.getOrganizationId());

		AppUser user = users.findByEmail(invitation.getEmail()).orElse(null);
		if (user != null) {
			if (limits.failedPasswordsPerEmail().isLimited(user.getEmail())) {
				throw ApiException.tooManyRequests();
			}
			accounts.verifyPassword(user.getEmail(), body.password());
		}
		else {
			if (body.fullName() == null || body.fullName().isBlank()) {
				throw ApiException.badRequest("full_name_required", "Enter your name.");
			}
			if (body.password().length() < 12) {
				throw ApiException.badRequest("weak_password", IdentityDtos.PASSWORD_RULE);
			}
			user = users.save(
					new AppUser(invitation.getEmail(), body.fullName().trim(), passwordEncoder.encode(body.password())));
		}

		UUID userId = user.getId();
		Membership membership = memberships.findByOrganizationIdAndUserId(invitation.getOrganizationId(), userId)
			.orElse(null);
		if (membership == null) {
			membership = memberships.save(new Membership(invitation.getOrganizationId(), userId, invitation.getRole()));
		}
		else if (membership.isActive()) {
			throw ApiException.conflict("already_member", "You are already on this team. Sign in instead.");
		}
		else {
			membership.changeRole(invitation.getRole());
			membership.changeStatus(MembershipStatus.ACTIVE);
		}
		invitation.accept();
		audit.record(invitation.getOrganizationId(), userId, "member.joined", "membership", membership.getId(),
				Map.of("role", invitation.getRole(), "invitedBy", invitation.getInvitedBy()));
		return new AccountService.SignInTarget(userId, invitation.getOrganizationId());
	}

	private static InvitationStatus statusOf(Invitation invitation) {
		if (invitation.isOpen()) {
			return invitation.isExpired() ? InvitationStatus.EXPIRED : InvitationStatus.VALID;
		}
		return invitation.isRevoked() ? InvitationStatus.REVOKED : InvitationStatus.ACCEPTED;
	}

	private static String describe(Role role) {
		return switch (role) {
			case OWNER -> "an owner";
			case INVENTORY_MANAGER -> "an inventory manager";
			case WAREHOUSE_OPERATOR -> "a warehouse operator";
			case DEMAND_PLANNER -> "a demand planner";
			case PURCHASING -> "a buyer";
			case ANALYST -> "an analyst";
		};
	}
}
