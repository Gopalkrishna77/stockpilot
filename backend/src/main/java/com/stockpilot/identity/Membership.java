package com.stockpilot.identity;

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
@Table(name = "membership")
public class Membership {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private UUID userId;

	@Enumerated(EnumType.STRING)
	private Role role;

	@Enumerated(EnumType.STRING)
	private MembershipStatus status;

	private Instant createdAt;

	private Instant updatedAt;

	protected Membership() {
	}

	Membership(UUID organizationId, UUID userId, Role role) {
		this.organizationId = organizationId;
		this.userId = userId;
		this.role = role;
		this.status = MembershipStatus.ACTIVE;
		this.createdAt = Instant.now();
		this.updatedAt = createdAt;
	}

	void changeRole(Role newRole) {
		this.role = newRole;
		this.updatedAt = Instant.now();
	}

	void changeStatus(MembershipStatus newStatus) {
		this.status = newStatus;
		this.updatedAt = Instant.now();
	}

	public UUID getId() {
		return id;
	}

	public UUID getOrganizationId() {
		return organizationId;
	}

	public UUID getUserId() {
		return userId;
	}

	public Role getRole() {
		return role;
	}

	public MembershipStatus getStatus() {
		return status;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public boolean isActive() {
		return status == MembershipStatus.ACTIVE;
	}
}
