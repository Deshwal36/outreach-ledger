# Build record

Stage 2 • Codex inspected the four exports and brief, calculated acceptance counts,
adapted the local Java 17 smoke build and wrote the initial PostgreSQL schema.
Shivam supplied the historical requirements, deployment authorization and priorities.

One vendor identity per tenant maps to one opaque UUID. No practice IDs, correction
links or crosswalk exist. A unique JSONB snapshot per distinct normalized version
supports conflicting same-day evidence and exact replay. Snapshot date is the only
available baseline clock. Service date establishes gap timing. Receipt is evidence
of delivery. Outreach timestamps describe outreach alone.

Codex implemented normalized imports, reconciliation, status and lookup. The first
local PostgreSQL pass rejected a blank phone. After retaining it as unreachable,
all 112 lookups succeeded and replay added zero rows. Railway readiness returned
UP after pinning PORT to the domain target. Shivam chose public generated demo
access plus a separately keyed export tenant and private reviewer handoff.

Hosted replay (3860f63): successive uploads of both pages and claims yielded
112 members, 8 claims, 174 open gaps, 21 suppressed, 90 actionable. Second
pass inserted zero. Codex added deterministic serving, outcome retries, tenant
gating and a generated sandbox. Local smoke checked lookup boundaries, six
North candidates, identical retry receipts and HTTP 409 on key reuse.

The first Testcontainers run failed a request validation assertion. The demo
gate rejected chunked HTTP before JSON validation. Codex bounded the actual
body at 4096 bytes including chunked input and added oversize coverage.
Eight HTTP/PostgreSQL tests passed with Maven verify. Concurrent inserts,
channel restrictions, closure boundaries, enrollment, access, order, paging
and retry races have executable examples in OutreachTest.

Shivam challenged the initial 90-person eligibility result after the wrong-number
distribution was surfaced. Conservative engineering assumption: phone and SMS
share one destination. Keep consent and gaps intact. Block both channels after
wrong_number until later reached evidence or a different valid ten-digit phone
on a strictly later UTC snapshot day. Normalize punctuation, retain restrictions
on ties and re-evaluate from dated evidence on replay. A missed call cannot
restore contactability. There is no external number-verification service.

Codex added chronology and correction regressions. The first run exposed an
outcome-count assertion spanning two independent test members. Scoping the
count to the intended reference retained the two-event assertion. All ten
PostgreSQL HTTP tests then passed.

Shivam reports rejecting a public demo credential during his access review:
anyone could reuse it. He defined the publication permissions, isolation and
private handoff. This is preliminary disclosure evidence pending personal review.

## Merge and implementation trade-offs

- The confirmed identity boundary is the vendor. Tenant-scoped UUIDs survive
  replay. Shared contact details cannot establish identity. No practice or
  crosswalk feed exists to justify an additional matching service.
- Read projections sort snapshots by the page date and JSONB value. A more
  recent supplied field resolves its own conflict. Equal-day disputes remain
  visible and prevent outreach. Preferences are intersected for the day.
  Ordinary sparse nulls retain prior evidence. An empty gap array clears the
  baseline. Same-day gap disputes show one deterministic alternative for review.
  There is no finer version clock. Death is permanent in this prototype.
- Snapshot year proxies for measure year. Match exact code and closure note.
  Retain unmatched and informational claims. Service must follow the current
  gap baseline. A later explicit baseline is authoritative. Retain evidence
  for recomputation but omit speculative correction and reversal protocols.
  No upstream event IDs exist. Matching normalized claim tuples collapse
  indistinguishable duplicates. Distinct receipt dates retain separate evidence.
- Latest outreach uses the greatest occurrence timestamp across exports and
  local events. Lexical result order breaks ties. Number reliability uses all
  evidence so later unanswered attempts cannot mask an earlier failure.
  A supplied changed phone must pass the local syntax check. This approximates
  validation and cannot prove real number ownership.
- PostgreSQL constraints cover concurrent identity creation. A short transaction
  advisory lock per tenant protects authorization checks and retry decisions
  across app replicas. A hash collision adds waiting. Snapshot and outcome
  history increase read cost. See [architecture](ARCHITECTURE.md).
- The filter assigns the tenant. A request never selects a tenant by ID.
  The private key grants export-wide access. The server also checks the
  composite tenant and UUID on writes. No public fixture import. Cap demo
  writes in PostgreSQL and bound each process's request volume. This gives a
  runnable review path without requiring a portal field for secrets. Production
  needs per-user permissions, key rotation, transport policy, encrypted backups,
  audit controls and edge rate limits.
- Structured application logs use fixed event labels, allowed feed names and
  counts. Framework diagnostics are disabled to avoid copying exception text.
  This trades away root-cause detail. Keep proxies and database logging under
  independent review before handling real data. All test data here is synthetic.

