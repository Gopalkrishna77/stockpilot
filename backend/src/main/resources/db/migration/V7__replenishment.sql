-- Replenishment: how much to order, and why. Every recommendation keeps the inputs it used,
-- so it can be explained later even after a supplier's terms change. See docs/PRD.md, section 5.

-- Organisation-wide defaults, used where a product has no rule of its own.
CREATE TABLE replenishment_settings (
    organization_id    uuid PRIMARY KEY REFERENCES organization (id),
    service_level      numeric(5, 4) NOT NULL DEFAULT 0.95 CHECK (service_level BETWEEN 0.5 AND 0.999),
    review_period_days int NOT NULL DEFAULT 7 CHECK (review_period_days BETWEEN 1 AND 90),
    updated_at         timestamptz NOT NULL
);

-- A rule for one product in one warehouse, overriding the defaults.
CREATE TABLE replenishment_policy (
    organization_id    uuid NOT NULL REFERENCES organization (id),
    product_id         uuid NOT NULL,
    warehouse_id       uuid NOT NULL,
    -- Null means "use the organisation's default".
    service_level      numeric(5, 4) CHECK (service_level BETWEEN 0.5 AND 0.999),
    review_period_days int CHECK (review_period_days BETWEEN 1 AND 90),
    -- For items without a usable forecast: reorder up to max when the position falls below min.
    min_quantity       numeric(19, 3) CHECK (min_quantity >= 0),
    max_quantity       numeric(19, 3) CHECK (max_quantity > 0),
    -- Never suggest orders, for example for a product being discontinued.
    excluded           boolean NOT NULL DEFAULT false,
    updated_by         uuid NOT NULL REFERENCES app_user (id),
    updated_at         timestamptz NOT NULL,
    PRIMARY KEY (product_id, warehouse_id),
    CHECK (min_quantity IS NULL OR max_quantity IS NULL OR max_quantity >= min_quantity),
    FOREIGN KEY (organization_id, product_id) REFERENCES product (organization_id, id),
    FOREIGN KEY (organization_id, warehouse_id) REFERENCES warehouse (organization_id, id)
);

CREATE TABLE replenishment_run (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    -- The forecast it used; null if there was none yet.
    forecast_run_id uuid,
    created_by      uuid NOT NULL REFERENCES app_user (id),
    created_at      timestamptz NOT NULL,
    UNIQUE (organization_id, id),
    FOREIGN KEY (organization_id, forecast_run_id) REFERENCES forecast_run (organization_id, id)
);
CREATE INDEX replenishment_run_org_idx ON replenishment_run (organization_id, created_at DESC);

CREATE TABLE reorder_recommendation (
    id                 uuid PRIMARY KEY,
    organization_id    uuid NOT NULL REFERENCES organization (id),
    run_id             uuid NOT NULL,
    product_id         uuid NOT NULL,
    warehouse_id       uuid NOT NULL,
    supplier_id        uuid,
    -- ORDER: below the reorder point. ENOUGH: no order needed. NO_FORECAST, NO_SUPPLIER: can't be worked out.
    status             text NOT NULL CHECK (status IN ('ORDER', 'ENOUGH', 'NO_FORECAST', 'NO_SUPPLIER', 'EXCLUDED')),
    method             text NOT NULL CHECK (method IN ('FORECAST', 'MIN_MAX', 'NONE')),
    -- Every input, as used.
    service_level      numeric(5, 4),
    z                  numeric(9, 4),
    lead_time_days     int,
    review_period_days int,
    cover_days         int,
    sigma_weekly       numeric(19, 4),
    lead_time_demand   numeric(19, 3),
    review_demand      numeric(19, 3),
    safety_stock       numeric(19, 3),
    reorder_point      numeric(19, 3),
    on_hand            numeric(19, 3) NOT NULL,
    in_transit         numeric(19, 3) NOT NULL,
    on_order           numeric(19, 3) NOT NULL,
    reserved           numeric(19, 3) NOT NULL,
    position           numeric(19, 3) NOT NULL,
    min_order_qty      numeric(19, 3),
    order_multiple     numeric(19, 3),
    unit_price         numeric(19, 4),
    -- Before rounding to the supplier's minimum and multiple, then after.
    raw_quantity       numeric(19, 3) NOT NULL DEFAULT 0,
    suggested_quantity numeric(19, 3) NOT NULL DEFAULT 0 CHECK (suggested_quantity >= 0),
    -- Each step of the sum, in words and figures, for the screen.
    steps              jsonb NOT NULL DEFAULT '[]',
    note               text,
    -- What a person decided. An override keeps the suggestion and adds the new quantity and why.
    decision           text NOT NULL DEFAULT 'PENDING' CHECK (decision IN ('PENDING', 'ACCEPTED', 'OVERRIDDEN', 'DISMISSED')),
    final_quantity     numeric(19, 3) CHECK (final_quantity >= 0),
    decision_reason    text CHECK (length(decision_reason) <= 500),
    decided_by         uuid REFERENCES app_user (id),
    decided_at         timestamptz,
    UNIQUE (run_id, product_id, warehouse_id),
    UNIQUE (organization_id, id),
    CHECK ((decision = 'PENDING') = (decided_at IS NULL)),
    CHECK (decision <> 'OVERRIDDEN' OR (decision_reason IS NOT NULL AND final_quantity IS NOT NULL)),
    FOREIGN KEY (organization_id, run_id) REFERENCES replenishment_run (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, product_id) REFERENCES product (organization_id, id),
    FOREIGN KEY (organization_id, warehouse_id) REFERENCES warehouse (organization_id, id),
    FOREIGN KEY (organization_id, supplier_id) REFERENCES supplier (organization_id, id)
);
CREATE INDEX reorder_recommendation_run_idx ON reorder_recommendation (run_id, status);
