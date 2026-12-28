package dev.outreach;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.TreeSet;

@Service
class ExportReader {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final boolean acceptV2;

    ExportReader(JdbcTemplate db, ObjectMapper mapper,
                 @Value("${veridian.v2.enabled:true}") boolean acceptV2) {
        this.acceptV2 = acceptV2;
        this.db = db;
        this.mapper = mapper;
    }

    record Report(int processed, int inserted, int rejected) {}

    @Transactional
    public Report ingest(String tenant, JsonNode export, boolean members) {
        var feed = MemberFeed.parse(export,members,acceptV2);
        JsonNode rows = feed.rows();
        int rejected = 0;
        int added = 0;
        // Serialize small imports per tenant, including concurrent first inserts.
        db.queryForList("select pg_advisory_xact_lock(hashtext(?))", tenant);
        for (JsonNode row : rows) {
            try {
                String id = feed.identity(row);
                if (!members) {
                    added += claim(tenant,id,row);
                } else if (feed.v2()) {
                    var canonical = feed.adapt(row,mapper);
                    added += snapshot(tenant,id,canonical.day(),canonical.data(),true);
                } else {
                    require(!row.has("subject_id") && !row.has("record_version") && !row.has("source_updated_at"));
                    added += snapshot(tenant,id,feed.baseline(),row,false);
                }
            } catch (IllegalArgumentException invalid) {
                rejected++;
                if (feed.v2()) retainV2(tenant,feed,row);
                else if (members) retainRestrictions(tenant,feed.baseline(),row);
            }
        }
        db.update("""
            insert into ingest values (?,clock_timestamp(),?)
            on conflict (tenant) do update set completed_at=excluded.completed_at,
                rejected=excluded.rejected
            """, tenant, rejected);
        return new Report(rows.size(), added, rejected);
    }

    // Invalid rows cannot grant permission or change demographics. Only explicit
    // denials survive, under exactly the same identity and page transaction.
    private void retainRestrictions(String tenant, LocalDate day, JsonNode row) {
        String id;
        try {
            id = required(row,"member_id");
            require(id.equals(row.get("member_id").textValue()));
        } catch (IllegalArgumentException ambiguous) {
            return;
        }
        var prefs = row.path("contact_prefs");
        var restrictions = new TreeSet<String>();
        if ("deceased".equals(row.path("enrollment_status").asText().strip())) restrictions.add("deceased");
        if (prefs.path("do_not_contact").isBoolean() && prefs.get("do_not_contact").booleanValue()) {
            restrictions.add("opt_out");
        }
        for (String key : new String[]{"phone","sms"}) {
            if (prefs.path(key).isBoolean() && !prefs.get(key).booleanValue()) restrictions.add(key);
        }
        for (String kind : restrictions) {
            db.update("insert into rejected_restriction values (?,?,?,?) on conflict do nothing",
                    tenant,id,day,kind);
        }
    }

    private void retainV2(String tenant, MemberFeed feed, JsonNode row) {
        String id;
        try {
            id = feed.identity(row);
        } catch (IllegalArgumentException ambiguous) {
            return;
        }
        var evidence = new TreeSet<String>();
        String status = row.path("status").asText().strip();
        if (Set.of("deceased","disenrolled").contains(status)) evidence.add(status);
        String consent = row.path("consent").path("outreach_status").asText().strip();
        if ("opted_out".equals(consent)) evidence.add(consent);
        else if (row.has("consent") && !"opted_in".equals(consent)) evidence.add("unknown");
        if ("wrong_number".equals(row.path("last_outreach").path("outcome").asText().strip())) {
            String eventTime;
            try {
                eventTime = instant(required(row.path("last_outreach"),"at")).toString();
            } catch (IllegalArgumentException ambiguous) {
                eventTime = "";
            }
            // A rejected phone cannot establish a safe binding.
            db.update("insert into rejected_v2_restriction values (?,?,?,?) on conflict do nothing",
                    tenant,id,eventTime,"wrong_number");
        }
        if (evidence.isEmpty()) return;
        String observed;
        try {
            observed = MemberFeed.timestamp(row).toString();
        } catch (IllegalArgumentException missingTime) {
            // Untimed denials cannot be proved older than a permission.
            observed = "";
        }
        for (String kind : evidence) {
            db.update("insert into rejected_v2_restriction values (?,?,?,?) on conflict do nothing",
                    tenant,id,observed,kind);
        }
    }

