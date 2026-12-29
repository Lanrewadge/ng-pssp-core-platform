-- Runs in the service-owned "merchant" schema; functions pin search_path so callers cannot redirect them
CREATE TABLE currencies (
    code       char(3)  PRIMARY KEY CHECK (code ~ '^[A-Z]{3}$'),
    exponent   smallint NOT NULL CHECK (exponent BETWEEN 0 AND 4)
);

INSERT INTO currencies (code, exponent) VALUES
    ('NGN', 2), ('USD', 2), ('GBP', 2), ('EUR', 2), ('GHS', 2), ('KES', 2), ('ZAR', 2);

CREATE TABLE merchants (
    id                uuid        PRIMARY KEY,
    merchant_code     varchar(32) NOT NULL UNIQUE CHECK (merchant_code ~ '^[A-Z][A-Z0-9_]{2,31}$'),
    legal_name        varchar(200) NOT NULL CHECK (length(trim(legal_name)) > 0),
    country_code      char(2)     NOT NULL CHECK (country_code ~ '^[A-Z]{2}$'),
    status            varchar(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'ACTIVE', 'SUSPENDED')),
    max_amount_minor  bigint      NOT NULL CHECK (max_amount_minor > 0),
    keycloak_client_id varchar(64) NOT NULL UNIQUE,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    version           bigint      NOT NULL DEFAULT 0
);

CREATE TABLE merchant_currencies (
    merchant_id   uuid    NOT NULL REFERENCES merchants (id) ON DELETE CASCADE,
    currency_code char(3) NOT NULL REFERENCES currencies (code),
    PRIMARY KEY (merchant_id, currency_code)
);

CREATE TABLE merchant_payment_methods (
    merchant_id    uuid        NOT NULL REFERENCES merchants (id) ON DELETE CASCADE,
    payment_method varchar(16) NOT NULL CHECK (payment_method IN ('BANK_TRANSFER', 'CARD', 'MOBILE_MONEY')),
    PRIMARY KEY (merchant_id, payment_method)
);

CREATE TABLE merchant_status_history (
    id           bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    merchant_id  uuid        NOT NULL REFERENCES merchants (id),
    from_status  varchar(16),
    to_status    varchar(16) NOT NULL,
    reason       varchar(500),
    changed_by   varchar(100) NOT NULL,
    changed_at   timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX merchant_status_history_merchant_idx ON merchant_status_history (merchant_id, changed_at);

-- Only the documented lifecycle moves are allowed, whatever the caller
CREATE FUNCTION merchants_guard_status() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF NEW.status IS DISTINCT FROM OLD.status AND NOT (
           (OLD.status = 'PENDING'   AND NEW.status = 'ACTIVE')
        OR (OLD.status = 'ACTIVE'    AND NEW.status = 'SUSPENDED')
        OR (OLD.status = 'SUSPENDED' AND NEW.status = 'ACTIVE')) THEN
        RAISE EXCEPTION 'invalid merchant status transition % -> %', OLD.status, NEW.status
            USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.merchant_code IS DISTINCT FROM OLD.merchant_code
        OR NEW.keycloak_client_id IS DISTINCT FROM OLD.keycloak_client_id THEN
        RAISE EXCEPTION 'merchant_code and keycloak_client_id are immutable' USING ERRCODE = 'check_violation';
    END IF;
    NEW.updated_at := now();
    NEW.version := OLD.version + 1;
    RETURN NEW;
END $$;

CREATE TRIGGER merchants_guard_status BEFORE UPDATE ON merchants
    FOR EACH ROW EXECUTE FUNCTION merchants_guard_status();

-- Every status change is recorded in the same transaction
CREATE FUNCTION merchants_record_status() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF TG_OP = 'INSERT' OR NEW.status IS DISTINCT FROM OLD.status THEN
        INSERT INTO merchant_status_history (merchant_id, from_status, to_status, reason, changed_by)
        VALUES (NEW.id, CASE WHEN TG_OP = 'UPDATE' THEN OLD.status END, NEW.status,
                nullif(current_setting('pssp.status_reason', true), ''),
                coalesce(nullif(current_setting('pssp.actor', true), ''), 'system'));
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER merchants_record_status AFTER INSERT OR UPDATE ON merchants
    FOR EACH ROW EXECUTE FUNCTION merchants_record_status();

CREATE FUNCTION reject_change() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME USING ERRCODE = 'insufficient_privilege';
END $$;

CREATE TRIGGER merchant_status_history_append_only BEFORE UPDATE OR DELETE ON merchant_status_history
    FOR EACH ROW EXECUTE FUNCTION reject_change();

CREATE TRIGGER merchant_status_history_no_truncate BEFORE TRUNCATE ON merchant_status_history
    FOR EACH STATEMENT EXECUTE FUNCTION reject_change();

-- Demo merchants match the clients in the Keycloak realm import
INSERT INTO merchants (id, merchant_code, legal_name, country_code, status, max_amount_minor, keycloak_client_id) VALUES
    ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000001', 'DEMO_A', 'Demo Merchant A Ltd', 'NG', 'ACTIVE', 500000000, 'merchant-demo-a'),
    ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000002', 'DEMO_B', 'Demo Merchant B Ltd', 'GH', 'ACTIVE', 100000000, 'merchant-demo-b');

INSERT INTO merchant_currencies (merchant_id, currency_code) VALUES
    ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000001', 'NGN'),
    ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000001', 'USD'),
    ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000002', 'GHS'),
    ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000002', 'NGN');

INSERT INTO merchant_payment_methods (merchant_id, payment_method) VALUES
    ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000001', 'BANK_TRANSFER'),
    ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000001', 'CARD'),
    ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000002', 'MOBILE_MONEY'),
    ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000002', 'BANK_TRANSFER');
