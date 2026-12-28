-- Phase 9: immutable billing ledger, reconciliation history and billing accounts (FR-BILL-003..012).

CREATE TABLE billing_accounts (
    id           UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    ledger       VARCHAR(16) NOT NULL,
    currency     VARCHAR(3) NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT billing_accounts_ledger_check CHECK (ledger IN ('BYOK', 'MANAGED')),
    CONSTRAINT billing_accounts_workspace_ledger_uq UNIQUE (workspace_id, ledger, currency)
);

-- Append-only ledger: the repository only ever inserts rows (no UPDATE/DELETE statements), which is
-- asserted by the integration test that inspects the interface surface.
CREATE TABLE credit_transactions (
    id                  UUID PRIMARY KEY,
    billing_account_id  UUID NOT NULL REFERENCES billing_accounts (id) ON DELETE CASCADE,
    workspace_id        UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    ledger              VARCHAR(16) NOT NULL,
    transaction_type    VARCHAR(16) NOT NULL,
    amount              NUMERIC(14, 6) NOT NULL,
    currency            VARCHAR(3) NOT NULL,
    reference_id        UUID NOT NULL,
    description         VARCHAR(400) NOT NULL DEFAULT '',
    created_at          TIMESTAMPTZ NOT NULL,
    CONSTRAINT credit_transactions_ledger_check CHECK (ledger IN ('BYOK', 'MANAGED')),
    CONSTRAINT credit_transactions_type_check CHECK (
        transaction_type IN ('RESERVE', 'DEBIT', 'RELEASE', 'REFUND', 'TOPUP')),
    CONSTRAINT credit_transactions_amount_check CHECK (amount >= 0)
);

CREATE INDEX credit_transactions_workspace_created_idx
    ON credit_transactions (workspace_id, created_at DESC, id);
CREATE INDEX credit_transactions_account_created_idx
    ON credit_transactions (billing_account_id, created_at DESC);
CREATE INDEX credit_transactions_reference_idx ON credit_transactions (reference_id);

CREATE TABLE reconciliation_entries (
    id              UUID PRIMARY KEY,
    workspace_id    UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    reservation_id  UUID,
    reference_id    UUID NOT NULL,
    ledger          VARCHAR(16) NOT NULL,
    estimated_amount NUMERIC(14, 6) NOT NULL,
    actual_amount   NUMERIC(14, 6),
    released_amount NUMERIC(14, 6) NOT NULL DEFAULT 0,
    currency        VARCHAR(3) NOT NULL,
    outcome         VARCHAR(16) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT reconciliation_ledger_check CHECK (ledger IN ('BYOK', 'MANAGED')),
    CONSTRAINT reconciliation_outcome_check CHECK (
        outcome IN ('RECONCILED', 'RELEASED', 'REFUNDED', 'FAILED')),
    CONSTRAINT reconciliation_amounts_check CHECK (
        estimated_amount >= 0 AND released_amount >= 0
        AND (actual_amount IS NULL OR actual_amount >= 0))
);

CREATE INDEX reconciliation_entries_workspace_created_idx
    ON reconciliation_entries (workspace_id, created_at DESC, id);
CREATE INDEX reconciliation_entries_reservation_idx ON reconciliation_entries (reservation_id);
