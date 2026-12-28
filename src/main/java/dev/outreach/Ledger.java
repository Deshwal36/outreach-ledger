package dev.outreach;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class Ledger {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    Ledger(JdbcTemplate db, ObjectMapper mapper) {
        this.db = db;
        this.mapper = mapper;
    }

    public List<Golden> read(String tenant, String id) {
        Map<String,Golden> members = new LinkedHashMap<>();
        String filter = id == null ? "" : " and source_id=?";
        Object[] args = id == null ? new Object[]{tenant} : new Object[]{tenant,id};
        db.query("""
                select source_id,ref,as_of,payload,destination_version from snapshot join member using(tenant,source_id)
                where tenant=?
                """ + filter + " order by source_id,as_of,payload->>'source_updated_at' nulls first,payload", (RowCallbackHandler) rs -> {
            String source = rs.getString("source_id");
            UUID ref = rs.getObject("ref", UUID.class);
            Golden member = members.computeIfAbsent(source,
                    key -> new Golden(ref, mapper.createObjectNode().put("member_id",key)));
            try {
                member.apply(rs.getObject("as_of", LocalDate.class), mapper.readTree(rs.getString("payload")),
                        rs.getObject("destination_version",UUID.class));
            } catch (JsonProcessingException corrupt) {
                throw new IllegalStateException();
            }
        }, args);
        db.query("""
                select source_id,as_of,restriction from rejected_restriction where tenant=?
                """ + filter, (RowCallbackHandler) rs -> {
            var member = members.get(rs.getString("source_id"));
            if (member != null) member.restrict(rs.getObject("as_of",LocalDate.class),
                    rs.getString("restriction"));
        }, args);
        db.query("""
                select source_id,observed_at,restriction from rejected_v2_restriction where tenant=?
                """ + filter, (RowCallbackHandler) rs -> {
            var member = members.get(rs.getString("source_id"));
            if (member != null) member.rejectedV2(rs.getString("observed_at"),rs.getString("restriction"));
        }, args);
        db.query("""
                select source_id,code,service_day from claim where tenant=? and note='closes_gap'
                """ + filter, (RowCallbackHandler) rs -> {
            Golden member = members.get(rs.getString("source_id"));
            if (member != null) member.close(rs.getString("code"), rs.getObject("service_day", LocalDate.class));
        }, args);
        db.query("""
                select source_id,occurred_at,result,destination
                from outcome join member using(tenant,ref)
                where tenant=?
                """ + filter,
                (RowCallbackHandler) rs -> {
            Golden member = members.get(rs.getString("source_id"));
            if (member != null) member.recordContact(rs.getTimestamp("occurred_at").toInstant(),
                    rs.getString("result"),rs.getString("destination"));
        }, args);
        return new ArrayList<>(members.values());
    }

    public Map<String,Object> status(String tenant) {
        var members = read(tenant,null);
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("members", members.size());
        result.put("claims", db.queryForObject("select count(*) from claim where tenant=?", Long.class, tenant));
        result.put("openGaps", members.stream().mapToInt(m -> m.gaps.size()).sum());
        result.put("actionable", members.stream().filter(Golden::actionable).count());
        result.put("suppressed", members.stream().filter(m -> m.suppression() != null).count());
        result.put("lastIngest", db.queryForMap("""
            select (select completed_at from ingest where tenant=?) as completed_at,
                   (select rejected from ingest where tenant=?) as rejected
            """, tenant, tenant));
        return result;
    }
}
