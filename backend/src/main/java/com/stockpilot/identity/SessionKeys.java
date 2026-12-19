package com.stockpilot.identity;

import java.time.Duration;

final class SessionKeys {

	static final String ORGANIZATION_ID = "ig.organizationId";
	static final String SIGNED_IN_AT = "ig.signedInAt";

	/** Sign in again after this long, however active the session has been. */
	static final Duration ABSOLUTE_LIMIT = Duration.ofHours(12);

	private SessionKeys() {
	}
}
