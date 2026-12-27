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
