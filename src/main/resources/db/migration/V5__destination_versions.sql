-- One opaque token per immutable observation. Exact replays keep the original
-- row, including its UUID. An A -> B -> A sequence ends on a new observation.
alter table snapshot add column destination_version uuid not null default gen_random_uuid();

-- A NULL here denotes a pre-contract receipt. Do not invent the client's view.
alter table outcome add column destination_version uuid;
