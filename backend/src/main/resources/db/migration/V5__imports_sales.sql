-- CSV imports and sales history. An import is checked completely before anything is saved;
-- each one keeps its file, its column mapping, every row's problems and what it created.

CREATE TABLE import_batch (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    type            text NOT NULL CHECK (type IN ('PRODUCTS', 'OPENING_STOCK', 'SALES')),
    file_name       text NOT NULL CHECK (length(file_name) BETWEEN 1 AND 200),
    -- SHA-256 of the file, to spot the same file imported twice.
    file_hash       bytea NOT NULL,
    content         text NOT NULL CHECK (octet_length(content) <= 5242880),
    row_count       int NOT NULL CHECK (row_count BETWEEN 0 AND 50000),
    headers         jsonb NOT NULL,
    -- Field name -> column header, chosen by the person importing.
    mapping         jsonb,
    -- For sales: where the figures came from (for example "Online shop") and how dates are written.
    source          text CHECK (length(source) <= 60),
    date_format     text CHECK (date_format IN ('ISO', 'DMY', 'MDY')),
    status          text NOT NULL CHECK (status IN ('UPLOADED', 'VALIDATED', 'COMMITTED', 'UNDONE')),
    valid_rows      int NOT NULL DEFAULT 0,
    error_rows      int NOT NULL DEFAULT 0,
    duplicate_rows  int NOT NULL DEFAULT 0,
    -- Rows left out on purpose at commit; never left out silently.
    skipped_rows    int NOT NULL DEFAULT 0,
    created_by      uuid NOT NULL REFERENCES app_user (id),
    created_at      timestamptz NOT NULL,
    committed_by    uuid REFERENCES app_user (id),
    committed_at    timestamptz,
    undone_by       uuid REFERENCES app_user (id),
    undone_at       timestamptz,
    version         bigint NOT NULL DEFAULT 0,
    UNIQUE (organization_id, id),
    CHECK ((status IN ('COMMITTED', 'UNDONE')) = (committed_at IS NOT NULL)),
    CHECK ((status = 'UNDONE') = (undone_at IS NOT NULL))
);
CREATE INDEX import_batch_org_idx ON import_batch (organization_id, created_at DESC);
-- The same file can be committed once, unless that import was undone.
CREATE UNIQUE INDEX import_batch_file_idx ON import_batch (organization_id, type, file_hash) WHERE status = 'COMMITTED';

CREATE TABLE import_row_error (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    batch_id   uuid NOT NULL REFERENCES import_batch (id) ON DELETE CASCADE,
    row_number int NOT NULL CHECK (row_number >= 2),
    field      text,
    value      text CHECK (length(value) <= 200),
    message    text NOT NULL,
    duplicate  boolean NOT NULL DEFAULT false
);
CREATE INDEX import_row_error_batch_idx ON import_row_error (batch_id, row_number);

-- What a committed import created, so it can be undone.
CREATE TABLE import_created (
    batch_id    uuid NOT NULL REFERENCES import_batch (id) ON DELETE CASCADE,
    entity_type text NOT NULL CHECK (entity_type IN ('PRODUCT', 'CATEGORY', 'MOVEMENT')),
    entity_id   uuid NOT NULL,
    PRIMARY KEY (batch_id, entity_type, entity_id)
);

-- Demand history. It describes what customers bought; it does not move stock.
CREATE TABLE sales_transaction (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    import_batch_id uuid NOT NULL,
    product_id      uuid NOT NULL,
    warehouse_id    uuid NOT NULL,
    sold_on         date NOT NULL,
    quantity        numeric(19, 3) NOT NULL CHECK (quantity >= 0),
    returned        numeric(19, 3) NOT NULL DEFAULT 0 CHECK (returned >= 0),
    channel         text CHECK (length(channel) <= 40),
    source          text CHECK (length(source) <= 60),
    external_ref    text CHECK (length(external_ref) <= 60),
    -- The source and reference when there is one, otherwise the row's own content: two rows with
    -- the same key are the same sale.
    dedupe_key      text NOT NULL,
    created_at      timestamptz NOT NULL,
    UNIQUE (organization_id, dedupe_key),
    CHECK (quantity > 0 OR returned > 0),
    FOREIGN KEY (organization_id, import_batch_id) REFERENCES import_batch (organization_id, id),
    FOREIGN KEY (organization_id, product_id) REFERENCES product (organization_id, id),
    FOREIGN KEY (organization_id, warehouse_id) REFERENCES warehouse (organization_id, id)
);
CREATE INDEX sales_transaction_product_idx ON sales_transaction (organization_id, product_id, warehouse_id, sold_on);
CREATE INDEX sales_transaction_date_idx ON sales_transaction (organization_id, sold_on DESC);
CREATE INDEX sales_transaction_batch_idx ON sales_transaction (import_batch_id);
