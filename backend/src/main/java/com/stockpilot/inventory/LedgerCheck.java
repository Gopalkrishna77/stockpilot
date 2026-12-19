package com.stockpilot.inventory;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Proves the balances match the ledger: every on-hand figure must equal the sum of its
 * movements. It runs nightly while the server is awake, and on request.
 */
@Component
class LedgerCheck {

	record Mismatch(UUID productId, String sku, UUID warehouseId, String warehouseCode, BigDecimal balance,
			BigDecimal ledger) {
	}

	private static final Logger log = LoggerFactory.getLogger(LedgerCheck.class);

	private static final String MISMATCHES = """
			SELECT coalesce(b.product_id, m.product_id) AS product_id, p.sku,
			       coalesce(b.warehouse_id, m.warehouse_id) AS warehouse_id, w.code,
			       coalesce(b.on_hand, 0) AS balance, coalesce(m.total, 0) AS ledger
			FROM (SELECT * FROM inventory_balance WHERE %1$s) b
			FULL JOIN (SELECT product_id, warehouse_id, sum(quantity) AS total FROM inventory_movement
			           WHERE %1$s GROUP BY product_id, warehouse_id) m
			       ON m.product_id = b.product_id AND m.warehouse_id = b.warehouse_id
			JOIN product p ON p.id = coalesce(b.product_id, m.product_id)
			JOIN warehouse w ON w.id = coalesce(b.warehouse_id, m.warehouse_id)
			WHERE coalesce(b.on_hand, 0) <> coalesce(m.total, 0)
			ORDER BY p.sku, w.code
			""";

	private final JdbcClient jdbc;

	LedgerCheck(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<Mismatch> forOrganization(UUID organizationId) {
		return jdbc.sql(MISMATCHES.formatted("organization_id = :org"))
			.param("org", organizationId)
			.query((rs, n) -> new Mismatch(rs.getObject("product_id", UUID.class), rs.getString("sku"),
					rs.getObject("warehouse_id", UUID.class), rs.getString("code"), rs.getBigDecimal("balance"),
					rs.getBigDecimal("ledger")))
			.list();
	}

	@Scheduled(cron = "${app.jobs.ledger-check-cron:0 30 2 * * *}")
	void nightly() {
		int mismatches = jdbc.sql("SELECT count(*) FROM (" + MISMATCHES.formatted("true") + ") x")
			.query(Integer.class)
			.single();
		if (mismatches > 0) {
			log.error("Ledger check: {} balances differ from their movements", mismatches);
		}
		else {
			log.info("Ledger check: every balance matches its movements");
		}
	}
}
