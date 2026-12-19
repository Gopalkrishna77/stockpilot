package com.stockpilot.identity;

import java.time.Instant;
import java.util.UUID;

public record MemberView(UUID id, UUID userId, String fullName, String email, Role role, MembershipStatus status,
		Instant joinedAt) {
}
