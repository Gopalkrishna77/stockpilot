package com.stockpilot.identity;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "invitation")
public class Invitation {

	static final Duration VALID_FOR = Duration.ofDays(7);

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private String email;

	@Enumerated(EnumType.STRING)
	private Role role;

	private byte[] tokenHash;

	private UUID invitedBy;

	private Instant expiresAt;

	private Instant acceptedAt;

	private Instant revokedAt;

	private Instant createdAt;

	protected Invitation() {
	}

	Invitation(UUID organizationId, String email, Role role, byte[] tokenHash, UUID invitedBy) {
		this.organizationId = organizationId;
		this.email = email;
		this.role = role;
		this.tokenHash = tokenHash;
		this.invitedBy = invitedBy;
		this.createdAt = Instant.now();
		this.expiresAt = createdAt.plus(VALID_FOR);
	}

	boolean isOpen() {
		return acceptedAt == null && revokedAt == null;
	}

	boolean isExpired() {
		return Instant.now().isAfter(expiresAt);
	}

	void accept() {
		this.acceptedAt = Instant.now();
	}

	void revoke() {
		this.revokedAt = Instant.now();
	}

	public UUID getId() {
		return id;
	}

	public UUID getOrganizationId() {
		return organizationId;
	}

	public String getEmail() {
		return email;
	}

	public Role getRole() {
		return role;
	}

	public UUID getInvitedBy() {
		return invitedBy;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	boolean isRevoked() {
		return revokedAt != null;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}
}
