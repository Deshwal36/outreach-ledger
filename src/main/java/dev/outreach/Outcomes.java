package dev.outreach;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;

import static dev.outreach.ExportReader.*;

@Service
class Outcomes {
    private final JdbcTemplate db;
    private final Ledger ledger;

    Outcomes(JdbcTemplate db, Ledger ledger) {
        this.db = db;
        this.ledger = ledger;
    }

    record Receipt(UUID requestId, Instant recordedAt, boolean replay) {}
    static class Stale extends RuntimeException {}
    static class Conflict extends RuntimeException {}
    static class Full extends RuntimeException {}

    @Transactional
    public Receipt submit(String tenant, JsonNode body) {
        UUID ref = UUID.fromString(required(body,"ref"));
        UUID retry = UUID.fromString(required(body,"request_id"));
        String channel = required(body,"channel");
        String result = required(body,"outcome");
        require(Set.of("phone","sms").contains(channel));
        require(Set.of("reached","voicemail","no_answer","wrong_number").contains(result));
        Instant time = instant(required(body,"occurred_at"));
        require(!time.isAfter(Instant.now()) && time.getNano() % 1000 == 0);
        OffsetDateTime at = time.atOffset(ZoneOffset.UTC);
        require(at.getYear() > 0 && at.getYear() <= 9999);

        db.queryForList("select pg_advisory_xact_lock(hashtext(?))", tenant);
        // Legacy receipts used a tokenless request. For newer requests the
        // captured version is part of the retry identity, even after a move.
        String version = body.has("destination_version") ? body.path("destination_version").textValue() : null;
        var existing = db.query("""
            select recorded_at,destination_version, (ref=? and occurred_at=? and channel=? and result=?) as same
            from outcome where tenant=? and retry_key=?
            """, (rs,index) -> {
            String original = rs.getString("destination_version");
            if (!rs.getBoolean("same") || (original == null
                    ? body.has("destination_version") : !original.equals(version))) throw new Conflict();
            return new Receipt(retry,rs.getTimestamp("recorded_at").toInstant(),true);
        }, ref,at,channel,result,tenant,retry);
        if (!existing.isEmpty()) return existing.get(0);

        require(version != null && !version.isBlank());
        String source = db.queryForList("select source_id from member where tenant=? and ref=?",
                String.class,tenant,ref).stream().findFirst().orElseThrow(Api.Missing::new);
        Golden member = ledger.read(tenant,source).get(0);
        if (member.destinationVersion() == null || !member.destinationVersion().toString().equals(version)) {
            throw new Stale();
        }
        if (!member.permits(channel)) throw new Conflict();
        if ("demo".equals(tenant) && db.queryForObject(
                "select count(*) from outcome where tenant=?",Integer.class,tenant) >= 500) {
            throw new Full();
        }
        Instant recorded = db.queryForObject("""
            insert into outcome(tenant,retry_key,ref,occurred_at,channel,result,destination,destination_version)
            values (?,?,?,?,?,?,?,?) returning recorded_at
            """, (rs,index) -> rs.getTimestamp(1).toInstant(), tenant,retry,ref,at,channel,result,
                member.destination(),member.destinationVersion());
        return new Receipt(retry, recorded, false);
    }
}
