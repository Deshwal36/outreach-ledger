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

The second independent review found that backfilled histories could move a
failure away from the reporting phone. It also identified stale client views
during concurrent imports. The next section describes the corrected attribution
and submission contract.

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

## Stage 2 focused re-review

The independent reviewer confirmed the malformed-row and shell fixes, reproduced
the late-page and stale-client failures, and supplied reproduction steps. Shivam
prioritized the two safety paths and a small enrollment fix. Codex reproduced
both failures on the frozen implementation, updated code and examples, and ran
PostgreSQL, Docker, replay and deployment checks.

### Reported and inferred destinations

For each imported wrong-number event, take the union of all normalized phone
observations for that tenant and member on or before the reporting snapshot
day, including the report itself and every disputed alternative. Compute this
from immutable rows at read time. For any added history, the original candidate
set remains a subset of the new set. A new January 3 observation cannot erase
January 1 digits implicated by a January 10 report of a January 5 failure.
Neither delivery order nor the nearest observation selects one winner.

Missing or invalid reporting digits leave the failure unattributed and block
conservatively across destinations. Observed blanks also leave uncertainty.
A bound local event still applies only to the captured digits. This wider rule
can suppress a former number that was never dialed, even when last seen well
before the event. The source provides no contact-specific destination to
disprove that possibility. If all observations have usable digits, a phone first seen after a report
is outside that report's candidate set.

An imported success needs explicit reporting digits and one consistent
normalized number from the event-day baseline through reporting. Missing prior evidence, a disputed day, contradictory
reports of the same success or a change across that interval prevents confirmation.
Success must be strictly later than the latest applicable failure. Phone and SMS
share the decision. Opt-out, death, active enrollment, channel grants and open
gaps are evaluated independently. A legacy local failure lacking a destination
and a reporting page blocks conservatively across destinations. An unbound legacy
success cannot clear it. Locally bound failures continue to follow their digits.

### Concurrency and upgrade

Flyway V5 assigns each existing and new snapshot a random UUID. The destination
version follows the winning phone field through sparse merges. Effective phone
observations rotate the token, including a return to old digits and a new page
restating the same digits. Exact replay cannot replace an existing observation.
The server resolves the tenant and member before comparing this random UUID.
Its value is independent of the underlying digits.

After obtaining the existing tenant transaction lock, compare the request against
its original receipt first. A matching retry survives later imports. A changed
version or payload under the same key conflicts. NULL on a historical receipt
represents its original tokenless contract. New submissions require the captured
version. Compare it with the current observation before checking permission and
writing both the version and normalized destination. The lock orders the write
against imports. Import first means a stale write fails without an insert.
Outcome first means the evidence stays attached to the original number. A stale
historical attempt requires upstream reconciliation. Fetching the new version
cannot establish the destination actually used.

Search, lookup and eligibility now use one effective enrollment state. A later
active page cannot hide a prior death from a deceased filter.

### Verification for the next independent review

Maven verify passed 24 tests without skips on PostgreSQL 16. A fresh container
was migrated to V2 and populated with a member and unbound failed attempt. The
test retained those rows through V4, added a destination-bound receipt, then
started the real application to migrate through V5. Both member UUIDs and both
original receipts survived. Changed retries failed, stale versions were refused
and a fresh, correctly scoped event succeeded. No deployed migration was edited.

Regression coverage includes both page orders on separate identities, replay,
disputed evidence, all channel checks, A → B → A, cross-scope attempts and
canonical replay of ledger contents and ordered results. The final Docker image
passed its health check. Local imports and reversed replay reconciled 112
members, eight claims, 174 gaps, 30 suppressed and 81 actionable. Both updated
demo requests shared the original receipt. Private evaluator access still
requires an approved confidential handoff. Generated fixtures are public.

### Final P1-04 review checkpoint

After independent re-review, Codex reproduced the late January 3 failure on
the frozen revision, replaced nearest-prior failure attribution with the union
above, and tested chronological, late and three other page orders. Further
backfills and replay kept A blocked for lookup, worklist and both channels.
A later specific success cleared A while B remained blocked. A separate sparse
report test covers a second phone page arriving on the same reporting day.
The previous full-state replay test still checks versions and original receipts.

The complete Maven verification ran 26 PostgreSQL tests with no failures, errors
or skips. No API, schema or tenant-routing changes were required for this fix.

