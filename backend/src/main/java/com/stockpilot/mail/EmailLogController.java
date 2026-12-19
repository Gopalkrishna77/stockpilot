package com.stockpilot.mail;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;

/**
 * The organisation's outgoing email: invitations and notifications, with their delivery
 * status. In the demo, and wherever real sending is off, this is where "sent" email can be read.
 */
@RestController
class EmailLogController {

	private final MailOutbox outbox;

	EmailLogController(MailOutbox outbox) {
		this.outbox = outbox;
	}

	@GetMapping("/api/v1/emails")
	List<MailOutbox.Message> list(CurrentMember member) {
		member.require(Permission.MANAGE_SETTINGS);
		return outbox.forOrganization(member.organizationId(), 100);
	}
}
