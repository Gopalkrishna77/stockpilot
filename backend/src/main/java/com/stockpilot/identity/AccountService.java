package com.stockpilot.identity;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.mail.MailOutbox;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.SecureTokens;

/** Accounts and passwords: registration, sign-in checks and password reset. */
@Service
class AccountService {

	record SignInTarget(UUID userId, UUID organizationId) {
	}

	private final AppUserRepository users;
	private final OrganizationRepository organizations;
	private final MembershipRepository memberships;
	private final PasswordResetTokenRepository resetTokens;
	private final PasswordEncoder passwordEncoder;
	private final AuthRateLimits limits;
	private final AuditLog audit;
	private final MailOutbox mail;
	private final Sessions sessions;
	private final boolean registrationEnabled;
	private final String webOrigin;

	/** Compared against when the email is unknown, so both cases take about the same time. */
	private final String unknownUserHash;

	AccountService(AppUserRepository users, OrganizationRepository organizations, MembershipRepository memberships,
			PasswordResetTokenRepository resetTokens, PasswordEncoder passwordEncoder, AuthRateLimits limits,
			AuditLog audit, MailOutbox mail, Sessions sessions,
			@Value("${app.registration-enabled}") boolean registrationEnabled,
			@Value("${app.web-origin}") String webOrigin) {
		this.users = users;
		this.organizations = organizations;
		this.memberships = memberships;
		this.resetTokens = resetTokens;
		this.passwordEncoder = passwordEncoder;
		this.limits = limits;
		this.audit = audit;
		this.mail = mail;
		this.sessions = sessions;
		this.registrationEnabled = registrationEnabled;
		this.webOrigin = webOrigin;
		this.unknownUserHash = passwordEncoder.encode(SecureTokens.newToken());
	}

	static String normalizeEmail(String email) {
		return email.trim().toLowerCase(Locale.ROOT);
	}

	@Transactional
	SignInTarget register(IdentityDtos.RegisterRequest body) {
		if (!registrationEnabled) {
			throw new ApiException(HttpStatus.FORBIDDEN, "registration_closed", "New sign-ups are closed.");
		}
		String email = normalizeEmail(body.email());
		if (users.existsByEmail(email)) {
			throw ApiException.conflict("email_taken", "An account with this email already exists. Sign in instead.");
		}
		Organization organization = organizations.save(new Organization(body.organizationName().trim()));
		AppUser user = users.save(new AppUser(email, body.fullName().trim(), passwordEncoder.encode(body.password())));
		Membership membership = memberships.save(new Membership(organization.getId(), user.getId(), Role.OWNER));

		audit.record(organization.getId(), user.getId(), "organization.created", "organization", organization.getId(),
				Map.of("name", organization.getName()));
		audit.record(organization.getId(), user.getId(), "member.joined", "membership", membership.getId(),
				Map.of("role", Role.OWNER));
		return new SignInTarget(user.getId(), organization.getId());
	}

	@Transactional
	SignInTarget authenticate(String rawEmail, String password, String clientAddress) {
		String email = normalizeEmail(rawEmail);
		if (!limits.attemptsPerAddress().tryAcquire(clientAddress)
				|| limits.failedPasswordsPerEmail().isLimited(email)) {
			throw ApiException.tooManyRequests();
		}
		AppUser user = verifyPassword(email, password);

		Membership membership = memberships
			.findFirstByUserIdAndStatusOrderByCreatedAtAsc(user.getId(), MembershipStatus.ACTIVE)
			.orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "no_active_organization",
					"Your account is not part of any active organisation. Ask an owner to invite you again."));
		audit.record(membership.getOrganizationId(), user.getId(), "auth.signed_in", "user", user.getId(), Map.of());
		return new SignInTarget(user.getId(), membership.getOrganizationId());
	}

	/** Checks a password, counting failures towards the per-account limit. */
	AppUser verifyPassword(String email, String password) {
		AppUser user = users.findByEmail(email).orElse(null);
		boolean matches = passwordEncoder.matches(password, user == null ? unknownUserHash : user.getPasswordHash());
		if (user == null || !matches) {
			limits.failedPasswordsPerEmail().record(email);
			throw ApiException.unauthorized("invalid_credentials", "Email or password is incorrect.");
		}
		limits.failedPasswordsPerEmail().reset(email);
		return user;
	}

	@Transactional(readOnly = true)
	void checkCanSwitchTo(CurrentMember member, UUID organizationId) {
		memberships.findByOrganizationIdAndUserId(organizationId, member.userId())
			.filter(Membership::isActive)
			.orElseThrow(() -> ApiException.notFound("Organisation"));
	}

	/** Always appears to succeed, so the response does not reveal whether an account exists. */
	@Transactional
	void requestPasswordReset(String rawEmail, String clientAddress) {
		String email = normalizeEmail(rawEmail);
		if (!limits.attemptsPerAddress().tryAcquire(clientAddress)) {
			throw ApiException.tooManyRequests();
		}
		AppUser user = users.findByEmail(email).orElse(null);
		if (user == null || !limits.resetEmailsPerEmail().tryAcquire(email)) {
			return;
		}
		resetTokens.invalidateAllFor(user.getId());
		String token = SecureTokens.newToken();
		resetTokens.save(new PasswordResetToken(user.getId(), SecureTokens.hash(token)));
		mail.capture(null, "password_reset", email, "Reset your StockPilot password", """
				Hello %s,

				Someone asked to reset the password for your StockPilot account. If it was you, open this link within 30 minutes:

				%s/reset-password#token=%s

				If it wasn't you, ignore this email. Your password stays the same.
				""".formatted(user.getFullName(), webOrigin, token));
	}

	@Transactional
	void resetPassword(String token, String newPassword) {
		PasswordResetToken resetToken = resetTokens.findByTokenHash(SecureTokens.hash(token))
			.filter(PasswordResetToken::isUsable)
			.orElseThrow(() -> ApiException.badRequest("reset_link_invalid",
					"This reset link has expired or was already used. Ask for a new one."));
		AppUser user = users.findById(resetToken.getUserId()).orElseThrow();
		user.changePassword(passwordEncoder.encode(newPassword));
		resetToken.markUsed();
		resetTokens.flush();
		resetTokens.invalidateAllFor(user.getId());
		limits.failedPasswordsPerEmail().reset(user.getEmail());
		sessions.endAllFor(user.getId());
		memberships.findActiveOrganizations(user.getId())
			.forEach(o -> audit.record(o.id(), user.getId(), "auth.password_reset", "user", user.getId(), Map.of()));
	}
}
