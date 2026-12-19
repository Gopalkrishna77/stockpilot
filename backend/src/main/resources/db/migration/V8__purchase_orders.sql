-- Purchase orders: drafted (by hand or from accepted reorder suggestions), approved by someone
-- other than the person who drafted them, marked as sent, then received in one or more parts.

-- The next order number for each organisation. Numbers are never reused, even when an order is
-- cancelled, so a supplier never sees the same number twice.
CREATE TABLE purchase_order_sequence (
    organization_id uuid PRIMARY KEY REFERENCES organization (id),
    next_value      int NOT NULL CHECK (next_value > 0)
);

CREATE TABLE purchase_order (
    id                 uuid PRIMARY KEY,
    organization_id    uuid NOT NULL REFERENCES organization (id),
    -- Prefix from the organisation's settings at the time, then a running number: PO-00042.
    number             text NOT NULL CHECK (length(number) BETWEEN 1 AND 30),
    supplier_id        uuid NOT NULL,
    warehouse_id       uuid NOT NULL,
    status             text NOT NULL CHECK (status IN ('DRAFT', 'APPROVED', 'SENT', 'PARTLY_RECEIVED', 'RECEIVED',
                                                       'CLOSED', 'CANCELLED')),
    currency           text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    -- Days the supplier needs, from its terms when the order was drafted. The expected date is
    -- this many days after the order is sent.
    lead_time_days     int NOT NULL CHECK (lead_time_days BETWEEN 0 AND 365),
    expected_on        date,
    note               text CHECK (length(note) <= 1000),
    idempotency_key    text NOT NULL CHECK (length(idempotency_key) BETWEEN 8 AND 100),
    created_by         uuid NOT NULL REFERENCES app_user (id),
    created_at         timestamptz NOT NULL,
    updated_at         timestamptz NOT NULL,
    approved_by        uuid REFERENCES app_user (id),
    approved_at        timestamptz,
    sent_by            uuid REFERENCES app_user (id),
    sent_at            timestamptz,
    sent_via           text CHECK (length(sent_via) <= 100),
    -- Days from sending to the first delivery: the lead time the supplier actually achieved.
    actual_lead_time_days int CHECK (actual_lead_time_days >= 0),
    first_received_at  timestamptz,
    closed_by          uuid REFERENCES app_user (id),
    closed_at          timestamptz,
    close_reason       text CHECK (length(close_reason) <= 500),
    version            int NOT NULL DEFAULT 0,
    UNIQUE (organization_id, id),
    UNIQUE (organization_id, number),
    UNIQUE (organization_id, idempotency_key),
    CHECK ((status = 'DRAFT') = (approved_at IS NULL) OR status = 'CANCELLED'),
    CHECK ((status IN ('DRAFT', 'APPROVED')) = (sent_at IS NULL) OR status = 'CANCELLED'),
    CHECK ((status IN ('RECEIVED', 'CLOSED', 'CANCELLED')) = (closed_at IS NOT NULL)),
    CHECK (status NOT IN ('CLOSED', 'CANCELLED') OR close_reason IS NOT NULL),
    FOREIGN KEY (organization_id, supplier_id) REFERENCES supplier (organization_id, id),
    FOREIGN KEY (organization_id, warehouse_id) REFERENCES warehouse (organization_id, id)
);
CREATE INDEX purchase_order_org_idx ON purchase_order (organization_id, status, created_at DESC);
CREATE INDEX purchase_order_supplier_idx ON purchase_order (organization_id, supplier_id);

CREATE TABLE purchase_order_line (
    id                uuid PRIMARY KEY,
    organization_id   uuid NOT NULL REFERENCES organization (id),
    purchase_order_id uuid NOT NULL,
    line_no           int NOT NULL CHECK (line_no > 0),
    product_id        uuid NOT NULL,
    quantity          numeric(19, 3) NOT NULL CHECK (quantity > 0),
    unit_price        numeric(19, 4) NOT NULL CHECK (unit_price >= 0),
    received_quantity numeric(19, 3) NOT NULL DEFAULT 0 CHECK (received_quantity >= 0),
    -- The reorder suggestion this line was made from, if any. A suggestion goes on one order at most.
    recommendation_id uuid UNIQUE REFERENCES reorder_recommendation (id),
    UNIQUE (purchase_order_id, product_id),
    UNIQUE (purchase_order_id, line_no),
    -- Up to 10% more than ordered can be received; more needs a new order.
    CHECK (received_quantity <= quantity * 1.1),
    FOREIGN KEY (organization_id, purchase_order_id) REFERENCES purchase_order (organization_id, id),
    FOREIGN KEY (organization_id, product_id) REFERENCES product (organization_id, id)
);
CREATE INDEX purchase_order_line_product_idx ON purchase_order_line (organization_id, product_id);

-- One delivery against an order. Its lines point at the ledger movements they posted.
CREATE TABLE goods_receipt (
    id                uuid PRIMARY KEY,
    organization_id   uuid NOT NULL REFERENCES organization (id),
    purchase_order_id uuid NOT NULL,
    delivery_note     text CHECK (length(delivery_note) <= 60),
    note              text CHECK (length(note) <= 500),
    idempotency_key   text NOT NULL CHECK (length(idempotency_key) BETWEEN 8 AND 100),
    received_by       uuid NOT NULL REFERENCES app_user (id),
    received_at       timestamptz NOT NULL,
    UNIQUE (organization_id, idempotency_key),
    FOREIGN KEY (organization_id, purchase_order_id) REFERENCES purchase_order (organization_id, id)
);
CREATE INDEX goods_receipt_order_idx ON goods_receipt (purchase_order_id, received_at);

CREATE TABLE goods_receipt_line (
    organization_id uuid NOT NULL REFERENCES organization (id),
    receipt_id  uuid NOT NULL REFERENCES goods_receipt (id),
    line_id     uuid NOT NULL REFERENCES purchase_order_line (id),
    quantity    numeric(19, 3) NOT NULL CHECK (quantity > 0),
    movement_id uuid NOT NULL UNIQUE REFERENCES inventory_movement (id),
    PRIMARY KEY (receipt_id, line_id)
);

-- Receipts are a permanent record, like the ledger they post to.
CREATE TRIGGER goods_receipt_permanent BEFORE UPDATE OR DELETE ON goods_receipt
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
CREATE TRIGGER goods_receipt_line_permanent BEFORE UPDATE OR DELETE ON goods_receipt_line
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
