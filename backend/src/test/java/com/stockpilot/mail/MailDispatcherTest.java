package com.stockpilot.mail;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionTemplate;

import com.stockpilot.IntegrationTest;

/** Delivery with a pretend provider that fails on demand. */
@Import(MailDispatcherTest.FakeProvider.class)
class MailDispatcherTest extends IntegrationTest {

	@TestConfiguration
	static class FakeProvider {

		@Bean
		@Primary
		FakeSender fakeSender() {
			return new FakeSender();
		}
	}

	static class FakeSender implements EmailSender {

		final List<OutgoingEmail> sent = new ArrayList<>();
		int failuresToGo;

		@Override
		public boolean live() {
			return true;
		}

		@Override
		public String send(OutgoingEmail email) {
			if (failuresToGo > 0) {
				failuresToGo--;
				throw new IllegalStateException("Provider is down");
			}
			sent.add(email);
			return "provider-" + sent.size();
		}
	}

	@Autowired
	MailOutbox outbox;

	@Autowired
	MailDispatcher dispatcher;

	@Autowired
	FakeSender sender;

	@Autowired
	TransactionTemplate transactions;

	UUID organization;

	@BeforeEach
	void setUp() throws Exception {
		register("Acme", "Ada", "ada@example.test");
		organization = jdbc.sql("SELECT id FROM organization").query(UUID.class).single();
		sender.sent.clear();
		sender.failuresToGo = 0;
	}

	UUID queue() {
		return transactions.execute(s -> outbox.enqueue(organization, "test", "bo@example.test", "Hi", "Hello"));
	}

	String status(UUID id) {
		return jdbc.sql("SELECT status FROM email_message WHERE id = :id").param("id", id).query(String.class).single();
	}

	@Test
	void queuedEmailIsDeliveredOnce() {
		// Registering queued nothing, so only this message is waiting.
		UUID id = queue();
		assertThat(status(id)).isEqualTo("PENDING");
		assertThat(dispatcher.dispatchDue()).isEqualTo(1);
		assertThat(dispatcher.dispatchDue()).isZero();
		assertThat(status(id)).isEqualTo("SENT");
		assertThat(sender.sent).hasSize(1);
		assertThat(jdbc.sql("SELECT provider_message_id FROM email_message").query(String.class).single())
			.isEqualTo("provider-1");
	}

	@Test
	void aFailureIsRetriedLaterNotStraightAway() {
		UUID id = queue();
		sender.failuresToGo = 1;
		dispatcher.dispatchDue();
		assertThat(status(id)).isEqualTo("PENDING");
		assertThat(dispatcher.dispatchDue()).as("waits before retrying").isZero();

		jdbc.sql("UPDATE email_message SET next_attempt_at = now()").update();
		dispatcher.dispatchDue();
		assertThat(status(id)).isEqualTo("SENT");
		assertThat(jdbc.sql("SELECT attempts FROM email_message").query(Integer.class).single()).isEqualTo(2);
	}

	@Test
	void afterThreeFailuresTheMessageIsMarkedFailedWithTheReason() {
		UUID id = queue();
		sender.failuresToGo = 10;
		for (int i = 0; i < 3; i++) {
			jdbc.sql("UPDATE email_message SET next_attempt_at = now() WHERE status = 'PENDING'").update();
			dispatcher.dispatchDue();
		}
		assertThat(status(id)).isEqualTo("FAILED");
		assertThat(jdbc.sql("SELECT last_error FROM email_message").query(String.class).single())
			.isEqualTo("Provider is down");
		assertThat(sender.sent).isEmpty();
	}
}