## Verified by Codex

The hosted PostgreSQL dataset survived the API deployment. A subsequent private
three-file replay inserted and rejected zero rows in every batch. An independent
comparison of 112 hosted search results against the source validated current
preferences, allowed channels, suppression, remaining gaps, ordering and every
manager's subset. Counts after the contactability change were 30 suppressed and
81 actionable. Hosted requests with absent and invalid keys returned 401 and a
private-only lookup through the demo returned 404. The README demo requests ran
over HTTPS and a repeated request returned the original receipt.

The local Docker build succeeded. Maven verify ran ten tests with PostgreSQL 16
and zero failures or skips. The tests cover replay and concurrent retries,
temporal reconciliation, duplicate versions, partial rejection, ranking,
pagination, contact safety, public limits and tenant separation. A sample of
four Railway runtime log lines contained zero supplied member identifiers,
names, phone numbers or configured key matches. This sampled check covers
application logs during that revision only.

The stage disclosure records Codex execution. Shivam owns the independent
review, credential handoff and final submission.

Final runtime check: Railway reported success on redeploy. The same demo retry
returned replay=true with the original recording time, and lookup retained its
occurrence time. Both probes returned UP. Aggregate status retained the original
batch completion time and 112 / 8 / 174 / 30 / 81 member, claim, gap, suppressed
and actionable totals. The landing page served HTML. The temporary local test
JVMs and database container were stopped after the integration run.

## Stage 2 independent review corrections

Shivam supplied the independent Codex failure report and requested narrow
corrections. The frozen implementation let two unsafe cases through on
PostgreSQL. New HTTP tests observed a missing suppression reason for a broken
snapshot with an explicit denial and for a restored number after two failures.
The original runbook produced HTTP 401 for ingestion and Docker rejected the
image reference. These were reproduced before changing their respective paths.

### Rejected evidence

V3 adds a unique denial per tenant, exact source identity, snapshot day and
restriction. Strict JSON parsing rejects duplicate keys. Blank, non-textual
and padded identities cannot attach a restriction. The feed and tenant are
server-scoped. Invalid page dates fail before writes. Only an explicit boolean
global opt-out, false channel permission or deceased flag survives a rejected
row. All other fields in that row are discarded. No partial golden identity
is created. Evidence may arrive before the first valid snapshot.

The existing transaction covers restrictions, valid siblings and batch status.
The row counts as rejected. Lookup, worklist and outcome checks all read the
same evidence. A denial wins a same-day tie. Release requires a strictly newer
accepted page with explicit, complete preference flags. Death remains sticky.
No rejected payload is retained. The batch summary stores the latest rejected
count and V3 retains the minimal denial metadata. Re-import previously rejected
pages to recover earlier restrictions. Rejection counts alone cannot reconstruct
missing evidence.

### Contact evidence

V4 adds a nullable normalized destination to the tenant-scoped outcome ledger.
This sensitive column stays internal. Original receipts remain unchanged. The
tenant lock covers lookup, permission and the destination captured at submission.
An exact retry returns its original receipt before checking current permission.
The endpoint is for logging completed attempts on the current number. It cannot
reliably import historical attempts on previous numbers. A denied write receives
409. Preserve that evidence upstream for controlled reconciliation. The endpoint
does not authorize a call.

Imported and pre-migration attempts lack a destination. Infer candidates from
the latest known phone set on or before the UTC occurrence date. A failure
before the first snapshot implicates the first observed set. A disputed day
implicates every candidate. Unknown or invalid evidence can conservatively block
outreach. Ambiguous successes cannot restore access. A strictly later reached
event attributed to the same digits can clear a failure. Phone and SMS share
one contactability decision. Evidence is scoped to the tenant and member,
including when different members share a number. Late source data can refine
inferences. Digit syntax alone never establishes ownership. Consent, death
and enrollment remain independent restrictions.

### Regression evidence

Codex ran Maven verify against PostgreSQL 16 with 17 HTTP tests passing. The
canonical replay test compares stored memberships and references, all snapshot
versions, restrictions, claims, events, original retry receipts, field dates,
business totals and ordered worklists after identical and reversed deliveries.
It excludes the batch clock. Filter types are checked before reading rows,
including an empty result and the unavailable practice filter.

The corrected header and Docker continuation ran with local throwaway
credentials. All four migrations succeeded against the disposable PostgreSQL
database, initially on V2. Authenticated imports inserted 100, 12 and 8 rows
with zero rejections. Repeated imports inserted zero. The documented demo
queries and outcome retry succeeded. The Docker health check reported healthy
and readiness returned UP. Reversing the feeds and rows preserved both search
pages, all six ordered manager lists and business counts. The service retained
112 members, eight claims, 174 of 178 initial gaps, 30 suppressed and 81 actionable.
