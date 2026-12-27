package dev.outreach;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.TreeSet;

@Service
class ExportReader {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    ExportReader(JdbcTemplate db, ObjectMapper mapper) {
        this.db = db;
        this.mapper = mapper;
    }

    record Report(int processed, int inserted, int rejected) {}

    @Transactional
    public Report ingest(String tenant, JsonNode export, boolean members) {
        JsonNode rows = export.path("data");
        require(rows.isArray() && rows.size() <= 1000);
        LocalDate baseline = members ? date(export, "snapshot_date") : null;
        int rejected = 0;
        int added = 0;
        // Serialize small imports per tenant, including concurrent first inserts.
        db.queryForList("select pg_advisory_xact_lock(hashtext(?))", tenant);
        for (JsonNode row : rows) {
            try {
                String id = required(row, "member_id");
                require(id.equals(row.get("member_id").textValue()));
                added += members ? snapshot(tenant, id, baseline, row) : claim(tenant, id, row);
            } catch (IllegalArgumentException invalid) {
                rejected++;
                if (members) retainRestrictions(tenant, baseline, row);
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

    private int snapshot(String tenant, String id, LocalDate baseline, JsonNode row) {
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
        JsonNode prefs = row.path("contact_prefs");
        ObjectNode consent = data.putObject("contact_prefs");
        for (String key : new String[]{"phone","sms","do_not_contact"}) {
            consent.put(key, prefs.path(key).isBoolean()
                    ? prefs.path(key).booleanValue() : key.equals("do_not_contact"));
        }
        if (!prefs.path("phone").isBoolean() || !prefs.path("sms").isBoolean()) {
            consent.put("do_not_contact",true);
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

    private static LocalDate date(JsonNode row, String field) {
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
