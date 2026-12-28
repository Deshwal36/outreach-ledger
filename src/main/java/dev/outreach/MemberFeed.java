package dev.outreach;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.List;
import java.util.Set;

import static dev.outreach.ExportReader.*;

// Vendor envelope and record names stop here. Both versions use the same
// canonical snapshot validator, source identity, transaction and ledger.
record MemberFeed(boolean v2, JsonNode rows, LocalDate baseline) {
    private static final DateTimeFormatter UTC = new DateTimeFormatterBuilder().appendInstant(9).toFormatter();
    private static final List<String> TIERS = List.of("Low","Moderate","High","Very High");

    static MemberFeed parse(JsonNode body, boolean members, boolean enabled) {
        require(body.isObject());
        boolean v2 = isTwo(body.path("schema_version"));
        if (v2) {
            require(members && enabled && !body.has("data") && !body.has("snapshot_date"));
        } else {
            require(!body.has("records") && (!body.has("schema_version")
                    || (body.path("schema_version").isIntegralNumber() && body.path("schema_version").asLong()==1
                        && body.path("schema_version").canConvertToInt())));
        }
        var rows = body.path(v2 ? "records" : "data");
        require(rows.isArray() && rows.size() <= 1000);
        return new MemberFeed(v2, rows, members && !v2 ? date(body,"snapshot_date") : null);
    }

    private static boolean isTwo(JsonNode version) {
        return version.isIntegralNumber() && version.canConvertToInt() && version.asInt()==2;
    }

    String identity(JsonNode row) {
        String field = v2 ? "subject_id" : "member_id";
        String id = required(row,field);
        require(id.equals(row.get(field).textValue()));
        if (v2) require(!row.has("member_id"));
        return id;
    }

    static Instant timestamp(JsonNode row) {
        String raw = required(row,"source_updated_at");
        require(raw.endsWith("Z") || raw.endsWith("+00:00"));
        Instant time = instant(raw);
        int year = time.atZone(ZoneOffset.UTC).getYear();
        require(year >= 1 && year <= 9999);
        return time;
    }

    static String consent(JsonNode row) {
        var status = row.path("consent").path("outreach_status");
        if (status.isMissingNode() || status.isNull()) return null;
        String value = status.asText().strip();
        require(Set.of("opted_in","opted_out","unknown").contains(value));
        return value;
    }

    record Observation(LocalDate day, ObjectNode data) {}

    Observation adapt(JsonNode row, ObjectMapper mapper) {
        require(isTwo(row.path("record_version")));
        Instant at = timestamp(row);
        ObjectNode data = mapper.createObjectNode();
        data.put("source_updated_at",UTC.format(at));
        data.put("record_version",2);
        for (var key : List.of("first_name","last_name","sex","birth_year","preferred_language",
                "care_manager","open_gaps")) {
            if (row.hasNonNull(key)) data.set(key,row.get(key));
        }
        if (row.hasNonNull("risk_tier")) {
            var tier = row.get("risk_tier");
            require(tier.isIntegralNumber() && tier.canConvertToInt() && tier.asInt()>=1 && tier.asInt()<=4);
            data.put("risk_level",TIERS.get(tier.asInt()-1));
        }
        if (row.hasNonNull("status")) {
            String status = required(row,"status");
            require(Set.of("active","deceased","disenrolled").contains(status));
            data.put("enrollment_status",status);
        }
        for (String key : List.of("contact","consent","last_outreach")) {
            require(!row.hasNonNull(key) || row.get(key).isObject());
        }
        var contact = row.path("contact");
        if (contact.hasNonNull("phone_e164")) {
            String number = required(contact,"phone_e164");
            require(number.matches("[+][1-9][0-9]{1,14}"));
            // Match v1 domestic digits and the existing bound-outcome format.
            data.put("phone", number.matches("[+]1[0-9]{10}") ? number.substring(2) : number);
        }
        String status = consent(row);
        if (status != null) data.put("outreach_status",status);
        var history = row.path("last_outreach");
        if (history.hasNonNull("at") && history.hasNonNull("outcome")) {
            data.put("last_contact_at",required(history,"at"));
            data.put("last_contact_outcome",required(history,"outcome"));
        } else {
            require(!history.hasNonNull("outcome"));
        }
        return new Observation(at.atZone(ZoneOffset.UTC).toLocalDate(),data);
    }
}
