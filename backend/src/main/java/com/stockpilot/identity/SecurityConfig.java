package com.stockpilot.identity;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.stockpilot.shared.RateLimiter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Configuration
class SecurityConfig implements WebMvcConfigurer {

	/** Endpoints anyone may call. Everything else needs a signed-in session. */
	private static final String[] PUBLIC_POSTS = { "/api/v1/auth/register", "/api/v1/auth/login",
			"/api/v1/auth/forgot-password", "/api/v1/auth/reset-password", "/api/v1/invitations/lookup",
			"/api/v1/invitations/accept", "/api/v1/demo/start" };

	private final CurrentMemberResolver currentMemberResolver;

	SecurityConfig(CurrentMemberResolver currentMemberResolver) {
		this.currentMemberResolver = currentMemberResolver;
	}

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityContextRepository contextRepository) {
		http.securityContext(c -> c.securityContextRepository(contextRepository))
			// Double-submit cookie: the web app copies the XSRF-TOKEN cookie into the X-XSRF-TOKEN header.
			// The daily job is called by a scheduler, not a browser; it proves itself with a signature instead.
			.csrf(c -> c.spa().ignoringRequestMatchers("/api/v1/internal/**"))
			.addFilterAfter(new CsrfCookieFilter(), BasicAuthenticationFilter.class)
			.authorizeHttpRequests(a -> a.requestMatchers(HttpMethod.GET, "/health", "/api/v1/status", "/api/v1/dev/mailbox")
				.permitAll()
				.requestMatchers(HttpMethod.POST, PUBLIC_POSTS)
				.permitAll()
				.requestMatchers("/error")
				.permitAll()
				.anyRequest()
				.authenticated())
			.exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
			.headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives("default-src 'none'; frame-ancestors 'none'")))
			.httpBasic(AbstractHttpConfigurer::disable)
			.formLogin(AbstractHttpConfigurer::disable)
			.logout(AbstractHttpConfigurer::disable)
			.requestCache(AbstractHttpConfigurer::disable);
		return http.build();
	}

	@Bean
	SecurityContextRepository securityContextRepository() {
		return new HttpSessionSecurityContextRepository();
	}

	/** Argon2id with Spring Security's current settings: 16 MiB of memory per hash. */
	@Bean
	PasswordEncoder passwordEncoder() {
		return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
	}

	@Bean
	AuthRateLimits authRateLimits() {
		return new AuthRateLimits(new RateLimiter(5, Duration.ofMinutes(15)), new RateLimiter(30, Duration.ofMinutes(15)),
				new RateLimiter(3, Duration.ofHours(1)));
	}

	@Override
	public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
		resolvers.add(currentMemberResolver);
	}

	/** Makes sure every response carries the CSRF cookie, so the web app can read it before its first change. */
	private static final class CsrfCookieFilter extends OncePerRequestFilter {

		@Override
		protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
				throws ServletException, IOException {
			CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
			if (token != null) {
				token.getToken();
			}
			chain.doFilter(request, response);
		}
	}
}
