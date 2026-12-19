package com.stockpilot.shared;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Background work (sending email, the nightly ledger check, demo clean-up). Tests switch it off and run jobs directly. */
@Configuration
@EnableScheduling
@ConditionalOnBooleanProperty(name = "app.scheduling", matchIfMissing = true)
class SchedulingConfig {
}
