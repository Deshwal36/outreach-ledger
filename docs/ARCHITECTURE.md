# From export pages to five million records per tenant

Today a Java 17 Spring Boot service validates JSON and commits one page at a time.
PostgreSQL owns source uniqueness, snapshot versions, claims, immutable outreach
events and retry receipts. A tenant transaction lock serializes imports and
outcome writes. Repeatable reads reconcile evidence on demand. This keeps replay
inspectable but makes list cost proportional to tenant history.

At five million records per tenant, stage encrypted pages in object storage and
publish small manifest references through a transactional outbox to a durable
queue. Honor vendor rate limits and Retry-After. Allocate fair per-tenant worker
budgets. Pause fetching at a high threshold for queue age, database saturation
or outstanding bytes. Resume below a lower threshold. Track projected completion
against the 08:30 deadline.

Partition by tenant and stable source identity. Stage batches with COPY, deduplicate
and lock affected identities in consistent order. Commit evidence, deduplication
keys and indexed serving projections together before acknowledging. Redelivery
uses the same keys. Compare snapshot dates, service dates and occurrence times
even within a partition. Keep claim evidence that arrives before membership.
Apply consent changes immediately to serving and recheck before outreach.

Retry transient faults with capped exponential backoff and jitter. Isolate bad
rows in a restricted encrypted quarantine with reason codes and replay tooling.
Alert on stalled partitions, poison counts and missing pages. Publish a complete
version only after reconciling the manifest. Keep newer suppressions authoritative.

Partition PostgreSQL by tenant and identity range. Use measure indexes and
keyset pagination over materialized priorities. PostgreSQL gives constraints,
joins and atomic updates but pays for indexes, vacuum, write amplification,
hot partitions and finite primary throughput. Sharding complicates reporting
and rebalancing. Benchmark skew, failover and recovery before promising the SLA.
