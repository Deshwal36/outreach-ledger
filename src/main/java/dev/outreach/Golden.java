package dev.outreach;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

final class Golden {
    final UUID ref;
    final ObjectNode fields;
    final Map<String, LocalDate> dates = new TreeMap<>();
    final Set<String> conflicts = new TreeSet<>();
    final Set<String> gaps = new TreeSet<>();
    private LocalDate latest;
    private UUID destinationVersion;
    private Instant contact;
    private String outcome;
    private final OutreachConsent consent = new OutreachConsent();
    private final Map<String,String> sourceTimes = new TreeMap<>();
    private final Set<String> coarse = new HashSet<>();
    private final Map<String,LocalDate> gapOrigins = new HashMap<>();
    private boolean v2Seen;
    // Only locally bound events have a confirmed destination. Imported evidence
    // keeps the reporting day separately from the contact occurrence.
    private record Evidence(Instant at, String result, String destination, LocalDate reportedOn) {}
    private final List<Evidence> evidence = new ArrayList<>();
    private final NavigableMap<LocalDate,Set<String>> phones = new TreeMap<>();
    private boolean deceased;
    private boolean undatedFailure;

    enum Channel { phone, sms }

    Golden(UUID ref, ObjectNode fields) {
        this.ref = ref;
        this.fields = fields;
    }

    // Rows are sorted by UTC day, date-only observations first, then by the
    // fixed-width UTC instant and JSONB. A date-only conflict remains disputed
    // for that day. A strictly later precise field can settle a precise tie.
    void apply(LocalDate date, JsonNode data, UUID version) {
        if (!date.equals(latest)) coarse.clear();
        latest = date;
        String time = data.path("source_updated_at").textValue();
        v2Seen |= time != null;
        data.fields().forEachRemaining(entry -> {
            String key = entry.getKey();
            if (key.startsWith("last_contact_") || key.equals("contact_prefs")
                    || key.equals("record_version") || key.equals("outreach_status")
                    || key.equals("source_updated_at")) return;
            LocalDate prior = dates.put(key,date);
            String previous = sourceTimes.get(key);
            if (time == null) {
                coarse.add(key);
                sourceTimes.remove(key);
            } else {
                sourceTimes.put(key,time);
            }
            boolean tied = date.equals(prior) && (coarse.contains(key) || time.equals(previous));
            if (!tied) conflicts.remove(key);
            else if (!entry.getValue().equals(fields.get(key))) conflicts.add(key);
            fields.set(key,entry.getValue());
        });
        if (data.has("phone")) {
            destinationVersion = version;
            phones.computeIfAbsent(date, ignored -> new HashSet<>()).add(normalize(data.get("phone").asText()));
        }
        if (data.has("open_gaps")) {
            // A carried-forward measure keeps its original claim baseline on
            // a delta. Explicit removal then reappearance starts a new episode.
            if (time == null) gapOrigins.clear();
            gaps.clear();
            data.get("open_gaps").forEach(gap -> {
                String code = gap.asText();
                gaps.add(code);
                gapOrigins.compute(code,(key,prior) ->
                        prior == null || prior.getYear() != date.getYear() ? date : prior);
            });
            gapOrigins.keySet().retainAll(gaps);
        }
        consent.observe(date,data);
        deceased |= "deceased".equals(data.path("enrollment_status").asText());
        if (data.has("last_contact_at")) {
            recordContact(Instant.parse(data.get("last_contact_at").asText()),
                    data.get("last_contact_outcome").asText(), null, data.has("phone") ? date : null);
        }
    }

    void restrict(LocalDate day, String restriction) {
        if ("deceased".equals(restriction)) deceased = true;
        else consent.deny(day,"opt_out".equals(restriction) ? "opted_out" : restriction);
    }

    void rejectedV2(String observed, String restriction) {
        Instant at = observed.isEmpty() ? null : Instant.parse(observed);
        if ("wrong_number".equals(restriction)) {
            if (at == null) undatedFailure = true;
            else recordContact(at,restriction,null);
        } else if ("disenrolled".equals(restriction)) {
            var day = dates.get("enrollment_status");
            var precise = sourceTimes.get("enrollment_status");
            if (at == null || day == null || (precise == null
                    ? !LocalDate.ofInstant(at,ZoneOffset.UTC).isBefore(day)
                    : !at.isBefore(Instant.parse(precise)))) {
                fields.put("enrollment_status",restriction);
            }
        } else {
            restrict(at == null ? LocalDate.MAX : LocalDate.ofInstant(at,ZoneOffset.UTC),restriction);
        }
    }

    void recordContact(Instant at, String result, String destination) {
        recordContact(at,result,destination,null);
    }

    private void recordContact(Instant at, String result, String destination, LocalDate reportedOn) {
        if ("wrong_number".equals(result) || "reached".equals(result)) {
            evidence.add(new Evidence(at,result,destination,reportedOn));
        }
        if (contact == null || at.isAfter(contact)
                || (at.equals(contact) && result.compareTo(outcome) > 0)) {
            contact = at;
            outcome = result;
        }
    }

