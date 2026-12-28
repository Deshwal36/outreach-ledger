# Outreach Ledger

[Public service](https://api-production-e1fbd16d.up.railway.app) · [Import totals](https://api-production-e1fbd16d.up.railway.app/status) · [Architecture](docs/ARCHITECTURE.md) · [Decision record](docs/DECISIONS.md) · [AI use](docs/AI.md)

The service reconciles two member pages, recent claims and contact events into a member view and a ranked outreach list. All records are synthetic. The landing page shows aggregate export counts and the latest batch timestamp.

## Stage 3 review candidate

[Cutover note](docs/STAGE_3_CHANGE.md) · [Decision record](docs/DECISIONS.md) · [Stage 3 AI use](docs/STAGE_3_AI.md)

The public URL above serves the submitted Stage 2 build until review passes.
Use a local database to check this branch. The existing feeds, lookup, search,
worklist, outcome receipts and demo retain their paths and tenant boundaries.
The same private member POST accepts a v1 dated page or a v2 delta. Keep the
supplied files outside the Git checkout. Use the helper under Access and imports,
set BASE to the local service and DATA to the external v1 directory. After
importing both pages and claims, set DELTA to the local path of the v2 JSON file.

```sh
private_post imports/members "$DELTA"
private_post imports/members "$DELTA"
curl -fsS "$BASE/status"
```

The v2 envelope requires integer `schema_version=2` and a `records` array.
Each row requires `subject_id`, integer `record_version=2` and a UTC
`source_updated_at`. Unsupported envelopes return 400. Invalid rows count as
rejected and valid siblings proceed. Trustworthy safety denials survive.
The accepted UTC observation timestamp is retained inside the existing
snapshot ledger. Exact duplicate observations insert once. V6 adds an isolated
table for rejected restrictions. V1–V5 and their evidence are unchanged.

* Map subject to the tenant's existing vendor ID. Read `contact.phone_e164`
  and normalize +1 to domestic digits for comparison with v1 and bound events.
  Other country codes remain unavailable for outreach. Tiers 1–4 map to Low,
  Moderate, High and Very High. Priority order is unchanged. Map `status` to
  enrollment and `last_outreach.at/outcome` to contact history.
* Resolve fields independently. V1 uses its snapshot day and v2 uses exact UTC
  time. Contradictory observations of equal or incomparable time suppress.
  Sparse/null fields preserve prior values. A supplied gap array replaces the
  baseline while carrying forward applicable claim closures. Death is sticky.
  Disenrollment blocks until a newer active observation.
* An opted-out or unknown state blocks every channel until explicit v2 opt-in
  on a later UTC day. V1 grants cannot release that restriction. Existing v1
  phone and SMS limits remain in force. An opted-in v2-only member with valid
  digits may use phone only. See the decision record for assumptions and tests.
* To pause v2 imports set `VERIDIAN_V2_ENABLED=false` and restart this release.
  Late v1, claims, merged data, denials and historical receipts remain available.
  Re-enable by setting it to true. Keep the migrated database and current reader.
  A bad observation requires reconciliation even after intake stops.

Verified locally with PostgreSQL 16 and Docker. Six supplied rows added five
observations including one new identity. All 112 prior references survived.
Totals moved from 112 to 113 members, 174 to 173 gaps, 30 to 32 suppressed
and 81 to 80 actionable. Claims stayed at eight. One eligible member had zero
gaps. Replay added nothing. The Stage 2 examples and original counts below
describe the starting state. For this branch, run `./mvnw -B -ntp verify`
for 36 tests including a populated V5 upgrade. The flag was tested against
the same populated local database with v1 still accepting replay.

## Review in two minutes

Use a terminal with curl, jq and uuidgen. The public demo contains 12 generated records. It shares the reconciliation and outcome logic with the export tenant. Public changes are visible to other demo users. Use generated data only.

```sh
BASE=https://api-production-e1fbd16d.up.railway.app
demo() {
  curl -fsS "$BASE/demo/$1" -H 'Content-Type: application/json' --data-binary @-
}
echo '{}' | demo search | jq .total
echo '{"member_id":"demo-8"}' | demo lookup | jq '{suppressed,reason,allowed_channels}'
echo '{"care_manager":"North","measure":"B","page":1,"size":5}' | demo worklist | jq .total
```

Try an idempotent write. Both requests reuse the same body. The receipt keeps its original storage time and the second response has `replay=true`. Capture the version before an attempt. This example selects an eligible generated member and records a synthetic call. It sends no messages.

```sh
payload=$(echo '{"care_manager":"North"}' | demo worklist |
  jq -ce --arg id "$(uuidgen)" '{ref:.items[0].ref, destination_version:.items[0].destination_version, request_id:$id, channel:"phone", outcome:"voicemail", occurred_at:"2026-02-01T12:00:00Z"}')
echo "$payload" | demo outcomes
echo "$payload" | demo outcomes
```

## Access and imports

Public GET routes are `/`, `/status`, `/health` (liveness) and `/ready` (readiness including PostgreSQL).
The four public POST routes under `/demo` always select the demo tenant. They share 120 requests per process per minute, a 4 KiB body limit and 500 stored events per demo tenant. Exhaustion can limit public testing. A fresh local database starts with fresh fixtures.

For the assessment exports omit `/demo` and send `X-API-Key` over HTTPS. The server maps the configured key to one tenant. A missing server key disables private access. The reviewer key allows both ingestion and outcome changes. Obtain it privately from the submitter if permitted. Never include it in a URL or public answer. Keep member details in JSON bodies. Avoid shell tracing, verbose HTTP and response logging.

Each POST takes one unmodified JSON export. The private tenant is already populated on Railway. To reproduce locally or replay with permission, set BASE, DATA (the private dataset directory) and API_KEY in your shell. Feed the header via stdin to keep the key out of process arguments.

```sh
private_post() {
  printf 'X-API-Key: %s\n' "$API_KEY" |
    curl -fsS -H @- -H 'Content-Type: application/json' "$BASE/$1" --data-binary "@$2"
}
private_post imports/members "$DATA/members_page_1.json"
private_post imports/members "$DATA/members_page_2.json"
private_post imports/claims "$DATA/recent_claims.json"
curl -fsS "$BASE/status"
```

Check `processed`, `inserted` and `rejected` per file. A failed row counts as rejected. Explicit safety denials from an otherwise invalid member row survive when the tenant, exact source ID and page date are reliable. Other rejected fields are discarded. Bad envelopes fail with 400. A database failure rolls back that file. Replaying advances the batch clock and leaves business counts stable. Page absence never deletes a member. Files stay outside Git and the container.

## JSON API

POST with `Content-Type: application/json`. Examples use the public prefix. Use the identical bodies on the keyed paths.

| Operation | Body and behavior |
| --- | --- |
| `/lookup` | `{"member_id":"demo-1"}`. Returns the merged member with opaque ref, destination version, field dates, conflicts, contact preferences, effective channels, suppression reason and open gaps. Suppressed members remain visible. |
| `/search` | `{}` includes suppressed records. Optional exact filters are `care_manager`, `measure` (open code), `risk_level`, `enrollment_status` and `practice`. Practice returns zero because the source omits it. |
| `/worklist` | Same filters, requires `care_manager`. Only actionable members. Both lists accept one-based `page` and `size` (default 25, max 100) and return items, total, page and size. |
| `/outcomes` | Use the `ref` and opaque `destination_version` from the same member response, a client-generated UUID `request_id`, `channel` (phone or sms), `outcome` (reached, voicemail, no_answer, wrong_number) and `occurred_at` with UTC offset, up to microseconds, through now. Response includes the independent server recording time. |

400 indicates invalid input, 401 failed authentication, 404 an unknown reference in that tenant, 409 a stale destination, denied channel or conflicting retry, 413 an oversized demo body and 429 a demo limit. The API accepts filters in bodies only. Reuse the same request UUID and event fields on transport retries. A different UUID represents a distinct attempt.

### Outreach safety and access

Capture **both** `ref` and `destination_version` from the same lookup, search or worklist item before attempting contact. The server checks this opaque version against the current phone-bearing observation for that tenant and member while holding the import lock. A newer phone-bearing observation can rotate it even for identical digits. A → B → A rotates it twice. A duplicate page or an older page that leaves the selected phone observation unchanged keeps the version. The token cannot prove number ownership or grant channel permission.

Use the captured version when recording a completed attempt. Missing versions on new writes return 400. **409 `stale_destination` means no attempt was recorded.** Retain the original evidence for manual reconciliation upstream. Never refresh the token and resubmit a historical attempt against the replacement. The endpoint checks current channel eligibility and cannot reconcile earlier attempts on previous destinations. It sends no messages.

Retry a transport failure with the original body, including the version and request ID. Exact retries return the existing receipt even after a change or suppression. Pre-upgrade receipts accept their original tokenless body. Changed content under the same request ID returns 409. A fresh ID represents a separate attempt.

Phone and SMS share a normalized destination. An imported wrong-number event implicates every number observed through its reporting day. This may suppress an older number that was never dialed. Missing reporting digits block conservatively across destinations. Attribution remains inferred. Only strictly later unambiguous success for the same digits can clear that destination's failure. A different usable number has its own history. Ambiguous successes never lift restrictions. Opt-out, death, enrollment and gap rules still apply.

The feed has no practice identifiers. A valid practice filter always returns zero. An evaluator can use every serving API and write demo outcomes without signing in. The shared demo can reach capacity or exhaust contactable fixtures. A fresh local database provides an independent sandbox. If the portal permits confidential credential exchange, request the assessment key directly from the submitter through that private channel. Without it, use the demo or local imports.

## Reproduce locally

Java 17, Docker, OpenSSL and a POSIX shell. Run from the repository root. Testcontainers starts PostgreSQL 16 for integration tests. The application uses Flyway on startup. The example database uses a loopback port and a generated password. Use a fresh database volume and unused container and network names. Keep this shell for subsequent commands. For the image-only path, skip the final Java command. If you already started Java, stop it with Ctrl+C before using the same port.

```sh
./mvnw -B -ntp verify
export POSTGRES_PASSWORD="$(openssl rand -hex 24)"
export API_KEY="$(openssl rand -hex 32)"
docker run -d --name ledger-db -e POSTGRES_PASSWORD -p 127.0.0.1:55432:5432 -v outreach-db:/var/lib/postgresql/data postgres:16-alpine
until docker exec ledger-db pg_isready -h 127.0.0.1 -U postgres; do sleep 1; done
export SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:55432/postgres
export SPRING_DATASOURCE_USERNAME=postgres
export SPRING_DATASOURCE_PASSWORD="$POSTGRES_PASSWORD"
export BASE=http://127.0.0.1:8080
java -jar target/outreach.jar
```

Check readiness with `curl -fsS "$BASE/ready"` after startup. For foreground execution, use a second terminal for imports and keep the same local BASE and API_KEY (set DATA to the external export directory). For Docker instead of the host JVM, use the same database on a private Docker network.

```sh
docker build -t outreach .
docker network create ledger-net
docker network connect ledger-net ledger-db
docker run --network ledger-net -p 127.0.0.1:8080:8080 -e API_KEY -e SPRING_DATASOURCE_USERNAME -e SPRING_DATASOURCE_PASSWORD \
  -e SPRING_DATASOURCE_URL=jdbc:postgresql://ledger-db:5432/postgres outreach
```

On Railway, deploy the Dockerfile with a PostgreSQL service via its internal host. Supply the three datasource variables above using service references, API_KEY as a private environment variable and PORT matching the public target (8080 here). Check readiness before importing. Pushes to GitHub and Railway uploads are separate operations.

## Acceptance evidence and assumptions

* Pages of 100 and 12 contain 112 unique vendor IDs, six managers and 178 gaps. All eight claims match different members. Four closure annotations resolve three CBP and one GSD gaps. Four informational records have no effect. Replay should show **112 members, 8 claims, 174 open gaps, 30 suppressed and 81 actionable**. One contactable member has no gaps. The anonymous totals count only the assessment tenant.
* Enrollment counts are 102 active, seven pending and three deceased. Nine opt out, seven despite a positive channel flag. Seventeen contact pairs are null. Four phones are unusable including a blank and a placeholder. Thirty groups share a normalized phone value and a name pair repeats. There are no duplicate vendor identities, no conflicting versions in these pages and no practice or crosswalk. Match strictly by tenant and vendor ID.
* Gate on active enrollment, explicit global permission, individual channel permission and a usable ten-digit number. Pending, deceased, opt-outs, missing authority and conflicting fields cannot enter outreach. Deceased is sticky. Nine otherwise eligible records have a wrong number. Both channels share the number. A blocked destination returns `WRONG_NUMBER` and retains preferences and gaps. This is a conservative operational assumption.
* Prioritize descending risk (Very High, High, Moderate, Low, unknown), then more gaps, then never contacted or oldest actual contact, then stable source ID. A worklist needs an open gap. Recording an outcome updates history and ranking. There is no arbitrary cooldown.
* Snapshot day is the best available baseline. Present non-null ordinary fields supersede older values. Missing preferences fail closed. Reconcile exact measure codes marked `closes_gap` using strictly later service dates in the same calendar year. All other claims remain evidence. See [decisions](docs/DECISIONS.md) for conflict, time and scaling limitations.

## Scope

This assessment uses small synthetic batches and a shared public sandbox. The service computes lists in memory, serializes tenant writes and exposes aggregate status. It has no real outreach delivery, live vendor polling, production identity federation, multi-vendor linkage, reversal feed, remediation console, worklist UI, production queue or durable rejected-payload store. It makes no production throughput or healthcare-compliance claim.

## Verification

Run `./mvnw -B -ntp verify` for the full suite. The original Stage 2 release had 25 HTTP tests and a migration test. The private files are optional for this suite. The original hosted check used the supplied files, compared both search pages with an independent calculation, checked all six manager lists, tested unauthorized and cross-tenant requests, and replayed a generated outcome after a Railway redeploy. The same receipt and occurrence time survived. See [the build record](docs/DECISIONS.md) for the earlier eligibility counts and fixes.

[Written response](docs/SUBMISSION.md) · [Architecture note](docs/ARCHITECTURE.md) · [Stage 2 AI disclosure](docs/AI.md)
