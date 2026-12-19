package com.stockpilot.identity;

import com.stockpilot.shared.RateLimiter;

/**
 * Limits for password guessing and reset spam.
 *
 * @param failedPasswordsPerEmail wrong passwords for one account
 * @param attemptsPerAddress sign-in attempts from one network address
 * @param resetEmailsPerEmail password-reset emails for one account
 */
public record AuthRateLimits(RateLimiter failedPasswordsPerEmail, RateLimiter attemptsPerAddress,
		RateLimiter resetEmailsPerEmail) {

	public void resetAll() {
		failedPasswordsPerEmail.resetAll();
		attemptsPerAddress.resetAll();
		resetEmailsPerEmail.resetAll();
	}
}
