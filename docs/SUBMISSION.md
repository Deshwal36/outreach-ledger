# Stage 2 written answer

[Runbook, requests and evidence](../README.md) · [AI disclosure](AI.md)

I chose Java 17, Spring Boot, JDBC and PostgreSQL. The service imports one page per transaction, deduplicates each version and retains claim evidence independently. The private deployment reconciled 112 distinct members and eight claims. Four post-snapshot closures reduced 178 gaps to 174. Replay added zero rows. Nine active records with wrong-number history needed an additional contactability restriction. The final worklist contains 81 candidates across six managers.

The public landing page exposes aggregate counts. Reviewers can test all serving APIs and persistent outcomes against generated fixtures. The export tenant requires a privately shared key. Manager filters scope queries within that tenant. Dated source evidence and event-time outcomes survive replay. Opaque references and JSON request bodies keep member identifiers out of links.

A wrong-number report restricts the reporting number and plausible historical candidates. Only a strictly newer, unambiguous success for the same digits clears that restriction. Outcome writers submit the opaque observation version captured with the member reference. A stale attempt returns 409 for reconciliation. An exact retry preserves the original receipt, including after an intervening import. Enrollment filtering respects sticky death.

No practice attribution, crosswalk, claim reversal or dedicated measure-year field was supplied. The implementation uses the snapshot calendar year and exact codes. Unresolvable consent suppresses outreach. Pagination is deterministic for a fixed state.

At five million records per tenant, I would stage encrypted pages, queue references through an outbox and partition by tenant and source ID. Bound worker concurrency, pause intake at high queue age or pool saturation and alert before 08:30. Retry transient errors with jitter and a cap. Quarantine invalid rows for controlled replay. Compare event times despite queue ordering. Commit deduplication and indexed projections before acknowledgement. PostgreSQL simplifies consistency but adds index maintenance, write amplification and limited primary capacity.
