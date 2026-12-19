package com.stockpilot.purchasing;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.stockpilot.identity.CurrentMember;

/**
 * Builds the demo's purchase orders through the normal rules. Orders that were sent "days ago"
 * have their dates moved back afterwards, so the demo shows lead times and a late delivery.
 */
@Component
public class DemoPurchasing {

	public record DemoLine(UUID productId, String quantity, BigDecimal unitPrice) {
	}

	private final PurchaseOrderService orders;
	private final JdbcClient jdbc;

	DemoPurchasing(PurchaseOrderService orders, JdbcClient jdbc) {
		this.orders = orders;
		this.jdbc = jdbc;
	}

	public UUID draft(CurrentMember buyer, UUID supplier, UUID warehouse, String note, List<DemoLine> lines) {
		List<PurchaseOrderController.LineRequest> requests = lines.stream()
			.map(l -> new PurchaseOrderController.LineRequest(l.productId(), new BigDecimal(l.quantity()), l.unitPrice()))
			.toList();
		return orders.create(buyer, new PurchaseOrderController.OrderRequest(supplier, warehouse, note, requests,
				UUID.randomUUID().toString()));
	}

	public void approve(CurrentMember approver, UUID order) {
		orders.approve(approver, order);
	}

	/** Sends the order, then dates it (and its drafting and approval) {@code daysAgo} days back. */
	public void send(CurrentMember buyer, UUID order, String via, int daysAgo) {
		orders.send(buyer, order, via);
		jdbc.sql("""
				UPDATE purchase_order SET sent_at = now() - make_interval(days => :days),
				       approved_at = now() - make_interval(days => :days, hours => 3),
				       created_at = now() - make_interval(days => :days, hours => 20),
				       expected_on = CAST(now() - make_interval(days => :days) AS date) + lead_time_days
				WHERE id = :id
				""").param("days", daysAgo).param("id", order).update();
	}

	/** Receives the given quantities, by product. */
	public void receive(CurrentMember receiver, UUID order, String deliveryNote, Map<UUID, String> quantities) {
		List<PurchaseOrderController.ReceiptLine> lines = new ArrayList<>();
		jdbc.sql("SELECT id, product_id FROM purchase_order_line WHERE purchase_order_id = :id ORDER BY line_no")
			.param("id", order)
			.query((rs, n) -> {
				String quantity = quantities.get(rs.getObject(2, UUID.class));
				if (quantity != null) {
					lines.add(new PurchaseOrderController.ReceiptLine(rs.getObject(1, UUID.class), new BigDecimal(quantity)));
				}
				return null;
			})
			.list();
		orders.receive(receiver, order, new PurchaseOrderController.ReceiptRequest(lines, deliveryNote, null,
				UUID.randomUUID().toString()));
	}
}
