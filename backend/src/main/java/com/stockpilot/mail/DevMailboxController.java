package com.stockpilot.mail;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Shows every captured email to anyone, including password-reset links. It exists only for
 * local development and must never be switched on for a public site.
 */
@RestController
@ConditionalOnBooleanProperty("app.dev-mailbox")
class DevMailboxController {

	private final MailOutbox outbox;

	DevMailboxController(MailOutbox outbox) {
		this.outbox = outbox;
	}

	@GetMapping("/api/v1/dev/mailbox")
	List<MailOutbox.Message> latest() {
		return outbox.latest(50);
	}
}
