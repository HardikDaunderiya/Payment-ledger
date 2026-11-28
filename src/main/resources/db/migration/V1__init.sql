-- PayLedger schema v1
-- Money is stored as BIGINT minor units (paise/cents). Never floating point.
-- Timestamps are stored as BIGINT epoch seconds (UTC), not TIMESTAMPTZ.

CREATE TABLE accounts (
    id            UUID         PRIMARY KEY,
    owner_ref     VARCHAR(128),
    kind          VARCHAR(32)  NOT NULL,
    currency      VARCHAR(3)   NOT NULL,
    balance_minor BIGINT       NOT NULL DEFAULT 0,
    version       BIGINT       NOT NULL DEFAULT 0,
    status        VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    created_at    BIGINT       NOT NULL DEFAULT extract(epoch FROM now()),
    updated_at    BIGINT       NOT NULL DEFAULT extract(epoch FROM now()),
    CONSTRAINT accounts_kind_chk
        CHECK (kind IN ('USER_AVAILABLE', 'USER_HELD', 'MERCHANT', 'EXTERNAL_CLEARING')),
    CONSTRAINT accounts_status_chk
        CHECK (status IN ('ACTIVE', 'FROZEN'))
);

-- A user owns exactly one AVAILABLE + one HELD account per currency.
CREATE UNIQUE INDEX accounts_owner_kind_currency_uk
    ON accounts (owner_ref, kind, currency)
    WHERE owner_ref IS NOT NULL;

CREATE TABLE transactions (
    id                    UUID        PRIMARY KEY,
    type                  VARCHAR(16) NOT NULL,
    status                VARCHAR(32) NOT NULL,
    payer_account_id      UUID        REFERENCES accounts (id),
    payee_account_id      UUID        REFERENCES accounts (id),
    amount_minor          BIGINT      NOT NULL,
    currency              VARCHAR(3)  NOT NULL,
    parent_transaction_id UUID        REFERENCES transactions (id),
    idempotency_key       VARCHAR(128),
    created_at            BIGINT      NOT NULL DEFAULT extract(epoch FROM now()),
    updated_at            BIGINT      NOT NULL DEFAULT extract(epoch FROM now()),
    CONSTRAINT transactions_type_chk
        CHECK (type IN ('FUND', 'AUTHORIZE', 'CAPTURE', 'REFUND', 'REVERSE')),
    CONSTRAINT transactions_status_chk
        CHECK (status IN ('AUTHORIZED', 'CAPTURED', 'REVERSED', 'REFUNDED',
                          'SETTLED', 'PENDING_SETTLEMENT', 'FAILED')),
    CONSTRAINT transactions_amount_positive_chk
        CHECK (amount_minor > 0)
);

CREATE INDEX transactions_idempotency_key_idx ON transactions (idempotency_key);
CREATE INDEX transactions_parent_idx          ON transactions (parent_transaction_id);

CREATE TABLE ledger_entries (
    id             UUID        PRIMARY KEY,
    transaction_id UUID        NOT NULL REFERENCES transactions (id),
    account_id     UUID        NOT NULL REFERENCES accounts (id),
    direction      VARCHAR(8)  NOT NULL,
    amount_minor   BIGINT      NOT NULL,
    created_at     BIGINT      NOT NULL DEFAULT extract(epoch FROM now()),
    CONSTRAINT ledger_entries_direction_chk
        CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT ledger_entries_amount_positive_chk
        CHECK (amount_minor > 0)
);

CREATE INDEX ledger_entries_account_idx     ON ledger_entries (account_id);
CREATE INDEX ledger_entries_transaction_idx ON ledger_entries (transaction_id);

CREATE TABLE idempotency_keys (
    key             VARCHAR(128) PRIMARY KEY,
    request_hash    VARCHAR(64)  NOT NULL,
    state           VARCHAR(16)  NOT NULL,
    response_status INT,
    response_body   TEXT,
    transaction_id  UUID         REFERENCES transactions (id),
    created_at      BIGINT       NOT NULL DEFAULT extract(epoch FROM now()),
    CONSTRAINT idempotency_keys_state_chk
        CHECK (state IN ('IN_PROGRESS', 'DONE'))
);
