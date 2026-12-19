package com.stockpilot.identity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

interface OrganizationRepository extends JpaRepository<Organization, UUID> {

	/** Serialises team changes within one organisation, so two owners cannot remove each other at once. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select o from Organization o where o.id = :id")
	Optional<Organization> lockById(UUID id);
}

interface AppUserRepository extends JpaRepository<AppUser, UUID> {

	Optional<AppUser> findByEmail(String email);

	boolean existsByEmail(String email);
}

interface MembershipRepository extends JpaRepository<Membership, UUID> {

	Optional<Membership> findByIdAndOrganizationId(UUID id, UUID organizationId);

	Optional<Membership> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

	Optional<Membership> findFirstByUserIdAndStatusOrderByCreatedAtAsc(UUID userId, MembershipStatus status);

	long countByOrganizationIdAndRoleAndStatus(UUID organizationId, Role role, MembershipStatus status);

	@Query("""
			select new com.stockpilot.identity.MemberView(m.id, u.id, u.fullName, u.email, m.role, m.status, m.createdAt)
			from Membership m join AppUser u on u.id = m.userId
			where m.organizationId = :organizationId
			order by m.status asc, lower(u.fullName) asc
			""")
	Page<MemberView> findMembers(UUID organizationId, Pageable pageable);

	@Query("""
			select new com.stockpilot.identity.OrganizationOption(o.id, o.name, m.role)
			from Membership m join Organization o on o.id = m.organizationId
			where m.userId = :userId and m.status = com.stockpilot.identity.MembershipStatus.ACTIVE
			order by lower(o.name)
			""")
	List<OrganizationOption> findActiveOrganizations(UUID userId);
}

interface InvitationRepository extends JpaRepository<Invitation, UUID> {

	Optional<Invitation> findByTokenHash(byte[] tokenHash);

	Optional<Invitation> findByIdAndOrganizationId(UUID id, UUID organizationId);

	@Query("""
			select i from Invitation i
			where i.organizationId = :organizationId and i.email = :email
			  and i.acceptedAt is null and i.revokedAt is null
			""")
	Optional<Invitation> findOpen(UUID organizationId, String email);

	@Query("""
			select i from Invitation i
			where i.organizationId = :organizationId and i.acceptedAt is null and i.revokedAt is null
			order by i.createdAt desc
			""")
	List<Invitation> findAllOpen(UUID organizationId);
}

interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, UUID> {

	Optional<PasswordResetToken> findByTokenHash(byte[] tokenHash);

	@Modifying
	@Query("update PasswordResetToken t set t.usedAt = CURRENT_TIMESTAMP where t.userId = :userId and t.usedAt is null")
	int invalidateAllFor(UUID userId);
}
