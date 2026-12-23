create table wallets (
    id uuid primary key,
    owner_name text not null,
    balance_minor bigint not null check (balance_minor >= 0),
    version bigint not null,
    created_at timestamptz not null
);

create table ledger_entries (
    id uuid primary key,
    wallet_id uuid not null references wallets (id),
    type text not null,
    amount_minor bigint not null check (amount_minor > 0),
    category text,
    counterparty_wallet_id uuid,
    transfer_id uuid,
    created_at timestamptz not null
);
create index idx_ledger_wallet_created on ledger_entries (wallet_id, created_at desc);

create table outbox_events (
    id uuid primary key,
    aggregate_id uuid not null,
    type text not null,
    payload jsonb not null,
    created_at timestamptz not null,
    published_at timestamptz
);
create index idx_outbox_unpublished on outbox_events (created_at) where published_at is null;

create table shedlock (
    name varchar(64) primary key,
    lock_until timestamp not null,
    locked_at timestamp not null,
    locked_by varchar(255) not null
);
