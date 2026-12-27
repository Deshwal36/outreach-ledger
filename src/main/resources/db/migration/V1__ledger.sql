create table member (
    tenant text not null,
    source_id text not null,
    ref uuid not null default gen_random_uuid(),
    primary key (tenant, source_id),
    unique (tenant, ref)
);

create table snapshot (
    tenant text not null,
    source_id text not null,
    as_of date not null,
    payload jsonb not null,
    foreign key (tenant, source_id) references member,
    primary key (tenant, source_id, as_of, payload)
);

-- No claim ID or reversal feed. Retain evidence even before a member arrives.
create table claim (
    tenant text not null,
    source_id text not null,
    code text not null,
    service_day date not null,
    received_day date not null,
    note text not null,
    primary key (tenant, source_id, code, service_day, received_day, note)
);

create table ingest (
    tenant text primary key,
    completed_at timestamptz not null,
    rejected int not null
);
