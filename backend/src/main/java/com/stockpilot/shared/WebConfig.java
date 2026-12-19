package com.stockpilot.shared;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class WebConfig implements WebMvcConfigurer {

	private final String webOrigin;

	WebConfig(@Value("${app.web-origin}") String webOrigin) {
		this.webOrigin = webOrigin;
	}

	/**
	 * Only the wake-up check is called across origins. Everything under /api reaches us
	 * through the web host's proxy, so it needs no CORS access at all.
	 */
	@Override
	public void addCorsMappings(CorsRegistry registry) {
		registry.addMapping("/health").allowedOrigins(webOrigin).allowedMethods("GET").allowCredentials(false);
	}
}
