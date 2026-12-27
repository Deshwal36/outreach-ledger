package dev.outreach;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

final class Golden {
    final UUID ref;
    final ObjectNode fields;
    final Map<String, LocalDate> dates = new TreeMap<>();
    final Set<String> conflicts = new TreeSet<>();
    final Set<String> gaps = new TreeSet<>();
    private final EnumSet<Channel> channels = EnumSet.noneOf(Channel.class);
    private LocalDate latest;
    private Instant contact;
    private String outcome;
    private boolean optOut;
    private Instant wrongNumber;
    private Instant confirmed;
    private final NavigableMap<LocalDate,String> phones = new TreeMap<>();
    private boolean deceased;

    enum Channel { phone, sms }

    Golden(UUID ref, ObjectNode fields) {
        this.ref = ref;
        this.fields = fields;
    }

    // Caller orders evidence by date, then by PostgreSQL JSONB value.
    void apply(LocalDate date, JsonNode data) {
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
            String digits = data.get("phone").asText().replaceAll("[^0-9]", "");
            phones.put(date,digits);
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
                    data.get("last_contact_outcome").asText());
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

    void recordContact(Instant at, String result) {
        if ("wrong_number".equals(result) && (wrongNumber == null || at.isAfter(wrongNumber))) {
            wrongNumber = at;
        }
        if ("reached".equals(result) && (confirmed == null || at.isAfter(confirmed))) {
            confirmed = at;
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

    // Both channels use one number. A missed call cannot validate it.
    private boolean wrongDestination() {
        if (wrongNumber == null || (confirmed != null && confirmed.isAfter(wrongNumber))) return false;
        LocalDate day = LocalDate.ofInstant(wrongNumber, java.time.ZoneOffset.UTC);
        var original = phones.floorEntry(day);
        if (original == null) original = phones.firstEntry();
        if (original == null || original.getValue().length() != 10) return true;
        return !phones.lastKey().isAfter(day) || phones.lastEntry().getValue().equals(original.getValue());
    }

    String suppression() {
        if (deceased) return "deceased";
        if (optOut) return "opt_out_or_unknown";
        if (!conflicts.isEmpty()) return "conflict";
        if (!"active".equals(fields.path("enrollment_status").asText())) return "inactive_or_unknown";
        if (wrongDestination()) return "WRONG_NUMBER";
        if (channels.isEmpty()) return "no_channel";
        String phone = fields.path("phone").asText("");
        if (!phone.matches("[0-9() .-]+") || phone.replaceAll("[^0-9]", "").length() != 10) {
            return "invalid_phone";
        }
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
        result.put("snapshot_date", latest.toString());
        if (deceased) result.put("enrollment_status", "deceased");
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
