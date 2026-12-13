CREATE TABLE IF NOT EXISTS ledger_revision (
    id uuid NOT NULL,
    version integer NOT NULL CHECK (version > 0),
    household_id uuid NOT NULL,
    book varchar(8) NOT NULL CHECK (book IN ('PERSONAL','SHARED')),
    account_id uuid NOT NULL,
    batch_id uuid NOT NULL,
    request_hash char(64) NOT NULL,
    batch_index integer NOT NULL,
    actor_id uuid NOT NULL,
    action varchar(12) NOT NULL CHECK (action IN ('CREATE','UPDATE','DELETE','UNDO','RESTORE')),
    at timestamptz NOT NULL DEFAULT clock_timestamp(),
    type varchar(8) NOT NULL CHECK (type IN ('INCOME','EXPENSE','REFUND')),
    amount numeric(14,2) NOT NULL CHECK (amount > 0),
    description varchar(160) NOT NULL,
    category varchar(81) NOT NULL,
    entry_date date NOT NULL,
    merchant varchar(100),
    payment varchar(50),
    note varchar(500),
    tags varchar(200),
    receipt text,
    refund_of uuid,
    PRIMARY KEY (id, version),
    UNIQUE (household_id, account_id, batch_id, batch_index, version),
    CHECK (refund_of IS NULL OR type = 'REFUND')
);

CREATE INDEX IF NOT EXISTS ledger_scope_idx
    ON ledger_revision (household_id, book, id, version DESC);

CREATE TABLE IF NOT EXISTS ledger_setting (
    household_id uuid NOT NULL,
    scope_id uuid NOT NULL,
    book varchar(8) NOT NULL,
    kind varchar(12) NOT NULL,
    name varchar(160) NOT NULL,
    value varchar(81) NOT NULL,
    PRIMARY KEY (household_id, scope_id, book, kind, name)
);
