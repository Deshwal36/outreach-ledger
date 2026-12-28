-- Existing day-grain v1 denials keep their original meaning. Retain exact UTC
-- instants for malformed v2 evidence without rounding to PostgreSQL microseconds.
create table rejected_v2_restriction (
    tenant text not null,
    source_id text not null,
    observed_at text not null,
    restriction text not null check (restriction in ('deceased','opted_out','unknown','disenrolled','wrong_number')),
    primary key (tenant,source_id,observed_at,restriction)
);
