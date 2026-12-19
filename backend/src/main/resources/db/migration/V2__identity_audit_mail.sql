-- Organisations, people and their roles

CREATE TABLE organization (
    id                  uuid PRIMARY KEY,
    name                text NOT NULL CHECK (length(name) BETWEEN 1 AND 120),
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz,
    legal_name          text CHECK (length(legal_name) <= 200),
    email               text CHECK (length(email) <= 254),
    phone               text CHECK (length(phone) <= 40),
    website             text CHECK (length(website) <= 200),
    tax_number          text CHECK (length(tax_number) <= 50),
    address_line1       text CHECK (length(address_line1) <= 200),
    address_line2       text CHECK (length(address_line2) <= 200),
    city                text CHECK (length(city) <= 100),
    region              text CHECK (length(region) <= 100),
    postal_code         text CHECK (length(postal_code) <= 20),
    country_code        text CHECK (country_code ~ '^[A-Z]{2}$'),
    -- Stock is valued in this currency.
    default_currency    text NOT NULL DEFAULT 'USD' CHECK (default_currency ~ '^[A-Z]{3}$'),
    -- Decides where each sales week starts and ends.
    time_zone           text NOT NULL DEFAULT 'UTC',
    purchase_order_prefix text NOT NULL DEFAULT 'PO-' CHECK (purchase_order_prefix ~ '^[A-Za-z0-9/-]{0,10}$'),
    -- Public demo sandboxes, deleted when they expire.
    is_demo             boolean NOT NULL DEFAULT false,
    demo_expires_at     timestamptz,
    CHECK (NOT is_demo OR demo_expires_at IS NOT NULL)
);
CREATE INDEX organization_demo_expiry_idx ON organization (demo_expires_at) WHERE is_demo;

-- Kept apart from organization so ordinary reads never load the image.
CREATE TABLE organization_logo (
    organization_id uuid PRIMARY KEY REFERENCES organization (id),
    content_type    text NOT NULL CHECK (content_type = 'image/png'),
    data            bytea NOT NULL CHECK (octet_length(data) <= 524288),
    updated_at      timestamptz NOT NULL
);

CREATE TABLE app_user (
    id                  uuid PRIMARY KEY,
    -- Stored lower-case so uniqueness ignores case.
    email               text NOT NULL UNIQUE CHECK (email = lower(email) AND length(email) BETWEEN 3 AND 254),
    full_name           text NOT NULL CHECK (length(full_name) BETWEEN 1 AND 100),
    password_hash       text NOT NULL,
    password_changed_at timestamptz NOT NULL,
    created_at          timestamptz NOT NULL,
    is_demo             boolean NOT NULL DEFAULT false
);

CREATE TABLE membership (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    user_id         uuid NOT NULL REFERENCES app_user (id),
    role            text NOT NULL CHECK (role IN ('OWNER', 'INVENTORY_MANAGER', 'WAREHOUSE_OPERATOR', 'DEMAND_PLANNER', 'PURCHASING', 'ANALYST')),
    status          text NOT NULL CHECK (status IN ('ACTIVE', 'DEACTIVATED')),
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    UNIQUE (organization_id, user_id),
    -- Lets other tables point at a member of the same organisation only.
    UNIQUE (organization_id, id)
);
CREATE INDEX membership_user_idx ON membership (user_id);

CREATE TABLE invitation (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    email           text NOT NULL CHECK (email = lower(email)),
    role            text NOT NULL CHECK (role IN ('OWNER', 'INVENTORY_MANAGER', 'WAREHOUSE_OPERATOR', 'DEMAND_PLANNER', 'PURCHASING', 'ANALYST')),
    -- Only a SHA-256 hash of the link's token is kept, so a database leak cannot be used to join.
    token_hash      bytea NOT NULL UNIQUE,
    invited_by      uuid NOT NULL REFERENCES app_user (id),
    expires_at      timestamptz NOT NULL,
    accepted_at     timestamptz,
    revoked_at      timestamptz,
    created_at      timestamptz NOT NULL,
    CHECK (accepted_at IS NULL OR revoked_at IS NULL)
);
-- At most one open invitation per address and organisation.
CREATE UNIQUE INDEX invitation_open_email_idx ON invitation (organization_id, email)
    WHERE accepted_at IS NULL AND revoked_at IS NULL;

CREATE TABLE password_reset_token (
    id         uuid PRIMARY KEY,
    user_id    uuid NOT NULL REFERENCES app_user (id),
    token_hash bytea NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL,
    used_at    timestamptz,
    created_at timestamptz NOT NULL
);
CREATE INDEX password_reset_token_user_idx ON password_reset_token (user_id);

-- The email outbox. CAPTURED messages are kept in the app and never sent.

CREATE TABLE email_message (
    id              uuid PRIMARY KEY,
    organization_id uuid REFERENCES organization (id),
    kind            text NOT NULL,
    to_address      text NOT NULL,
    subject         text NOT NULL,
    body_text       text NOT NULL,
    status          text NOT NULL CHECK (status IN ('CAPTURED', 'PENDING', 'SENT', 'FAILED')),
    created_at      timestamptz NOT NULL,
    attempts            int NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at     timestamptz,
    last_error          text,
    sent_at             timestamptz,
    provider_message_id text
);
CREATE INDEX email_message_created_idx ON email_message (created_at DESC);
CREATE INDEX email_message_due_idx ON email_message (next_attempt_at) WHERE status = 'PENDING';

-- Append-only history of sensitive actions

CREATE TABLE audit_event (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    actor_user_id   uuid REFERENCES app_user (id),
    action          text NOT NULL,
    target_type     text,
    target_id       uuid,
    details         jsonb NOT NULL DEFAULT '{}',
    occurred_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_event_org_idx ON audit_event (organization_id, id DESC);

-- Rows that must never change can still be deleted when the clean-up job removes an expired demo
-- organisation, which it names for the length of its own transaction with
-- SET LOCAL app.purge_organization. Only that organisation's rows are affected.
CREATE FUNCTION purging(org uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT coalesce(current_setting('app.purge_organization', true), '') = org::text
$$;

CREATE FUNCTION audit_event_is_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND purging(OLD.organization_id) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'audit events cannot be changed or deleted';
END
$$;

CREATE TRIGGER audit_event_append_only
    BEFORE UPDATE OR DELETE ON audit_event
    FOR EACH ROW EXECUTE FUNCTION audit_event_is_append_only();

-- Sign-in sessions (schema from Spring Session JDBC 4.1, PostgreSQL version)

CREATE TABLE spring_session (
    primary_id            char(36) NOT NULL PRIMARY KEY,
    session_id            char(36) NOT NULL,
    creation_time         bigint NOT NULL,
    last_access_time      bigint NOT NULL,
    max_inactive_interval int NOT NULL,
    expiry_time           bigint NOT NULL,
    principal_name        varchar(100)
);
CREATE UNIQUE INDEX spring_session_ix1 ON spring_session (session_id);
CREATE INDEX spring_session_ix2 ON spring_session (expiry_time);
CREATE INDEX spring_session_ix3 ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id char(36) NOT NULL REFERENCES spring_session (primary_id) ON DELETE CASCADE,
    attribute_name     varchar(200) NOT NULL,
    attribute_bytes    bytea NOT NULL,
    PRIMARY KEY (session_primary_id, attribute_name)
);
