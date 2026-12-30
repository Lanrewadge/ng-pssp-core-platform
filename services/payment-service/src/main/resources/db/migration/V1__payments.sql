-- Runs in the service-owned "payment" schema; functions pin search_path so callers cannot redirect them
CREATE TABLE currencies (
    code     char(3)     PRIMARY KEY CHECK (code ~ '^[A-Z]{3}$'),
    name     varchar(64) NOT NULL,
    exponent smallint    NOT NULL CHECK (exponent BETWEEN 0 AND 4)
);

INSERT INTO currencies (code, name, exponent) VALUES
    ('NGN', 'Nigerian naira', 2), ('USD', 'US dollar', 2), ('GBP', 'British pound', 2), ('EUR', 'Euro', 2),
    ('GHS', 'Ghanaian cedi', 2), ('KES', 'Kenyan shilling', 2), ('ZAR', 'South African rand', 2);

CREATE TABLE payments (
    id                   uuid         PRIMARY KEY DEFAULT uuidv7(),
    merchant_id          uuid         NOT NULL,
    merchant_code        varchar(32)  NOT NULL CHECK (merchant_code ~ '^[A-Z][A-Z0-9_]{2,31}$'),
    merchant_reference   varchar(100) NOT NULL CHECK (length(trim(merchant_reference)) > 0),
    amount_minor         bigint       NOT NULL CHECK (amount_minor > 0),
    currency             char(3)      NOT NULL REFERENCES currencies (code),
    payment_method       varchar(16)  NOT NULL CHECK (payment_method IN ('BANK_TRANSFER', 'CARD', 'MOBILE_MONEY')),
    status               varchar(32)  NOT NULL CHECK (status IN ('PENDING', 'ROUTED', 'SUBMITTED', 'UNKNOWN', 'SUCCEEDED',
                                                                 'DECLINED', 'FAILED', 'CANCELLED', 'RECONCILIATION_REQUIRED')),
    customer_reference   varchar(100) NOT NULL,
    customer_email       varchar(254),
    customer_country     char(2)      CHECK (customer_country ~ '^[A-Z]{2}$'),
    description          varchar(500),
    return_url           varchar(2000),
    metadata             jsonb        NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(metadata) = 'object'),
    idempotency_key_hash bytea        NOT NULL CHECK (length(idempotency_key_hash) = 32),
    request_hash         bytea        NOT NULL CHECK (length(request_hash) = 32),
    provider_id          varchar(64),
    provider_reference   varchar(128),
    failure_code         varchar(64),
    created_at           timestamptz  NOT NULL DEFAULT now(),
    updated_at           timestamptz  NOT NULL DEFAULT now(),
    version              integer      NOT NULL DEFAULT 1 CHECK (version >= 1),
    CONSTRAINT payments_idempotency_uk UNIQUE (merchant_id, idempotency_key_hash),
    CONSTRAINT payments_idempotency_code_uk UNIQUE (merchant_code, idempotency_key_hash)
);

CREATE INDEX payments_merchant_created_idx ON payments (merchant_id, created_at);

CREATE TABLE payment_events (
    id              bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id        uuid         NOT NULL UNIQUE,
    payment_id      uuid         NOT NULL REFERENCES payments (id),
    event_version   integer      NOT NULL CHECK (event_version >= 1),
    event_type      varchar(64)  NOT NULL,
    previous_status varchar(32),
    new_status      varchar(32)  NOT NULL,
    reason          varchar(500),
    correlation_id  uuid         NOT NULL,
    occurred_at     timestamptz  NOT NULL,
    CONSTRAINT payment_events_version_uk UNIQUE (payment_id, event_version)
);

CREATE TABLE payment_attempts (
    id                 uuid         PRIMARY KEY DEFAULT uuidv7(),
    payment_id         uuid         NOT NULL REFERENCES payments (id),
    attempt_number     smallint     NOT NULL CHECK (attempt_number >= 1),
    provider_id        varchar(64)  NOT NULL,
    external_reference varchar(64)  NOT NULL,
    status             varchar(16)  NOT NULL DEFAULT 'CREATED'
                                    CHECK (status IN ('CREATED', 'SUCCEEDED', 'DECLINED', 'FAILED', 'UNKNOWN')),
    provider_reference varchar(128),
    created_at         timestamptz  NOT NULL DEFAULT now(),
    updated_at         timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT payment_attempts_number_uk UNIQUE (payment_id, attempt_number),
    CONSTRAINT payment_attempts_reference_uk UNIQUE (provider_id, external_reference)
);