    void close(String code, LocalDate day) {
        LocalDate baseline = gapOrigins.get(code);
        if (baseline != null && day.isAfter(baseline) && day.getYear() == baseline.getYear()) {
            gaps.remove(code);
        }
    }

    private static String normalize(String phone) {
        if (phone.matches("[+]1[0-9]{10}")) return phone.substring(2);
        if (!phone.matches("[0-9() .-]+")) return "";
        String digits = phone.replaceAll("[^0-9]", "");
        return digits.length() == 10 ? digits : "";
    }

    UUID destinationVersion() {
        return destinationVersion;
    }

    String destination() {
        return normalize(fields.path("phone").asText(""));
    }

    private boolean implicated(Evidence event, String current) {
        if (event.destination() != null) return current.equals(event.destination());
        // Legacy local failures and sparse reports without a phone lack a binding.
        if (event.reportedOn() == null) return true;
        // No destination binding: a backfill must only add suspects. Every
        // observed number through the report day remains plausible, including
        // disputed alternatives. Never choose a single nearest candidate.
        return phones.headMap(event.reportedOn(),true).values().stream()
                .anyMatch(numbers -> numbers.contains("") || numbers.contains(current));
    }

    private boolean confirms(Evidence event, String current) {
        if (event.destination() != null) return current.equals(event.destination());
        if (event.reportedOn() == null || current.isEmpty()) return false;
        LocalDate day = LocalDate.ofInstant(event.at(),ZoneOffset.UTC);
        var prior = phones.floorEntry(day);
        if (prior == null || day.isAfter(event.reportedOn())) return false;
        // A success spanning a destination change or a disputed day is ambiguous.
        return phones.subMap(prior.getKey(),true,event.reportedOn(),true).values().stream()
                .allMatch(numbers -> numbers.equals(Set.of(current)));
    }

    private boolean wrongDestination() {
        String current = destination();
        Instant failure = null;
        // Multiple pages may repeat one success with contradictory attribution.
        // Count that instant only when all its reports agree for this destination.
        Map<Instant,Boolean> confirmations = new HashMap<>();
        for (Evidence event : evidence) {
            if ("wrong_number".equals(event.result())) {
                if ((failure == null || event.at().isAfter(failure)) && implicated(event,current)) {
                    failure = event.at();
                }
            } else {
                confirmations.merge(event.at(),confirms(event,current),Boolean::logicalAnd);
            }
        }
        if (failure == null) return false;
        for (var confirmation : confirmations.entrySet()) {
            if (confirmation.getValue() && confirmation.getKey().isAfter(failure)) return false;
        }
        return true;
    }

    String enrollment() {
        return deceased ? "deceased" : fields.path("enrollment_status").asText();
    }

    String suppression() {
        if ("deceased".equals(enrollment())) return "deceased";
        if (consent.blocked()) return "opt_out_or_unknown";
        if (!conflicts.isEmpty()) return "conflict";
        if (!"active".equals(enrollment())) return "inactive_or_unknown";
        if (undatedFailure || wrongDestination()) return "WRONG_NUMBER";
        if (Arrays.stream(Channel.values()).noneMatch(consent::authorized)) return "no_channel";
        if (destination().isEmpty()) return "invalid_phone";
        return null;
    }

    boolean permits(String channel) {
        return suppression() == null && consent.authorized(Channel.valueOf(channel));
    }

    boolean actionable() {
        return suppression() == null && !gaps.isEmpty();
    }

    ObjectNode view() {
        ObjectNode result = fields.deepCopy();
        result.put("ref", ref.toString());
        result.put("destination_version", destinationVersion == null ? null : destinationVersion.toString());
        result.put("snapshot_date", latest.toString());
        result.put("enrollment_status", enrollment());
        result.put("suppressed", suppression() != null);
        result.put("reason", suppression());
        result.put("actionable", actionable());
        result.put("last_contact_at", contact == null ? null : contact.toString());
        result.put("last_contact_outcome", outcome);
        var open = result.putArray("open_gaps");
        gaps.forEach(open::add);
        var prefs = result.putObject("contact_prefs");
        prefs.put("do_not_contact",consent.blocked());
        if (v2Seen) {
            result.put("outreach_status",consent.state());
            var precise = result.putObject("field_updated_at");
            sourceTimes.forEach(precise::put);
        }
        for (var channel : Channel.values()) prefs.put(channel.name(),consent.authorized(channel));
        var allowed = result.putArray("allowed_channels");
        if (suppression() == null) {
            for (var channel : Channel.values()) if (consent.authorized(channel)) allowed.add(channel.name());
        }
        var provenance = result.putObject("field_dates");
        dates.forEach((key,date) -> provenance.put(key,date.toString()));
        var disputed = result.putArray("conflicts");
        conflicts.forEach(disputed::add);
        return result;
    }

    static final List<String> RISK = List.of("Very High","High","Moderate","Low");

    int priority() {
        int rank = RISK.indexOf(fields.path("risk_level").asText());
        return rank < 0 ? RISK.size() : rank;
    }

    static final Comparator<Golden> ORDER = Comparator.comparingInt(Golden::priority)
            .thenComparingInt(m -> -m.gaps.size())
            .thenComparing(m -> m.contact, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(m -> m.fields.get("member_id").asText());
}
