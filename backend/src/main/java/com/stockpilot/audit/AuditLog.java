package com.stockpilot.audit;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Records sensitive actions. It must run inside the caller's transaction, so that an action
 * and its audit event are saved together or not at all.
 */
@Service
public class AuditLog {

	public record Entry(long id, Instant occurredAt, UUID actorUserId, String actorName, String action,
			String targetType, UUID targetId, Map<String, Object> details) {
	}

	private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
	};

	private final JdbcClient jdbc;
	private final JsonMapper json;
	private final EntityManager entityManager;

	AuditLog(JdbcClient jdbc, JsonMapper json, EntityManager entityManager) {
		this.jdbc = jdbc;
		this.json = json;
		this.entityManager = entityManager;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void record(UUID organizationId, UUID actorUserId, String action, String targetType, UUID targetId,
			Map<String, ?> details) {
		// Rows saved through JPA may still be waiting in memory; write them first so references resolve.
		entityManager.flush();
		jdbc.sql("""
				INSERT INTO audit_event (organization_id, actor_user_id, action, target_type, target_id, details)
				VALUES (:org, :actor, :action, :targetType, :targetId, CAST(:details AS jsonb))
				""")
			.param("org", organizationId)
			.param("actor", actorUserId)
			.param("action", action)
			.param("targetType", targetType)
			.param("targetId", targetId)
			.param("details", json.writeValueAsString(details))
			.update();
	}

	/** Newest first. With a {@code targetId}, only the history of that one record. */
	@Transactional(readOnly = true)
	public List<Entry> page(UUID organizationId, UUID targetId, int page, int size) {
		return jdbc.sql("""
				SELECT e.id, e.occurred_at, e.actor_user_id, u.full_name, e.action, e.target_type, e.target_id,
				       e.details::text AS details
				FROM audit_event e
				LEFT JOIN app_user u ON u.id = e.actor_user_id
				WHERE e.organization_id = :org AND (CAST(:target AS uuid) IS NULL OR e.target_id = :target)
				ORDER BY e.id DESC
				LIMIT :size OFFSET :offset
				""")
			.param("org", organizationId)
			.param("target", targetId)
			.param("size", size)
			.param("offset", (long) page * size)
			.query((rs, n) -> new Entry(rs.getLong("id"), rs.getTimestamp("occurred_at").toInstant(),
					rs.getObject("actor_user_id", UUID.class), rs.getString("full_name"), rs.getString("action"),
					rs.getString("target_type"), rs.getObject("target_id", UUID.class),
					json.readValue(rs.getString("details"), MAP)))
			.list();
	}

	@Transactional(readOnly = true)
	public long count(UUID organizationId, UUID targetId) {
		return jdbc.sql("""
				SELECT count(*) FROM audit_event
				WHERE organization_id = :org AND (CAST(:target AS uuid) IS NULL OR target_id = :target)
				""")
			.param("org", organizationId)
			.param("target", targetId)
			.query(Long.class)
			.single();
	}
}