-- At most one successful attempt per payment, whatever the caller
CREATE UNIQUE INDEX payment_attempts_one_success_uk ON payment_attempts (payment_id) WHERE status = 'SUCCEEDED';

CREATE TABLE outbox (
    id             bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id       uuid        NOT NULL UNIQUE,
    aggregate_type varchar(32) NOT NULL,
    aggregate_id   uuid        NOT NULL,
    event_type     varchar(64) NOT NULL,
    payload        jsonb       NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    published_at   timestamptz
);

CREATE INDEX outbox_unpublished_idx ON outbox (id) WHERE published_at IS NULL;

-- The only status moves the platform allows; PaymentStatus in Java mirrors this list and a test keeps them equal
CREATE FUNCTION payment_transition_allowed(from_status text, to_status text) RETURNS boolean
    LANGUAGE sql IMMUTABLE SET search_path FROM CURRENT AS $$
    SELECT (from_status, to_status) IN (
        ('PENDING', 'ROUTED'), ('PENDING', 'FAILED'), ('PENDING', 'CANCELLED'),
        ('ROUTED', 'SUBMITTED'), ('ROUTED', 'CANCELLED'),
        ('SUBMITTED', 'SUCCEEDED'), ('SUBMITTED', 'DECLINED'), ('SUBMITTED', 'UNKNOWN'),
        ('UNKNOWN', 'SUCCEEDED'), ('UNKNOWN', 'FAILED'), ('UNKNOWN', 'RECONCILIATION_REQUIRED'))
$$;

-- New payments start PENDING; every change is a status transition; final payments and the instruction never change
CREATE FUNCTION payments_guard() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'PENDING' THEN
            RAISE EXCEPTION 'payments start as PENDING, not %', NEW.status USING ERRCODE = 'check_violation';
        END IF;
        NEW.version := 1;
        NEW.created_at := now();
        NEW.updated_at := NEW.created_at;
        RETURN NEW;
    END IF;
    IF OLD.status IN ('SUCCEEDED', 'DECLINED', 'FAILED', 'CANCELLED') THEN
        RAISE EXCEPTION 'payment is final (%)', OLD.status USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.id, NEW.merchant_id, NEW.merchant_code, NEW.merchant_reference, NEW.amount_minor, NEW.currency,
        NEW.payment_method, NEW.customer_reference, NEW.customer_email, NEW.customer_country, NEW.description,
        NEW.return_url, NEW.metadata, NEW.idempotency_key_hash, NEW.request_hash, NEW.created_at)
       IS DISTINCT FROM
       (OLD.id, OLD.merchant_id, OLD.merchant_code, OLD.merchant_reference, OLD.amount_minor, OLD.currency,
        OLD.payment_method, OLD.customer_reference, OLD.customer_email, OLD.customer_country, OLD.description,
        OLD.return_url, OLD.metadata, OLD.idempotency_key_hash, OLD.request_hash, OLD.created_at) THEN
        RAISE EXCEPTION 'the payment instruction is immutable' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = OLD.status THEN
        RAISE EXCEPTION 'payments change only through a status transition' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT payment_transition_allowed(OLD.status, NEW.status) THEN
        RAISE EXCEPTION 'invalid payment status transition % -> %', OLD.status, NEW.status USING ERRCODE = 'check_violation';
    END IF;
    NEW.version := OLD.version + 1;
    NEW.updated_at := now();
    RETURN NEW;
END $$;

CREATE TRIGGER payments_guard BEFORE INSERT OR UPDATE ON payments
    FOR EACH ROW EXECUTE FUNCTION payments_guard();

CREATE FUNCTION reject_change() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME USING ERRCODE = 'insufficient_privilege';
END $$;

CREATE TRIGGER payments_no_delete BEFORE DELETE ON payments
    FOR EACH ROW EXECUTE FUNCTION reject_change();

CREATE TRIGGER payments_no_truncate BEFORE TRUNCATE ON payments
    FOR EACH STATEMENT EXECUTE FUNCTION reject_change();

-- Each committed status change writes its event and its outbox message in the same transaction
CREATE FUNCTION payments_record_event() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    v_event_id    uuid := uuidv7();
    v_previous    text := CASE WHEN TG_OP = 'UPDATE' THEN OLD.status END;
    v_reason      text := left(nullif(current_setting('pssp.status_reason', true), ''), 500);
    v_correlation uuid;
