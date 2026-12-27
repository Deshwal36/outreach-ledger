create table outcome (
    tenant text not null,
    retry_key uuid not null,
    ref uuid not null,
    occurred_at timestamptz not null,
    recorded_at timestamptz not null default clock_timestamp(),
    channel text not null check(channel in ('phone','sms')),
    result text not null check(result in ('reached','voicemail','no_answer','wrong_number')),
    primary key (tenant,retry_key),
    foreign key (tenant,ref) references member(tenant,ref)
);
create index outcome_latest on outcome(tenant,ref,occurred_at desc,result desc);
