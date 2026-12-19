package com.stockpilot.identity;

import java.time.Instant;
import java.util.UUID;

import org.springframework.core.MethodParameter;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import com.stockpilot.shared.ApiException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * Builds {@link CurrentMember} for each request. Checking the database every time means a
 * removed member or changed role takes effect on their very next request.
 */
@Component
class CurrentMemberResolver implements HandlerMethodArgumentResolver {

	private final MembershipRepository memberships;
	private final AppUserRepository users;
	private final OrganizationRepository organizations;

	CurrentMemberResolver(MembershipRepository memberships, AppUserRepository users,
			OrganizationRepository organizations) {
		this.memberships = memberships;
		this.users = users;
		this.organizations = organizations;
	}

	@Override
	public boolean supportsParameter(MethodParameter parameter) {
		return parameter.getParameterType() == CurrentMember.class;
	}

	@Override
	public CurrentMember resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
			NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
		return resolve(webRequest.getNativeRequest(HttpServletRequest.class));
	}

	/** The signed-in member for this request, or a 401 error. */
	CurrentMember resolve(HttpServletRequest request) {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		HttpSession session = request == null ? null : request.getSession(false);
		if (auth == null || auth instanceof AnonymousAuthenticationToken || !auth.isAuthenticated() || session == null) {
			throw notSignedIn();
		}

		Instant signedInAt = (Instant) session.getAttribute(SessionKeys.SIGNED_IN_AT);
		UUID organizationId = (UUID) session.getAttribute(SessionKeys.ORGANIZATION_ID);
		UUID userId = UUID.fromString(auth.getName());
		if (signedInAt == null || organizationId == null
				|| Instant.now().isAfter(signedInAt.plus(SessionKeys.ABSOLUTE_LIMIT))) {
			session.invalidate();
			throw notSignedIn();
		}

		Membership membership = memberships.findByOrganizationIdAndUserId(organizationId, userId)
			.filter(Membership::isActive)
			.orElse(null);
		if (membership == null) {
			session.invalidate();
			throw notSignedIn();
		}
		AppUser user = users.findById(userId).orElseThrow(CurrentMemberResolver::notSignedIn);
		Organization organization = organizations.findById(organizationId)
			.orElseThrow(CurrentMemberResolver::notSignedIn);
		return new CurrentMember(user.getId(), user.getFullName(), user.getEmail(), organization.getId(),
				organization.getName(), membership.getId(), membership.getRole(), organization.getDemoExpiresAt());
	}

	private static ApiException notSignedIn() {
		return ApiException.unauthorized("not_signed_in", "Please sign in.");
	}
}
