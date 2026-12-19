package com.stockpilot.mail;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Chooses how email leaves the application. The default captures it locally (see the dev
 * mailbox). Setting app.mail.provider=brevo and an API key sends real email through Brevo's
 * HTTPS API, which works on hosts that block SMTP ports.
 */
@Configuration
class MailConfig {

	@Bean
	@ConditionalOnProperty(name = "app.mail.provider", havingValue = "brevo")
	EmailSender brevoSender(@Value("${app.mail.brevo-api-key}") String apiKey,
			@Value("${app.mail.from-email}") String fromEmail, @Value("${app.mail.from-name}") String fromName,
			@Value("${app.mail.brevo-url:https://api.brevo.com}") String baseUrl) {
		if (apiKey.isBlank() || fromEmail.isBlank()) {
			throw new IllegalStateException("app.mail.brevo-api-key and app.mail.from-email are needed for Brevo");
		}
		SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
		timeouts.setConnectTimeout(Duration.ofSeconds(5));
		timeouts.setReadTimeout(Duration.ofSeconds(15));
		RestClient client = RestClient.builder()
			.baseUrl(baseUrl)
			.requestFactory(timeouts)
			.defaultHeader("api-key", apiKey)
			.build();
		return new EmailSender() {
			@Override
			public boolean live() {
				return true;
			}

			@Override
			public String send(OutgoingEmail email) {
				Map<?, ?> response = client.post()
					.uri("/v3/smtp/email")
					.contentType(MediaType.APPLICATION_JSON)
					.body(Map.of("sender", Map.of("email", fromEmail, "name", fromName), "to",
							List.of(Map.of("email", email.to())), "subject", email.subject(), "textContent",
							email.body()))
					.retrieve()
					.body(Map.class);
				return response == null ? null : String.valueOf(response.get("messageId"));
			}
		};
	}

	@Bean
	@ConditionalOnMissingBean
	EmailSender capturingSender() {
		return new EmailSender() {
			@Override
			public boolean live() {
				return false;
			}

			@Override
			public String send(OutgoingEmail email) {
				throw new IllegalStateException("Captured email is never sent");
			}
		};
	}
}
