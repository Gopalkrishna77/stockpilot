-- The stock ledger. Every change in stock is a permanent movement; balances follow the ledger in
-- the same transaction. See docs/PRD.md, section 4.

-- Rows that must never change. The demo clean-up may delete one expired demo organisation's rows
-- (see purging() in V2); nothing may ever edit them.
CREATE FUNCTION refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND purging(OLD.organization_id) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION '% rows cannot be changed or deleted', TG_TABLE_NAME;
END
$$;

CREATE TABLE stock_transfer (
    id               uuid PRIMARY KEY,
    organization_id  uuid NOT NULL REFERENCES organization (id),
    product_id       uuid NOT NULL,
    from_warehouse_id uuid NOT NULL,
    to_warehouse_id  uuid NOT NULL,
    quantity         numeric(19, 3) NOT NULL CHECK (quantity > 0),
    unit_cost        numeric(19, 4) NOT NULL CHECK (unit_cost >= 0),
    status           text NOT NULL CHECK (status IN ('IN_TRANSIT', 'RECEIVED', 'CANCELLED')),
    reference        text CHECK (length(reference) <= 60),
    note             text CHECK (length(note) <= 500),
    idempotency_key  text NOT NULL CHECK (length(idempotency_key) BETWEEN 8 AND 100),
    created_by       uuid NOT NULL REFERENCES app_user (id),
    created_at       timestamptz NOT NULL,
    closed_by        uuid REFERENCES app_user (id),
    closed_at        timestamptz,
    version          bigint NOT NULL DEFAULT 0,
    UNIQUE (organization_id, id),
    UNIQUE (organization_id, idempotency_key),
    CHECK (from_warehouse_id <> to_warehouse_id),
    CHECK ((status = 'IN_TRANSIT') = (closed_at IS NULL)),
    FOREIGN KEY (organization_id, product_id) REFERENCES product (organization_id, id),
    FOREIGN KEY (organization_id, from_warehouse_id) REFERENCES warehouse (organization_id, id),
    FOREIGN KEY (organization_id, to_warehouse_id) REFERENCES warehouse (organization_id, id)
);
CREATE INDEX stock_transfer_open_idx ON stock_transfer (organization_id, status, created_at DESC);

-- Stock set aside for an order. Available = on hand - reserved.
CREATE TABLE reservation (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    product_id      uuid NOT NULL,
    warehouse_id    uuid NOT NULL,
    quantity        numeric(19, 3) NOT NULL CHECK (quantity > 0),
    remaining       numeric(19, 3) NOT NULL CHECK (remaining >= 0 AND remaining <= quantity),
    status          text NOT NULL CHECK (status IN ('OPEN', 'FULFILLED', 'CANCELLED')),
    reference       text NOT NULL CHECK (length(reference) BETWEEN 1 AND 60),
    note            text CHECK (length(note) <= 500),
    idempotency_key text NOT NULL CHECK (length(idempotency_key) BETWEEN 8 AND 100),
    created_by      uuid NOT NULL REFERENCES app_user (id),
    created_at      timestamptz NOT NULL,
    closed_at       timestamptz,
    version         bigint NOT NULL DEFAULT 0,
    UNIQUE (organization_id, id),
    UNIQUE (organization_id, idempotency_key),
    CHECK ((status = 'OPEN') = (closed_at IS NULL)),
    CHECK (status <> 'FULFILLED' OR remaining = 0),
    FOREIGN KEY (organization_id, product_id) REFERENCES product (organization_id, id),
    FOREIGN KEY (organization_id, warehouse_id) REFERENCES warehouse (organization_id, id)
);
CREATE INDEX reservation_open_idx ON reservation (organization_id, product_id, warehouse_id) WHERE status = 'OPEN';

