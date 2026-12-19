package com.stockpilot.identity;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "password_reset_token")
class PasswordResetToken {

	static final Duration VALID_FOR = Duration.ofMinutes(30);

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID userId;

	private byte[] tokenHash;

	private Instant expiresAt;

	private Instant usedAt;

	private Instant createdAt;

	protected PasswordResetToken() {
	}

	PasswordResetToken(UUID userId, byte[] tokenHash) {
		this.userId = userId;
		this.tokenHash = tokenHash;
		this.createdAt = Instant.now();
		this.expiresAt = createdAt.plus(VALID_FOR);
	}

	boolean isUsable() {
		return usedAt == null && Instant.now().isBefore(expiresAt);
	}

	void markUsed() {
		this.usedAt = Instant.now();
	}

	UUID getUserId() {
		return userId;
	}
}
