package com.stockpilot.mail;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers queued email. Each message is claimed with SKIP LOCKED, so several workers never
 * send the same one. A failure is retried after 1, 5 and 30 minutes, then marked FAILED so a
 * person can see it.
 *
 * <p>One gap remains: if the provider accepts a message and this server crashes before
 * recording that, the message is sent again on retry. Avoiding it fully needs provider-side
 * idempotency, which Brevo's basic API does not offer.
 */
@Component
public class MailDispatcher {

	static final int MAX_ATTEMPTS = 3;
	private static final List<Duration> BACKOFF = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5),
			Duration.ofMinutes(30));
	private static final Logger log = LoggerFactory.getLogger(MailDispatcher.class);

	private final JdbcClient jdbc;
	private final EmailSender sender;
	private final TransactionTemplate transactions;

	MailDispatcher(JdbcClient jdbc, EmailSender sender, TransactionTemplate transactions) {
		this.jdbc = jdbc;
		this.sender = sender;
		this.transactions = transactions;
	}

	@Scheduled(fixedDelayString = "${app.mail.dispatch-every:PT20S}", initialDelayString = "PT30S")
	public void scheduled() {
		if (sender.live()) {
			dispatchDue();
		}
	}

	/** Sends what is due now. Returns how many messages were attempted. */
	public int dispatchDue() {
		int attempted = 0;
		while (attempted < 50 && Boolean.TRUE.equals(transactions.execute(status -> sendOne()))) {
			attempted++;
		}
		return attempted;
	}

	private boolean sendOne() {
		var next = jdbc.sql("""
				SELECT id, to_address, subject, body_text, attempts FROM email_message
				WHERE status = 'PENDING' AND next_attempt_at <= now()
				ORDER BY next_attempt_at
				LIMIT 1
				FOR UPDATE SKIP LOCKED
				""")
			.query((rs, n) -> new Object[] { rs.getObject(1, UUID.class),
					new EmailSender.OutgoingEmail(rs.getString(2), rs.getString(3), rs.getString(4)), rs.getInt(5) })
			.optional();
		if (next.isEmpty()) {
			return false;
		}
		UUID id = (UUID) next.get()[0];
		EmailSender.OutgoingEmail email = (EmailSender.OutgoingEmail) next.get()[1];
		int attempts = (int) next.get()[2] + 1;
		try {
			String providerId = sender.send(email);
			jdbc.sql("""
					UPDATE email_message SET status = 'SENT', sent_at = now(), attempts = :attempts,
					       provider_message_id = :providerId, last_error = NULL, next_attempt_at = NULL
					WHERE id = :id
					""").param("id", id).param("attempts", attempts).param("providerId", providerId).update();
		}
		catch (Exception ex) {
			boolean giveUp = attempts >= MAX_ATTEMPTS;
			log.warn("Email {} failed (attempt {} of {}): {}", id, attempts, MAX_ATTEMPTS, ex.getMessage());
			jdbc.sql("""
					UPDATE email_message SET attempts = :attempts, last_error = :error,
					       status = CASE WHEN :giveUp THEN 'FAILED' ELSE 'PENDING' END,
					       next_attempt_at = CASE WHEN :giveUp THEN NULL ELSE now() + CAST(:wait AS interval) END
					WHERE id = :id
					""")
				.param("id", id)
				.param("attempts", attempts)
				.param("error", String.valueOf(ex.getMessage()).substring(0, Math.min(500, String.valueOf(ex.getMessage()).length())))
				.param("giveUp", giveUp)
				.param("wait", BACKOFF.get(Math.min(attempts - 1, BACKOFF.size() - 1)).toSeconds() + " seconds")
				.update();
		}
		return true;
	}
}
