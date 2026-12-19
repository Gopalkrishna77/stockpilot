package com.stockpilot.identity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "app_user")
public class AppUser {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private String email;

	private String fullName;

	private String passwordHash;

	private Instant passwordChangedAt;

	private Instant createdAt;

	protected AppUser() {
	}

	AppUser(String email, String fullName, String passwordHash) {
		this.email = email;
		this.fullName = fullName;
		this.passwordHash = passwordHash;
		this.createdAt = Instant.now();
		this.passwordChangedAt = createdAt;
	}

	void changePassword(String newHash) {
		this.passwordHash = newHash;
		this.passwordChangedAt = Instant.now();
	}

	public UUID getId() {
		return id;
	}

	public String getEmail() {
		return email;
	}

	public String getFullName() {
		return fullName;
	}

	String getPasswordHash() {
		return passwordHash;
	}
}