## Stage 3 • Mixed member feeds

**Confirmed by Elena.** Vendor identity is stable within a tenant. Ordinary fields
follow source freshness across versions. Global opt-outs and unknown consent
suppress outreach independently. Channel grants alone cannot remove a denial.
The v2 envelope is version 2 with a records array. The changelog and delta use
record_version 2. The supplied Stage 3 brief in the task message was used because
a separate brief file was absent from the stage folder.

**Engineering assumptions approved for this cutover.** An explicit accepted v2
opted_in on a strictly later UTC day can clear older restrictions. All denials
win within a day, including against precise confirmations. Absent consent has
no authority. A new identity needs an explicit grant. V1 channel restrictions
survive a v2 global confirmation. Without v1 channel history, grant only phone
following explicit confirmation with an eligible destination. Local eligibility
checks include consent, destination and sticky death. Consent cannot revive the
deceased. Disenrolled members remain searchable and a newer active field can
restore eligibility. A trustworthy denial with no usable timestamp requires
manual correction because its age is unknown.

**Implementation.** The same tenant and source key, normalized immutable JSONB
versions and Flyway V5 UUIDs cover both inputs. Existing v1 rows retain date
granularity. The adapter writes normalized UTC timestamps with nine fractional
digits. Per-field merges use UTC day then exact timestamp when both sides have
one. A differing date-only observation on the same day or disagreement at an
equal instant marks the affected field disputed and blocks serving for outreach.
JSONB ordering gives a deterministic display value. A later comparable value
settles the dispute. Ordinary nulls and absent fields leave known values intact.
Field dates remain available, with additive exact provenance for v2 fields.

V6 adds one denial table for rejected v2 rows keyed by tenant, exact source ID,
time and restriction. No changes to migrations V1–V5. Rejected rows cannot
supply positive authority. Death, disenrollment, negative consent and trustworthy
wrong-number signals survive validation errors. Unbound rejected failures block conservatively. V1 rejected restrictions retain their day clock. Service dates
remain authoritative for claims. A continuously listed gap on a v2 delta keeps
its earlier annual origin so an intervening closure survives. Removal followed
by a new open episode resets that origin. Missing and null arrays preserve gaps,
while an empty array clears them. Contact history keeps actual occurrence time
and number-specific evidence. Trust no inferred permission from phone syntax.

**Verification before independent review.** The initial suite exposed two
superseded v1-only releases and the V5 migration counter. Both release tests now
prove that a later v1 grant stays blocked and only a later v2 opt-in restores
eligibility. The migration test seeds V2 and V4, captures the populated V5
destination version, runs V6, merges and replays v2, and verifies the prior
references, binding, suppression and retry receipts. Maven verify passed 35
tests on PostgreSQL 16, including isolation, reversed deliveries and the v2 gate.

A separate calculation predicted the supplied-data totals. Local Docker and
PostgreSQL reproduced 112 members, 8 claims, 174 gaps, 30 suppressed and 81
actionable before the delta. Six rows produced five distinct observations, four
overlapping identities and one addition. Two newly restricted members leave
the worklist, the addition contributes one, a stale November row loses and an
existing death stays suppressed. Net gaps decreased by one. After replay:
113 members, 8 claims, 173 gaps, 32 suppressed, 80 actionable and one eligible
member without a gap. Reverse replay preserved both search pages, original
references, destination tokens and all six ordered lists. A second local process
with v2 intake disabled rejected the delta, replayed v1 and served the merged
state. Rollback is an intake pause. A bad merged observation requires corrective
evidence. The public deployment stays at Stage 2 pending review.

### Focused re-review • Rejected channel veto

A malformed v1 row could carry a trusted phone denial before the first usable
snapshot. Removing phone from an empty grant set lost that veto when the v2
fallback ran. Keep the latest rejected denial date per channel independently.
Check it before both grant paths. Only a strictly later accepted v1 observation
that explicitly permits that channel can overcome it. Other safety gates still
apply. V2 global permission never releases a channel veto. Existing persisted
restrictions suffice, with no migration or receipt changes.

The generated HTTP regression failed against the frozen cutover code. It now
passes in both orders, with duplicate delivery, same-day permission, worklist
exclusion, denial of both channels and later phone-only restoration. The full
PostgreSQL verification passed 36 tests, including the populated upgrade.
