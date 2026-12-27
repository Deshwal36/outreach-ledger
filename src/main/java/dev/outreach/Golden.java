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
    private final EnumSet<Channel> channels = EnumSet.noneOf(Channel.class);
    private LocalDate latest;
    private UUID destinationVersion;
    private Instant contact;
    private String outcome;
    private boolean optOut;
    // Only locally bound events have a confirmed destination. Imported evidence
    // keeps the reporting day separately from the contact occurrence.
    private record Evidence(Instant at, String result, String destination, LocalDate reportedOn) {}
    private final List<Evidence> evidence = new ArrayList<>();
    private final NavigableMap<LocalDate,Set<String>> phones = new TreeMap<>();
    private boolean deceased;

    enum Channel { phone, sms }

    Golden(UUID ref, ObjectNode fields) {
        this.ref = ref;
        this.fields = fields;
    }

    // Caller orders evidence by date, then by PostgreSQL JSONB value.
    void apply(LocalDate date, JsonNode data, UUID version) {
        boolean newDay = !date.equals(latest);
        latest = date;
        data.fields().forEachRemaining(entry -> {
            String key = entry.getKey();
            if (!key.startsWith("last_contact_") && !key.equals("contact_prefs")) {
                LocalDate prior = dates.put(key, date);
                if (date.equals(prior) && !entry.getValue().equals(fields.get(key))) {
                    conflicts.add(key);
                } else if (!date.equals(prior)) {
                    conflicts.remove(key);
                }
                fields.set(key, entry.getValue());
            }
        });
        if (data.has("phone")) {
            destinationVersion = version;
            phones.computeIfAbsent(date, ignored -> new HashSet<>()).add(normalize(data.get("phone").asText()));
        }
        if (data.has("open_gaps")) {
            gaps.clear();
            data.get("open_gaps").forEach(gap -> gaps.add(gap.asText()));
        }
        if (newDay) {
            optOut = false;
            channels.addAll(EnumSet.allOf(Channel.class));
        }
        JsonNode prefs = data.path("contact_prefs");
        optOut |= prefs.path("do_not_contact").asBoolean(true);
        channels.removeIf(channel -> !prefs.path(channel.name()).asBoolean(false));
        deceased |= "deceased".equals(data.path("enrollment_status").asText());
        if (data.has("last_contact_at")) {
            recordContact(Instant.parse(data.get("last_contact_at").asText()),
                    data.get("last_contact_outcome").asText(), null, date);
        }
    }

    // Run after valid snapshots. Only a strictly newer complete permission
    // can release a denial. Death stays sticky even after a newer active page.
    void restrict(LocalDate day, String restriction) {
        if ("deceased".equals(restriction)) {
            deceased = true;
        } else if (!day.isBefore(latest)) {
            if ("opt_out".equals(restriction)) optOut = true;
            else channels.remove(Channel.valueOf(restriction));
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
        LocalDate baseline = dates.get("open_gaps");
        if (baseline != null && day.isAfter(baseline) && day.getYear() == baseline.getYear()) {
            gaps.remove(code);
        }
    }

    private static String normalize(String phone) {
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
        // Legacy local failures lack both a binding and a reporting page.
        if (event.reportedOn() == null) return true;
        LocalDate day = LocalDate.ofInstant(event.at(),ZoneOffset.UTC);
        var prior = phones.floorEntry(day);
        var report = phones.floorEntry(event.reportedOn());
        if (report == null) return true;
        if (prior != null && plausible(prior.getValue(),current)) return true;
        // A backfill can add event-day candidates but cannot displace the
        // reporting page. Include intervening changes and same-day disputes.
        if (plausible(report.getValue(),current)) return true;
        return phones.tailMap(day,true).entrySet().stream()
                .takeWhile(e -> !e.getKey().isAfter(event.reportedOn()))
                .anyMatch(e -> plausible(e.getValue(),current));
    }

    private static boolean plausible(Set<String> candidates, String current) {
        return candidates.contains("") || candidates.contains(current);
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
        if (optOut) return "opt_out_or_unknown";
        if (!conflicts.isEmpty()) return "conflict";
        if (!"active".equals(enrollment())) return "inactive_or_unknown";
        if (wrongDestination()) return "WRONG_NUMBER";
        if (channels.isEmpty()) return "no_channel";
        if (destination().isEmpty()) return "invalid_phone";
        return null;
    }

    boolean permits(String channel) {
        return suppression() == null && channels.contains(Channel.valueOf(channel));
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
        prefs.put("do_not_contact",optOut);
        for (var channel : Channel.values()) prefs.put(channel.name(),channels.contains(channel));
        var allowed = result.putArray("allowed_channels");
        if (suppression() == null) channels.forEach(c -> allowed.add(c.name()));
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
