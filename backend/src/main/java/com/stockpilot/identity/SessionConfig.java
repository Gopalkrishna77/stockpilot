package com.stockpilot.identity;

import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.config.SessionRepositoryCustomizer;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * Session cookie and lifetime. These are set in code because Spring Boot 4 does not pass the
 * server.servlet.session.cookie settings on to Spring Session; a test checks the result.
 */
@Configuration
class SessionConfig {

	/** Signed out after this much inactivity. {@link SessionKeys#ABSOLUTE_LIMIT} caps the total. */
	static final Duration IDLE_LIMIT = Duration.ofHours(2);

	@Bean
	CookieSerializer cookieSerializer() {
		DefaultCookieSerializer serializer = new DefaultCookieSerializer();
		serializer.setCookieName("SP_SESSION");
		serializer.setCookiePath("/");
		serializer.setUseHttpOnlyCookie(true);
		// Browsers accept secure cookies from http://localhost, so this can stay on everywhere.
		serializer.setUseSecureCookie(true);
		serializer.setSameSite("Lax");
		return serializer;
	}

	@Bean
	SessionRepositoryCustomizer<JdbcIndexedSessionRepository> sessionLifetime() {
		return repository -> repository.setDefaultMaxInactiveInterval(IDLE_LIMIT);
	}
}