BEGIN
    BEGIN
        v_correlation := nullif(current_setting('pssp.correlation_id', true), '')::uuid;
    EXCEPTION WHEN invalid_text_representation THEN
        v_correlation := NULL;
    END;
    v_correlation := coalesce(v_correlation, gen_random_uuid());

    INSERT INTO payment_events (event_id, payment_id, event_version, event_type, previous_status, new_status, reason,
                                correlation_id, occurred_at)
    VALUES (v_event_id, NEW.id, NEW.version, 'payment.status_changed', v_previous, NEW.status, v_reason,
            v_correlation, NEW.updated_at);

    INSERT INTO outbox (event_id, aggregate_type, aggregate_id, event_type, payload, created_at)
    VALUES (v_event_id, 'payment', NEW.id, 'payment.status_changed', jsonb_build_object(
        'event_id', v_event_id,
        'event_type', 'payment.status_changed',
        'event_version', 1,
        'aggregate_type', 'payment',
        'aggregate_id', NEW.id,
        'aggregate_version', NEW.version,
        'occurred_at', NEW.updated_at,
        'producer', 'payment-service',
        'correlation_id', v_correlation,
        'causation_id', NULL,
        'data', jsonb_build_object(
            'payment_id', NEW.id,
            'merchant_id', NEW.merchant_id,
            'amount', NEW.amount_minor,
            'currency', NEW.currency,
            'payment_method', NEW.payment_method,
            'previous_status', v_previous,
            'new_status', NEW.status,
            'provider_id', NEW.provider_id,
            'attempt_number', NULL,
            'reason', v_reason)), NEW.updated_at);
    RETURN NULL;
END $$;

CREATE TRIGGER payments_record_event AFTER INSERT OR UPDATE ON payments
    FOR EACH ROW EXECUTE FUNCTION payments_record_event();

CREATE TRIGGER payment_events_append_only BEFORE UPDATE OR DELETE ON payment_events
    FOR EACH ROW EXECUTE FUNCTION reject_change();

CREATE TRIGGER payment_events_no_truncate BEFORE TRUNCATE ON payment_events
    FOR EACH STATEMENT EXECUTE FUNCTION reject_change();

-- A finished attempt keeps its outcome; the payment and reference of an attempt never change
CREATE FUNCTION payment_attempts_guard() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF OLD.status IN ('SUCCEEDED', 'DECLINED', 'FAILED') THEN
        RAISE EXCEPTION 'attempt is final (%)', OLD.status USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.id, NEW.payment_id, NEW.attempt_number, NEW.provider_id, NEW.external_reference, NEW.created_at)
       IS DISTINCT FROM (OLD.id, OLD.payment_id, OLD.attempt_number, OLD.provider_id, OLD.external_reference, OLD.created_at) THEN
        RAISE EXCEPTION 'attempt identity is immutable' USING ERRCODE = 'check_violation';
    END IF;
    NEW.updated_at := now();
    RETURN NEW;
END $$;

CREATE TRIGGER payment_attempts_guard BEFORE UPDATE ON payment_attempts
    FOR EACH ROW EXECUTE FUNCTION payment_attempts_guard();

CREATE TRIGGER payment_attempts_no_delete BEFORE DELETE ON payment_attempts
    FOR EACH ROW EXECUTE FUNCTION reject_change();

-- The relay may only mark a message published, once; unpublished messages cannot be deleted
CREATE FUNCTION outbox_guard() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.published_at IS NULL THEN
            RAISE EXCEPTION 'unpublished outbox messages cannot be deleted' USING ERRCODE = 'check_violation';
        END IF;
        RETURN OLD;
    END IF;
    IF OLD.published_at IS NOT NULL OR NEW.published_at IS NULL
        OR (NEW.id, NEW.event_id, NEW.aggregate_type, NEW.aggregate_id, NEW.event_type, NEW.payload, NEW.created_at)
           IS DISTINCT FROM (OLD.id, OLD.event_id, OLD.aggregate_type, OLD.aggregate_id, OLD.event_type, OLD.payload, OLD.created_at) THEN
        RAISE EXCEPTION 'outbox messages can only be marked published once' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER outbox_guard BEFORE UPDATE OR DELETE ON outbox
    FOR EACH ROW EXECUTE FUNCTION outbox_guard();

CREATE TRIGGER outbox_no_truncate BEFORE TRUNCATE ON outbox
    FOR EACH STATEMENT EXECUTE FUNCTION reject_change();
