package com.stockpilot.forecasting;

import java.util.UUID;

/** Published when a forecast run has finished successfully. */
public record ForecastFinished(UUID organizationId, UUID runId, UUID startedBy) {
}
