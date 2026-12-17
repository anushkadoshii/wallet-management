CREATE TABLE fee_rule (
    merchant_account_id UUID PRIMARY KEY REFERENCES account(id),
    rate_bps INT NOT NULL CHECK (rate_bps >= 0 AND rate_bps <= 10000),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE wallet_limit (
    account_id UUID PRIMARY KEY REFERENCES account(id),
    max_balance BIGINT CHECK (max_balance > 0),
    daily_out_limit BIGINT CHECK (daily_out_limit > 0),
    max_single_payment BIGINT CHECK (max_single_payment > 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE daily_outflow (
    account_id UUID NOT NULL REFERENCES account(id),
    day DATE NOT NULL,
    total_out BIGINT NOT NULL CHECK (total_out >= 0),
    PRIMARY KEY (account_id, day)
);