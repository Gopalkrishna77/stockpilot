-- Forecast runs. Results are stored, not recomputed, so a forecast can later be compared with
-- the sales that actually happened. See docs/FORECASTING.md for the methods and measures.

CREATE TABLE forecast_run (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    method          text NOT NULL CHECK (method IN ('AUTO', 'MOVING_AVERAGE', 'SES', 'HOLT_WINTERS', 'CROSTON')),
    horizon_weeks   int NOT NULL CHECK (horizon_weeks BETWEEN 1 AND 26),
    -- The last complete week of sales the run learned from (a Monday).
    history_until   date NOT NULL,
    status          text NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED')),
    series_total    int NOT NULL DEFAULT 0,
    series_done     int NOT NULL DEFAULT 0,
    error           text,
    created_by      uuid NOT NULL REFERENCES app_user (id),
    created_at      timestamptz NOT NULL,
    finished_at     timestamptz,
    UNIQUE (organization_id, id)
);
CREATE INDEX forecast_run_org_idx ON forecast_run (organization_id, created_at DESC);
-- One run at a time per organisation.
CREATE UNIQUE INDEX forecast_run_active_idx ON forecast_run (organization_id) WHERE status IN ('QUEUED', 'RUNNING');

-- One product in one warehouse within a run.
CREATE TABLE forecast_series (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    run_id          uuid NOT NULL,
    product_id      uuid NOT NULL,
    warehouse_id    uuid NOT NULL,
    -- Null when there was nothing to forecast from; the note says why.
    method          text CHECK (method IN ('MOVING_AVERAGE', 'SES', 'HOLT_WINTERS', 'CROSTON')),
    parameters      jsonb NOT NULL DEFAULT '{}',
    history_weeks   int NOT NULL,
    zero_weeks      int NOT NULL,
    low_confidence  boolean NOT NULL,
    note            text,
    -- Backtest measures over every rolling origin; null when there wasn't enough history to test.
    mae             numeric(19, 4),
    rmse            numeric(19, 4),
    wape            numeric(9, 4),
    bias            numeric(9, 4),
    origins         int NOT NULL DEFAULT 0,
    -- Every method tried, with its measures, so the choice can be explained.
    candidates      jsonb NOT NULL DEFAULT '[]',
    -- The forecasts made at the last backtest origin, next to what actually sold.
    backtest        jsonb NOT NULL DEFAULT '[]',
    UNIQUE (run_id, product_id, warehouse_id),
    UNIQUE (organization_id, id),
    FOREIGN KEY (organization_id, run_id) REFERENCES forecast_run (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, product_id) REFERENCES product (organization_id, id),
    FOREIGN KEY (organization_id, warehouse_id) REFERENCES warehouse (organization_id, id)
);
CREATE INDEX forecast_series_product_idx ON forecast_series (organization_id, product_id, warehouse_id);

CREATE TABLE forecast_value (
    series_id  uuid NOT NULL REFERENCES forecast_series (id) ON DELETE CASCADE,
    week_start date NOT NULL CHECK (extract(isodow FROM week_start) = 1),
    quantity   numeric(19, 3) NOT NULL CHECK (quantity >= 0),
    -- An 80% range: the forecast plus or minus 1.28 times the backtest RMSE, never below zero.
    low        numeric(19, 3) NOT NULL CHECK (low >= 0),
    high       numeric(19, 3) NOT NULL,
    PRIMARY KEY (series_id, week_start),
    CHECK (low <= quantity AND quantity <= high)
);
