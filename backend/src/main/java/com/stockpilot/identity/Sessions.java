package com.stockpilot.identity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/** Starts, switches and ends sign-in sessions. Sessions live in PostgreSQL, so they survive restarts. */
@Component
class Sessions {

	private final SecurityContextRepository contextRepository;
	private final FindByIndexNameSessionRepository<? extends Session> sessionRepository;

	Sessions(SecurityContextRepository contextRepository,
			FindByIndexNameSessionRepository<? extends Session> sessionRepository) {
		this.contextRepository = contextRepository;
		this.sessionRepository = sessionRepository;
	}

	void signIn(UUID userId, UUID organizationId, HttpServletRequest request, HttpServletResponse response) {
		// A brand-new session stops anyone who planted a session ID beforehand from riding on this sign-in.
		HttpSession previous = request.getSession(false);
		if (previous != null) {
			previous.invalidate();
		}
		HttpSession session = request.getSession(true);

		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, List.of()));
		SecurityContextHolder.setContext(context);
		contextRepository.saveContext(context, request, response);

		session.setAttribute(SessionKeys.ORGANIZATION_ID, organizationId);
		session.setAttribute(SessionKeys.SIGNED_IN_AT, Instant.now());
	}

	void switchOrganization(UUID organizationId, HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		if (session != null) {
			session.setAttribute(SessionKeys.ORGANIZATION_ID, organizationId);
		}
	}

	void signOut(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		if (session != null) {
			session.invalidate();
		}
		SecurityContextHolder.clearContext();
	}

	/** Ends every session of one person, on every device. */
	void endAllFor(UUID userId) {
		sessionRepository.findByPrincipalName(userId.toString()).keySet().forEach(sessionRepository::deleteById);
	}
}
