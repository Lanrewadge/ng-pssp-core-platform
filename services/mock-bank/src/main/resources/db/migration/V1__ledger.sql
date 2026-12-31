-- Runs in this bank's own schema (bank_a, bank_b); functions pin search_path so callers cannot redirect them
-- One row per debit request the bank processed; only SUCCEEDED rows moved money
CREATE TABLE debits (
    id                 uuid         PRIMARY KEY DEFAULT uuidv7(),
    external_reference varchar(64)  NOT NULL UNIQUE CHECK (external_reference ~ '^[A-Za-z0-9_-]{8,64}$'),
    client_id          varchar(64)  NOT NULL,
    request_hash       bytea        NOT NULL CHECK (length(request_hash) = 32),
    amount_minor       bigint       NOT NULL CHECK (amount_minor > 0),
    currency           char(3)      NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    payment_method     varchar(16)  NOT NULL CHECK (payment_method IN ('BANK_TRANSFER', 'CARD', 'MOBILE_MONEY')),
    merchant_id        uuid,
    status             varchar(16)  NOT NULL CHECK (status IN ('SUCCEEDED', 'DECLINED')),
    decline_code       varchar(32)  CONSTRAINT debits_decline_code_check CHECK ((status = 'DECLINED') = (decline_code IS NOT NULL)),
    bank_reference     varchar(40)  NOT NULL UNIQUE,
    callback_url       varchar(2000),
    processed_at       timestamptz  NOT NULL DEFAULT now()
);

CREATE INDEX debits_currency_status_idx ON debits (currency, status);

CREATE FUNCTION reject_change() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME USING ERRCODE = 'insufficient_privilege';
END $$;

CREATE TRIGGER debits_append_only BEFORE UPDATE OR DELETE ON debits
    FOR EACH ROW EXECUTE FUNCTION reject_change();

CREATE TRIGGER debits_no_truncate BEFORE TRUNCATE ON debits
    FOR EACH STATEMENT EXECUTE FUNCTION reject_change();

-- Callback deliveries; a duplicate notification is a second row for the same debit
CREATE TABLE callbacks (
    id              bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    debit_id        uuid         NOT NULL REFERENCES debits (id),
    attempts        integer      NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz  NOT NULL,
    delivered_at    timestamptz,
    last_status     integer,
    gave_up_at      timestamptz
);

CREATE INDEX callbacks_due_idx ON callbacks (next_attempt_at) WHERE delivered_at IS NULL AND gave_up_at IS NULL;
