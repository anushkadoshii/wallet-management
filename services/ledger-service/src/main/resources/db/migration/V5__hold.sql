CREATE TABLE hold (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id TEXT NOT NULL UNIQUE,
    account_id UUID NOT NULL REFERENCES account(id),
    merchant_account_id UUID NOT NULL REFERENCES account(id),
    amount BIGINT NOT NULL CONSTRAINT positive_amount CHECK (amount > 0),
    captured_amount BIGINT NOT NULL DEFAULT 0 CHECK (0 <= captured_amount AND captured_amount <= amount),
    status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status in ('ACTIVE', 'CAPTURED', 'VOIDED', 'EXPIRED')),
    capture_entry_id UUID REFERENCES journal_entry(id),
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX expiry_job ON hold (status, expires_at);