    private int snapshot(String tenant, String id, LocalDate baseline, JsonNode row, boolean v2) {
        ObjectNode data = mapper.createObjectNode();
        for (String field : new String[]{"first_name","last_name","sex","preferred_language",
                "phone","care_manager","risk_level","enrollment_status"}) {
            if ("phone".equals(field) && row.path(field).isTextual() && row.get(field).asText().isBlank()) {
                data.put("phone", "");
            } else if (row.hasNonNull(field)) {
                data.put(field, required(row, field));
            }
        }
        if (row.hasNonNull("birth_year")) {
            JsonNode year = row.get("birth_year");
            require(year.isIntegralNumber() && year.canConvertToInt()
                    && year.asInt() > 0 && year.asInt() <= baseline.getYear());
            data.set("birth_year", year);
        }
        if (v2) {
            for (String field : new String[]{"source_updated_at","record_version","outreach_status"}) {
                if (row.has(field)) data.set(field,row.get(field));
            }
        } else {
            preferences(row,data);
        }
        if (row.hasNonNull("open_gaps")) {
            require(row.get("open_gaps").isArray() && row.get("open_gaps").size() <= 32);
            var gaps = new TreeSet<String>();
            for (JsonNode gap : row.get("open_gaps")) gaps.add(value(gap));
            data.set("open_gaps", mapper.valueToTree(gaps));
        }
        if (row.hasNonNull("last_contact_at")) {
            data.put("last_contact_at", instant(required(row,"last_contact_at")).toString());
            data.put("last_contact_outcome", required(row,"last_contact_outcome"));
        } else {
            require(!row.hasNonNull("last_contact_outcome"));
        }
        require(data.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 1600);
        db.update("insert into member(tenant,source_id) values (?,?) on conflict do nothing", tenant, id);
        return db.update("insert into snapshot(tenant,source_id,as_of,payload) values (?,?,?,?::jsonb) on conflict do nothing",
                tenant, id, baseline, data.toString());
    }

    private void preferences(JsonNode row, ObjectNode data) {
        JsonNode prefs = row.path("contact_prefs");
        ObjectNode consent = data.putObject("contact_prefs");
        for (String key : new String[]{"phone","sms","do_not_contact"}) {
            consent.put(key, prefs.path(key).isBoolean()
                    ? prefs.path(key).booleanValue() : key.equals("do_not_contact"));
        }
        if (!prefs.path("phone").isBoolean() || !prefs.path("sms").isBoolean()) {
            consent.put("do_not_contact",true);
        }
    }

    private int claim(String tenant, String id, JsonNode row) {
        LocalDate day = date(row,"service_date");
        LocalDate received = date(row,"received_date");
        require(!received.isBefore(day));
        return db.update("insert into claim values (?,?,?,?,?,?) on conflict do nothing",
                tenant, id, required(row,"code"), day, received, required(row,"note"));
    }

    static String required(JsonNode row, String field) {
        return value(row.path(field));
    }

    private static String value(JsonNode node) {
        require(node.isTextual());
        String s = node.textValue().strip();
        require(!s.isEmpty() && s.length() <= 128 && s.indexOf(0) < 0 && s.chars().noneMatch(Character::isISOControl));
        return s;
    }

    static LocalDate date(JsonNode row, String field) {
        try {
            LocalDate date = LocalDate.parse(required(row, field));
            require(date.getYear() >= 1 && date.getYear() <= 9999);
            return date;
        } catch (java.time.DateTimeException invalid) {
            throw new IllegalArgumentException();
        }
    }

    static Instant instant(String value) {
        try {
            return java.time.OffsetDateTime.parse(value).toInstant();
        } catch (java.time.DateTimeException invalid) {
            throw new IllegalArgumentException();
        }
    }

    static void require(boolean condition) {
        if (!condition) throw new IllegalArgumentException();
    }
}
