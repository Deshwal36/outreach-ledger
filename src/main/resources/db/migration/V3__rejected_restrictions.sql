-- A restriction can precede the first usable page. Never create an identity from it.
create table rejected_restriction (
    tenant text not null,
    source_id text not null,
    as_of date not null,
    restriction text not null check (restriction in ('deceased','opt_out','phone','sms')),
    primary key (tenant,source_id,as_of,restriction)
);