CREATE TABLE inventory_movement (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    product_id      uuid NOT NULL,
    warehouse_id    uuid NOT NULL,
    location_id     uuid,
    type            text NOT NULL CHECK (type IN ('RECEIPT', 'SHIPMENT', 'RETURN', 'ADJUSTMENT',
                                                  'TRANSFER_OUT', 'TRANSFER_IN', 'REVERSAL')),
    -- Positive into the warehouse, negative out of it, in the product's unit.
    quantity        numeric(19, 3) NOT NULL CHECK (quantity <> 0),
    -- Cost per unit this movement was valued at: the price paid on receipts, the average cost otherwise.
    unit_cost       numeric(19, 4) NOT NULL CHECK (unit_cost >= 0),
    -- On hand in this warehouse straight after the movement, for the running balance in the ledger.
    on_hand_after   numeric(19, 3) NOT NULL,
    reason          text CHECK (reason IN ('COUNT', 'DAMAGED', 'EXPIRED', 'LOST', 'FOUND', 'OTHER')),
    reference       text CHECK (length(reference) <= 60),
    note            text CHECK (length(note) <= 500),
    transfer_id     uuid,
    reservation_id  uuid,
    -- A reversal points at the movement it undoes; each movement can be reversed once.
    reverses_id     uuid UNIQUE REFERENCES inventory_movement (id),
    idempotency_key text CHECK (length(idempotency_key) BETWEEN 8 AND 100),
    created_by      uuid NOT NULL REFERENCES app_user (id),
    created_at      timestamptz NOT NULL,
    UNIQUE (organization_id, idempotency_key),
    CHECK ((type = 'ADJUSTMENT') = (reason IS NOT NULL)),
    CHECK ((type = 'REVERSAL') = (reverses_id IS NOT NULL)),
    CHECK ((type IN ('TRANSFER_OUT', 'TRANSFER_IN')) = (transfer_id IS NOT NULL)),
    CHECK (type NOT IN ('RECEIPT', 'RETURN', 'TRANSFER_IN') OR quantity > 0),
    CHECK (type NOT IN ('SHIPMENT', 'TRANSFER_OUT') OR quantity < 0),
    FOREIGN KEY (organization_id, product_id) REFERENCES product (organization_id, id),
    FOREIGN KEY (organization_id, warehouse_id) REFERENCES warehouse (organization_id, id),
    FOREIGN KEY (organization_id, location_id) REFERENCES location (organization_id, id),
    FOREIGN KEY (organization_id, transfer_id) REFERENCES stock_transfer (organization_id, id),
    FOREIGN KEY (organization_id, reservation_id) REFERENCES reservation (organization_id, id)
);
CREATE INDEX inventory_movement_product_idx ON inventory_movement (organization_id, product_id, warehouse_id, created_at DESC);
CREATE INDEX inventory_movement_org_idx ON inventory_movement (organization_id, created_at DESC);

CREATE TRIGGER inventory_movement_permanent BEFORE UPDATE OR DELETE ON inventory_movement
    FOR EACH ROW EXECUTE FUNCTION refuse_change();

-- What is in each warehouse now. Kept in step with the ledger in the same transaction; the
-- ledger check compares the two.
CREATE TABLE inventory_balance (
    organization_id uuid NOT NULL REFERENCES organization (id),
    product_id      uuid NOT NULL,
    warehouse_id    uuid NOT NULL,
    on_hand         numeric(19, 3) NOT NULL DEFAULT 0,
    reserved        numeric(19, 3) NOT NULL DEFAULT 0 CHECK (reserved >= 0),
    average_cost    numeric(19, 4) NOT NULL DEFAULT 0 CHECK (average_cost >= 0),
    updated_at      timestamptz NOT NULL,
    PRIMARY KEY (product_id, warehouse_id),
    FOREIGN KEY (organization_id, product_id) REFERENCES product (organization_id, id),
    FOREIGN KEY (organization_id, warehouse_id) REFERENCES warehouse (organization_id, id)
);
CREATE INDEX inventory_balance_org_idx ON inventory_balance (organization_id, warehouse_id);

-- The last line of defence: whatever the application does, stock can't go below zero, and more
-- can't be reserved than is on hand, unless the warehouse allows negative stock.
CREATE FUNCTION inventory_balance_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.on_hand < 0 OR NEW.reserved > NEW.on_hand)
       AND NOT (SELECT allow_negative_stock FROM warehouse WHERE id = NEW.warehouse_id) THEN
        RAISE EXCEPTION 'not enough stock' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END
$$;
CREATE TRIGGER inventory_balance_no_negative BEFORE INSERT OR UPDATE ON inventory_balance
    FOR EACH ROW EXECUTE FUNCTION inventory_balance_guard();
