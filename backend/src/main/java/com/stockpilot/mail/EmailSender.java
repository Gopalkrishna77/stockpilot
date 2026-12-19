package com.stockpilot.mail;

/** Delivers one email. Implementations throw when delivery fails, so the outbox can retry. */
public interface EmailSender {

	record OutgoingEmail(String to, String subject, String body) {
	}

	/** False when messages are only captured locally and never leave the machine. */
	boolean live();

	/** Returns the provider's ID for the message. */
	String send(OutgoingEmail email) throws Exception;
}
