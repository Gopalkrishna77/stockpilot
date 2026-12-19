-- Products, suppliers and warehouses: the master data every stock movement points at.
-- Rows are archived, never deleted, once anything refers to them. Foreign keys include
-- organization_id, so a row can never point into another organisation.

CREATE TABLE product_category (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    name            text NOT NULL CHECK (length(name) BETWEEN 1 AND 60),
    created_at      timestamptz NOT NULL,
    UNIQUE (organization_id, id)
);
CREATE UNIQUE INDEX product_category_name_idx ON product_category (organization_id, lower(name));

CREATE TABLE product (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    sku             text NOT NULL CHECK (sku ~ '^[A-Za-z0-9][A-Za-z0-9._/-]{0,39}$'),
    name            text NOT NULL CHECK (length(name) BETWEEN 1 AND 200),
    category_id     uuid,
    -- Quantities are kept in this unit. KG and L allow 3 decimal places; the rest are whole.
    unit            text NOT NULL CHECK (unit IN ('EACH', 'CASE', 'PACK', 'BAG', 'BOTTLE', 'KG', 'L')),
    -- GTIN/EAN/UPC: 8, 12, 13 or 14 digits.
    barcode         text CHECK (barcode ~ '^([0-9]{8}|[0-9]{12,14})$'),
    -- Standard cost per unit, used until receipts give an average cost.
    unit_cost       numeric(19, 4) CHECK (unit_cost >= 0),
    description     text CHECK (length(description) <= 2000),
    archived_at     timestamptz,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    version         bigint NOT NULL DEFAULT 0,
    UNIQUE (organization_id, id),
    FOREIGN KEY (organization_id, category_id) REFERENCES product_category (organization_id, id)
);
CREATE UNIQUE INDEX product_sku_idx ON product (organization_id, lower(sku));
CREATE UNIQUE INDEX product_barcode_idx ON product (organization_id, barcode) WHERE barcode IS NOT NULL;
CREATE INDEX product_name_idx ON product (organization_id, lower(name));
CREATE INDEX product_category_idx ON product (organization_id, category_id);

CREATE TABLE supplier (
    id                     uuid PRIMARY KEY,
    organization_id        uuid NOT NULL REFERENCES organization (id),
    name                   text NOT NULL CHECK (length(name) BETWEEN 1 AND 120),
    contact_name           text CHECK (length(contact_name) <= 100),
    email                  text CHECK (length(email) <= 254),
    phone                  text CHECK (length(phone) <= 40),
    website                text CHECK (length(website) <= 200),
    address_line1          text CHECK (length(address_line1) <= 200),
    city                   text CHECK (length(city) <= 100),
    country_code           text CHECK (country_code ~ '^[A-Z]{2}$'),
    -- Used for any product without a lead time of its own.
    default_lead_time_days int NOT NULL DEFAULT 7 CHECK (default_lead_time_days BETWEEN 0 AND 365),
    notes                  text CHECK (length(notes) <= 2000),
    archived_at            timestamptz,
    created_at             timestamptz NOT NULL,
    updated_at             timestamptz NOT NULL,
    UNIQUE (organization_id, id)
);
CREATE UNIQUE INDEX supplier_name_idx ON supplier (organization_id, lower(name));

-- What a supplier sells us, and on what terms.
CREATE TABLE supplier_product (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    supplier_id     uuid NOT NULL,
    product_id      uuid NOT NULL,
    supplier_sku    text CHECK (length(supplier_sku) <= 60),
    unit_price      numeric(19, 4) CHECK (unit_price >= 0),
    -- Empty means the supplier's default.
    lead_time_days  int CHECK (lead_time_days BETWEEN 0 AND 365),
    min_order_qty   numeric(19, 3) NOT NULL DEFAULT 1 CHECK (min_order_qty > 0),
    order_multiple  numeric(19, 3) NOT NULL DEFAULT 1 CHECK (order_multiple > 0),
    preferred       boolean NOT NULL DEFAULT false,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    UNIQUE (supplier_id, product_id),
    FOREIGN KEY (organization_id, supplier_id) REFERENCES supplier (organization_id, id),
    FOREIGN KEY (organization_id, product_id) REFERENCES product (organization_id, id)
);
-- At most one preferred supplier per product.
CREATE UNIQUE INDEX supplier_product_preferred_idx ON supplier_product (product_id) WHERE preferred;
CREATE INDEX supplier_product_product_idx ON supplier_product (organization_id, product_id);

CREATE TABLE warehouse (
    id                   uuid PRIMARY KEY,
    organization_id      uuid NOT NULL REFERENCES organization (id),
    code                 text NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9-]{0,9}$'),
    name                 text NOT NULL CHECK (length(name) BETWEEN 1 AND 100),
    address_line1        text CHECK (length(address_line1) <= 200),
    city                 text CHECK (length(city) <= 100),
    region               text CHECK (length(region) <= 100),
    postal_code          text CHECK (length(postal_code) <= 20),
    country_code         text CHECK (country_code ~ '^[A-Z]{2}$'),
    -- Off by default: shipping more than is on hand is refused.
    allow_negative_stock boolean NOT NULL DEFAULT false,
    archived_at          timestamptz,
    created_at           timestamptz NOT NULL,
    updated_at           timestamptz NOT NULL,
    UNIQUE (organization_id, id),
    UNIQUE (organization_id, code)
);

-- Optional bins or shelves inside a warehouse.
CREATE TABLE location (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    warehouse_id    uuid NOT NULL,
    code            text NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9./-]{0,19}$'),
    description     text CHECK (length(description) <= 100),
    archived_at     timestamptz,
    created_at      timestamptz NOT NULL,
    UNIQUE (organization_id, id),
    UNIQUE (warehouse_id, code),
    FOREIGN KEY (organization_id, warehouse_id) REFERENCES warehouse (organization_id, id)
);
