package com.stockpilot.demo;

import java.time.Duration;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.DemoAccounts;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.ClientAddresses;
import com.stockpilot.shared.RateLimiter;

/**
 * "Try the demo": makes a sandbox organisation full of sample data and signs the visitor in as
 * its owner. The sandbox and everything in it is deleted after {@code app.demo.lifetime-hours}.
 */
@RestController
class DemoController {

	private final ClientAddresses addresses;
	private final DemoSeeder seeder;
	private final DemoSandboxes sandboxes;
	private final DemoAccounts accounts;
	private final boolean enabled;
	private final Duration lifetime;
	private final int maxLive;
	private final RateLimiter perAddress;

	/** Faked visitor headers can't get around this one; Netlify's real visitors share it. */
	private final RateLimiter perPeer;

	DemoController(DemoSeeder seeder, DemoSandboxes sandboxes, DemoAccounts accounts,
			@Value("${app.demo.enabled}") boolean enabled, @Value("${app.demo.lifetime-hours}") int lifetimeHours,
			@Value("${app.demo.max-live}") int maxLive, @Value("${app.demo.per-address-per-hour}") int perHour,
			ClientAddresses addresses) {
		this.addresses = addresses;
		this.seeder = seeder;
		this.sandboxes = sandboxes;
		this.accounts = accounts;
		this.enabled = enabled;
		this.lifetime = Duration.ofHours(lifetimeHours);
		this.maxLive = maxLive;
		this.perAddress = new RateLimiter(perHour, Duration.ofHours(1));
		this.perPeer = new RateLimiter(perHour * 6, Duration.ofHours(1));
	}

	@PostMapping("/api/v1/demo/start")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void start(HttpServletRequest request, HttpServletResponse response) {
		if (!enabled) {
			throw ApiException.notFound("Page");
		}
		if (!perAddress.tryAcquire(addresses.of(request)) || !perPeer.tryAcquire(addresses.peer(request))) {
			throw ApiException.tooManyRequests();
		}
		sandboxes.deleteExpired();
		if (sandboxes.live() >= maxLive) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "demo_full",
					"The demo is very busy right now. Please try again in a few minutes.");
		}
		CurrentMember owner = seeder.create(lifetime);
		accounts.signIn(owner, request, response);
	}

	/** Lets tests reset the per-address limit. */
	void resetLimits() {
		perAddress.resetAll();
		perPeer.resetAll();
	}
}
