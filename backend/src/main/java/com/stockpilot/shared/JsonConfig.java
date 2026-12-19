package com.stockpilot.shared;

import java.math.BigDecimal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.module.SimpleModule;

@Configuration
class JsonConfig {

	/**
	 * Sends every decimal as a plain string, such as "1061.99". JavaScript numbers are binary
	 * floating point and would silently change some amounts.
	 */
	@Bean
	JacksonModule decimalsAsStrings() {
		SimpleModule module = new SimpleModule("decimals-as-strings");
		module.addSerializer(BigDecimal.class, new ValueSerializer<BigDecimal>() {
			@Override
			public void serialize(BigDecimal value, JsonGenerator gen, SerializationContext context) {
				gen.writeString(value.toPlainString());
			}
		});
		return module;
	}
}
