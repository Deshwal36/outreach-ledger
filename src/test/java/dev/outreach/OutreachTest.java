package dev.outreach;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "API_KEY=test-only")
@Testcontainers
class OutreachTest {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate db;

    ObjectNode row(String id) {
        var node = mapper.createObjectNode().put("member_id",id).put("care_manager","Test")
                .put("enrollment_status","active").put("risk_level","High").put("phone","2025550101");
        node.putObject("contact_prefs").put("phone",true).put("sms",false).put("do_not_contact",false);
        node.putArray("open_gaps").add("A").add("B");
        return node;
    }

    ResponseEntity<JsonNode> post(String path, JsonNode body, boolean keyed) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (keyed) headers.set("X-API-Key","test-only");
        return http.postForEntity(path,new HttpEntity<>(body,headers),JsonNode.class);
    }

    JsonNode ok(String path, JsonNode body) {
        var response = post(path,body,!path.startsWith("/demo/"));
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return response.getBody();
    }

    JsonNode members(String day, JsonNode... entries) {
        var page = mapper.createObjectNode().put("snapshot_date",day);
        var data = page.putArray("data");
        for (var entry : entries) data.add(entry);
        return ok("/imports/members", page);
    }

    JsonNode lookup(String id) {
        return ok("/lookup",mapper.createObjectNode().put("member_id",id));
    }

    @Test
    void concurrentReplayIsolatesInvalidRowsAndSameDayDisputes() {
        var one = row("one");
        var copy = one.deepCopy().put("first_name","Alternate");
        copy.withObject("/contact_prefs").put("do_not_contact",true);
        var invalid = row("bad").put("last_contact_at","unreadable");
        var jobs = IntStream.range(0,4).mapToObj(i -> CompletableFuture.supplyAsync(
                () -> members("2026-03-01",one,invalid,one,copy))).toList();
        int added = 0;
        for (var job : jobs) {
            var report = job.join();
            assertThat(report.path("rejected").asInt()).isOne();
            added += report.path("inserted").asInt();
        }
        assertThat(added).isEqualTo(2);
        assertThat(lookup("one").path("suppressed").asBoolean()).isTrue();
        assertThat(post("/lookup",invalid,true).getStatusCode().value()).isEqualTo(404);
        members("2026-02-01",one);
        assertThat(lookup("one").path("suppressed").asBoolean()).isTrue();
        members("2026-03-02",one);
        // Stage 3: a later v1 grant alone cannot release an explicit opt-out.
        assertThat(lookup("one").path("suppressed").asBoolean()).isTrue();
        delta(update("one","2026-03-03T00:00:00Z","opted_in"));
        assertThat(lookup("one").path("actionable").asBoolean()).isTrue();
        assertThat(lookup("one").has("first_name")).isTrue();
    }

    @Test
    void serviceDateAndYearControlClosureInEitherFeedOrder() {
        var export = mapper.createObjectNode();
        var rows = export.putArray("data");
        for (String day : List.of("2026-02-01","2026-02-02","2026-02-03","2027-01-01","2026-02-04")) {
            rows.addObject().put("member_id","late").put("service_date",day).put("received_date","2027-02-01")
                    .put("code",day.equals("2026-02-04") ? "A" : "B")
                    .put("note",day.equals("2026-02-03") ? "informational" : "closes_gap");
        }
        assertThat(ok("/imports/claims",export).get("inserted").asInt()).isEqualTo(5);
        members("2026-02-02",row("late"));
        assertThat(lookup("late").get("open_gaps").toString()).isEqualTo("[\"B\"]");
        assertThat(ok("/imports/claims",export).get("inserted").asInt()).isZero();
        members("2026-01-01",row("late"));
        assertThat(lookup("late").get("open_gaps").size()).isOne();
        rows.removeAll();
        rows.addObject().put("member_id","late").put("code","B").put("note","closes_gap")
                .put("service_date","2026-02-05").put("received_date","2026-03-01");
        ok("/imports/claims",export);
        assertThat(lookup("late").get("open_gaps").isEmpty()).isTrue();
        assertThat(lookup("late").get("actionable").asBoolean()).isFalse();
    }

    @Test
    void missingConsentEnrollmentAndChannelRules() {
        var unknown = row("unknown");
        unknown.remove("contact_prefs");
        var restricted = row("restricted");
        restricted.withObject("/contact_prefs").remove("do_not_contact");
        var sms = row("sms-only");
        sms.withObject("/contact_prefs").put("phone",false).put("sms",true);
        members("2026-01-01",unknown,restricted,sms,row("dead").put("enrollment_status","deceased"),
                row("pending").put("enrollment_status","pending"),row("empty").put("phone",""));
        for (String id : List.of("dead","pending","unknown","restricted","empty")) {
            assertThat(lookup(id).get("suppressed").asBoolean()).isTrue();
        }
        members("2026-02-01",row("dead"));
        assertThat(lookup("dead").get("suppressed").asBoolean()).isTrue();
        var member = lookup("sms-only");
        assertThat(member.get("allowed_channels").toString()).isEqualTo("[\"sms\"]");
        assertThat(post("/outcomes",event(member),true).getStatusCode().value()).isEqualTo(409);
    }

    ObjectNode event(JsonNode member) {
        return mapper.createObjectNode().put("ref",member.path("ref").asText())
                .put("destination_version",member.path("destination_version").asText())
                .put("request_id",UUID.randomUUID().toString()).put("channel","phone")
                .put("occurred_at","2026-03-02T12:00:00Z").put("outcome","reached");
    }

    @Test
    void concurrentRetriesAndOldSnapshotsPreserveNewestEvent() {
        var original = row("history").put("last_contact_at","2026-01-02T00:00:00Z")
                .put("last_contact_outcome","voicemail");
        members("2026-02-01",original);
        var event = event(lookup("history"));
        var jobs = IntStream.range(0,5).mapToObj(i -> CompletableFuture.supplyAsync(
                () -> ok("/outcomes",event))).toList();
        assertThat(jobs.stream().map(CompletableFuture::join).filter(r -> !r.get("replay").asBoolean()).count())
                .isOne();
        assertThat(post("/outcomes",event.deepCopy().put("outcome","no_answer"),true)
                .getStatusCode().value()).isEqualTo(409);
        ok("/outcomes",event(lookup("history")).put("occurred_at","2026-02-03T01:00:00Z")
                .put("outcome","voicemail"));
        members("2026-02-01",original);
        assertThat(lookup("history").get("last_contact_outcome").asText()).isEqualTo("reached");
        assertThat(db.queryForObject("select count(*) from outcome where tenant='exports' and ref=?::uuid",
                Integer.class,event.get("ref").asText()))
                .isEqualTo(2);
    }

    @Test
    void routeScopeAndStableFilteredPagination() {
        var query = mapper.createObjectNode().put("care_manager","North").put("size",1);
        assertThat(post("/search",query,false).getStatusCode().value()).isEqualTo(401);
        assertThat(post("/demo/imports/members",query,false).getStatusCode().value()).isEqualTo(401);
        assertThat(post("/demo/worklist",mapper.createObjectNode(),false).getStatusCode().value()).isEqualTo(400);
        var first = ok("/demo/worklist",query);
        assertThat(first.get("total").asInt()).isEqualTo(6);
        assertThat(first).isEqualTo(ok("/demo/worklist",query));
        assertThat(first.get("items")).isNotEqualTo(ok("/demo/worklist",query.put("page",2)).get("items"));
        assertThat(ok("/demo/search",query.put("measure","B")).get("total").asInt()).isEqualTo(2);
        members("2026-01-01",row("demo-8"));
        assertThat(lookup("demo-8").get("suppressed").asBoolean()).isFalse();
        var demo = ok("/demo/lookup",mapper.createObjectNode().put("member_id","demo-8"));
        assertThat(demo.get("suppressed").asBoolean()).isTrue();
        assertThat(post("/demo/outcomes",event(lookup("demo-8")),false).getStatusCode().value()).isEqualTo(404);
        assertThat(post("/demo/outcomes",event(demo),false).getStatusCode().value()).isEqualTo(409);
        for (String path : List.of("/ready","/health","/status","/")) {
            assertThat(http.getForEntity(path,String.class).getStatusCode().value()).isEqualTo(200);
        }
    }

    @Test
    void consentAndChronologyAreIndependentOfArrivalOrder() {
        var phoneOnly = row("safety");
        var smsOnly = phoneOnly.deepCopy();
        smsOnly.withObject("/contact_prefs").put("phone",false).put("sms",true);
        members("2026-01-01",phoneOnly,smsOnly);
        assertThat(lookup("safety").path("allowed_channels").isEmpty()).isTrue();
        var newer = row("safety");
        newer.remove("phone");
        newer.remove("open_gaps");
        members("2026-02-01",newer);
        assertThat(lookup("safety").path("open_gaps").size()).isEqualTo(2);
        var noConsent = row("safety");
        noConsent.remove("contact_prefs");
        members("2026-03-01",noConsent);
        members("2026-02-01",phoneOnly);
        assertThat(lookup("safety").path("actionable").asBoolean()).isFalse();
        assertThat(post("/outcomes",event(lookup("safety")),true).getStatusCode().value()).isEqualTo(409);
    }

    @Test
    void invalidAndOversizeRequestsStayPrivate() {
        var privateBody = mapper.createObjectNode().put("member_id","opaque-test-marker");
        assertThat(post("/demo/search",privateBody.put("field","x".repeat(4100)),false)
                .getStatusCode().value()).isEqualTo(413);
        var denied = post("/lookup",privateBody,false);
        assertThat(denied.getStatusCode().value()).isEqualTo(401);
        var bad = post("/demo/search",privateBody.removeAll().put("invalid","opaque-test-marker"),false);
        assertThat(bad.getStatusCode().value()).isEqualTo(400);
        assertThat(bad.getBody().toString()).doesNotContain("opaque-test-marker");
        assertThat(post("/demo/search?debug=1",mapper.createObjectNode(),false).getStatusCode().value())
                .isEqualTo(400);
        assertThat(post("/demo/search",mapper.createObjectNode().put("size",101),false).getStatusCode().value())
                .isEqualTo(400);
    }

    @Test
    void prioritizesRiskThenGapsThenOldestContactThenIdentity() {
        var recent = row("rank-a").put("care_manager","Rank").put("last_contact_at","2026-01-02T00:00:00Z")
                .put("last_contact_outcome","voicemail");
        var older = recent.deepCopy().put("member_id","rank-b").put("last_contact_at","2026-01-01T00:00:00Z");
        var never = row("rank-c").put("care_manager","Rank");
        var fewer = never.deepCopy().put("member_id","rank-d");
        fewer.putArray("open_gaps").add("B");
        var low = never.deepCopy().put("member_id","rank-e").put("risk_level","Low");
        var tied = never.deepCopy().put("member_id","rank-f");
        members("2026-01-04",tied,low,fewer,never,older,recent);
        var query = mapper.createObjectNode().put("care_manager","Rank");
        var items = ok("/worklist",query).get("items");
        var keys = new ArrayList<String>();
        items.forEach(item -> keys.add(item.path("member_id").asText()));
        assertThat(keys).containsExactly("rank-c","rank-f","rank-b","rank-a","rank-d","rank-e");
        assertThat(ok("/worklist",query.put("practice","unknown")).get("total").asInt()).isZero();
    }

    @Test
    void wrongNumberRestrictsBothChannelsUntilCorrectionAndSurvivesReplay() {
        var initial = row("repair");
        initial.withObject("/contact_prefs").put("sms",true);
        members("2026-01-01",initial);
        var fail = event(lookup("repair")).put("outcome","wrong_number");
        ok("/outcomes",fail);
        var blocked = lookup("repair");
        assertThat(blocked.path("reason").asText()).isEqualTo("WRONG_NUMBER");
        assertThat(blocked.get("allowed_channels").size()).isZero();
        assertThat(blocked.get("contact_prefs")).isEqualTo(initial.get("contact_prefs"));
        assertThat(blocked.get("open_gaps").size()).isEqualTo(2);
        assertThat(ok("/outcomes",fail).get("replay").asBoolean()).isTrue();
        assertThat(post("/outcomes",event(blocked).put("channel","sms"),true).getStatusCode().value())
                .isEqualTo(409);
        members("2026-03-03",initial.deepCopy().put("phone","(202) 555-0101"));
        members("2026-01-01",initial);
        assertThat(lookup("repair").path("suppressed").asBoolean()).isTrue();
        var fixed = initial.deepCopy().put("phone","2025550150");
        members("2026-03-04",fixed);
        assertThat(lookup("repair").get("allowed_channels").size()).isEqualTo(2);
        members("2026-03-05",initial);
        assertThat(lookup("repair").path("suppressed").asBoolean()).isTrue();
    }

    @Test
    void newerConfirmationClearsWrongNumberButNoAnswerDoesNot() {
        var bad = row("evidence").put("last_contact_at","2026-03-01T12:00:00Z")
                .put("last_contact_outcome","wrong_number");
        var missed = bad.deepCopy().put("last_contact_at","2026-03-02T12:00:00Z")
                .put("last_contact_outcome","no_answer");
        members("2026-03-02",missed);
        members("2026-03-01",bad);
        assertThat(lookup("evidence").get("reason").asText()).isEqualTo("WRONG_NUMBER");
        var reached = bad.deepCopy().put("last_contact_at","2026-03-03T12:00:00Z")
                .put("last_contact_outcome","reached");
        members("2026-03-03",reached);
        members("2026-03-01",bad);
        assertThat(lookup("evidence").get("actionable").asBoolean()).isTrue();
    }

    private ObjectNode reachable(String id) {
        var member = row(id).put("care_manager","Safety");
        member.withObject("/contact_prefs").put("sms",true);
        return member;
    }

    private void assertRestricted(String id, String reason) {
        var member = lookup(id);
        assertThat(member.path("reason").asText()).isEqualTo(reason);
        assertThat(member.path("suppressed").asBoolean()).isTrue();
        assertThat(member.get("allowed_channels").size()).isZero();
        assertThat(member.path("open_gaps").size()).isEqualTo(2);
        for (String channel : List.of("phone","sms")) {
            assertThat(post("/outcomes",event(member).put("channel",channel),true)
                    .getStatusCode().value()).isEqualTo(409);
        }
        var query = mapper.createObjectNode().put("care_manager","Safety").put("size",100);
        boolean found = false;
        for (var item : ok("/worklist",query).get("items")) {
            found |= id.equals(item.path("member_id").asText());
        }
        assertThat(found).isFalse();
    }

    @Test
    void malformedRestrictionsSurviveReplayAndCannotApplyOrdinaryFields() {
        var opted = reachable("restricted-update");
        var dead = reachable("death-update");
        members("2026-01-01",opted,dead);
        var before = lookup("restricted-update");
        var unsafe = opted.deepCopy().put("last_contact_at","bad").put("first_name","Invalid");
        unsafe.withObject("/contact_prefs").put("do_not_contact",true);
        unsafe.putArray("open_gaps");
        var death = dead.deepCopy().put("enrollment_status","deceased").put("last_contact_at","bad");
        var sibling = row("valid-sibling");
        for (int pass = 0; pass < 2; pass++) {
            var report = members("2026-02-01",unsafe,death,sibling);
            assertThat(report.path("rejected").asInt()).isEqualTo(2);
            assertThat(report.path("inserted").asInt()).isEqualTo(1-pass);
            members("2026-01-15",dead,opted);
            members("2026-02-01",opted,dead);
            assertRestricted("restricted-update","opt_out_or_unknown");
            assertRestricted("death-update","deceased");
        }
        assertThat(lookup("valid-sibling").path("actionable").asBoolean()).isTrue();
        var after = lookup("restricted-update");
        assertThat(after.has("first_name")).isFalse();
        assertThat(after.get("ref").equals(before.get("ref"))).isTrue();
        assertThat(after.at("/contact_prefs/do_not_contact").asBoolean()).isTrue();
        members("2026-02-02",opted,dead);
        // Stage 3: a later v1 grant alone cannot release an explicit opt-out.
        assertThat(lookup("restricted-update").path("suppressed").asBoolean()).isTrue();
        delta(update("restricted-update","2026-02-03T00:00:00Z","opted_in"));
        assertThat(lookup("restricted-update").path("actionable").asBoolean()).isTrue();
        assertRestricted("death-update","deceased");
    }

    @Test
    void restrictionsNeedExactIdentityAndSurviveArrivalBeforeMembership() {
        var unsafe = reachable("early").put("last_contact_at","bad");
        unsafe.withObject("/contact_prefs").put("do_not_contact",true);
        members("2026-02-01",unsafe);
        members("2026-01-01",reachable("early"),reachable("exact"),reachable("alpha"));
        assertRestricted("early","opt_out_or_unknown");
        var ambiguous = unsafe.deepCopy().put("member_id"," exact ");
        var malformed = unsafe.deepCopy().put("member_id",123);
        assertThat(members("2026-02-01",ambiguous,malformed).path("rejected").asInt()).isEqualTo(2);
        assertThat(lookup("exact").get("actionable").asBoolean()).isTrue();
        var badChannel = reachable("alpha").put("last_contact_at","bad");
        badChannel.withObject("/contact_prefs").put("sms",false);
        members("2026-02-01",badChannel);
        assertThat(lookup("alpha").path("allowed_channels").toString()).isEqualTo("[\"phone\"]");
        members("2026-03-01",reachable("alpha"));
        assertThat(lookup("alpha").path("allowed_channels").size()).isEqualTo(2);
        var only = unsafe.deepCopy().put("member_id","demo-1");
        members("2026-01-01",reachable("demo-1"));
        members("2026-02-01",only);
        assertRestricted("demo-1","opt_out_or_unknown");
        assertThat(ok("/demo/lookup",only).get("suppressed").asBoolean()).isFalse();
    }

    @Test
    void failedNumbersRemainIndependentAfterTwoCorrections() {
        var a = reachable("switch");
        var b = a.deepCopy().put("phone","2025550180");
        members("2026-01-01",a);
        var failureA = event(lookup("switch")).put("outcome","wrong_number");
        var receipt = ok("/outcomes",failureA);
        members("2026-03-03",b);
        var failureB = event(lookup("switch")).put("outcome","wrong_number")
                .put("occurred_at","2026-03-04T12:00:00Z");
        ok("/outcomes",failureB);
        members("2026-03-05",a.deepCopy().put("phone","202-555-0101"));
        assertRestricted("switch","WRONG_NUMBER");
        members("2026-01-01",a);
        members("2026-03-03",b);
        assertRestricted("switch","WRONG_NUMBER");
        assertThat(ok("/outcomes",failureA).get("recordedAt")).isEqualTo(receipt.get("recordedAt"));
        var verified = a.deepCopy().put("last_contact_at","2026-03-06T12:00:00Z")
                .put("last_contact_outcome","reached");
        members("2026-03-06",verified);
        assertThat(lookup("switch").get("actionable").asBoolean()).isTrue();
        members("2026-03-07",b);
        assertRestricted("switch","WRONG_NUMBER");
    }

    @Test
    void disputedDayCannotValidateEitherCandidateOrLoseItsFailures() {
        var a = reachable("disputed");
        var b = a.deepCopy().put("phone","2025550120");
        var bad = a.deepCopy().put("last_contact_at","2026-02-01T12:00:00Z")
                .put("last_contact_outcome","wrong_number");
        var reached = b.deepCopy().put("last_contact_at","2026-02-01T13:00:00Z")
                .put("last_contact_outcome","reached");
        members("2026-02-01",bad,reached);
        assertRestricted("disputed","conflict");
        members("2026-02-02",b);
        assertRestricted("disputed","WRONG_NUMBER");
        members("2026-02-03",a);
        members("2026-02-01",reached,bad);
        assertRestricted("disputed","WRONG_NUMBER");
        members("2026-02-04",a.deepCopy().put("last_contact_at","2026-02-04T11:30:00Z")
                .put("last_contact_outcome","reached"));
        assertThat(lookup("disputed").path("actionable").asBoolean()).isTrue();
        members("2026-02-05",b);
        assertRestricted("disputed","WRONG_NUMBER");
    }

    @Test
    void latePhoneHistoryCannotReassignLocalFailureOrOverrideAnotherVeto() {
        var a = reachable("bound");
        var b = a.deepCopy().put("phone","2025550190");
        members("2026-01-01",a);
        var failure = event(lookup("bound")).put("outcome","wrong_number");
        ok("/outcomes",failure);
        members("2026-02-01",b);
        members("2026-03-03",a);
        assertRestricted("bound","WRONG_NUMBER");
        var denied = b.deepCopy();
        denied.withObject("/contact_prefs").put("do_not_contact",true);
        members("2026-03-04",denied);
        assertRestricted("bound","opt_out_or_unknown");
        members("2026-03-05",b.deepCopy().put("enrollment_status","deceased"));
        members("2026-03-06",b);
        assertRestricted("bound","deceased");
        assertThat(ok("/outcomes",failure).path("replay").asBoolean()).isTrue();
    }

    private Map<String,Object> businessState() {
        Map<String,Object> state = new LinkedHashMap<>();
        var page = mapper.createObjectNode().put("size",100);
        state.put("members",ok("/search",page));
        state.put("ordered",ok("/worklist",page.put("care_manager","Replay")));
        var counts = http.getForObject("/status",ObjectNode.class);
        counts.remove("lastIngest");
        state.put("counts",counts);
        // Compare all persisted evidence, including tenant-scoped UUIDs, source
        // provenance, destination bindings and the original server receipt.
        for (String table : List.of("member","snapshot","claim","outcome","rejected_restriction")) {
            state.put(table, db.queryForList("select to_jsonb(t)::text from "+table+
                    " t where tenant='exports' order by to_jsonb(t)",String.class));
        }
        return state;
    }

    @Test
    void identicalAndShuffledReplayPreserveEntireBusinessState() {
        var a = row("repeat-a").put("care_manager","Replay");
        var b = row("repeat-b").put("care_manager","Replay");
        var c = row("repeat-c").put("care_manager","Replay");
        var change = a.deepCopy().put("risk_level","Low");
        change.remove("phone");
        var bad = c.deepCopy().put("last_contact_at","invalid");
        bad.withObject("/contact_prefs").put("do_not_contact",true);
        var claims = mapper.createObjectNode();
        var data = claims.putArray("data");
        var close = data.addObject().put("member_id","repeat-a").put("service_date","2026-02-02")
                .put("received_date","2026-03-10").put("code","B").put("note","closes_gap");
        var info = close.deepCopy().put("member_id","repeat-b").put("note","informational");
        data.add(info);
        members("2026-01-01",a,b,c);
        members("2026-02-01",change,bad);
        ok("/imports/claims",claims);
        var attempt = event(lookup("repeat-b"));
        var original = ok("/outcomes",attempt);
        var canonical = businessState();
        for (boolean shuffled : List.of(false,true)) {
            if (shuffled) {
                claims.putArray("data").add(info).add(close);
                ok("/imports/claims",claims);
                members("2026-02-01",bad,change);
                members("2026-01-01",c,b,a);
            } else {
                members("2026-01-01",a,b,c);
                members("2026-02-01",change,bad);
                ok("/imports/claims",claims);
            }
            var retry = ok("/outcomes",attempt);
            assertThat(retry.path("replay").asBoolean()).isTrue();
            assertThat(retry.get("recordedAt").equals(original.get("recordedAt"))).isTrue();
            var after = businessState();
            for (String section : canonical.keySet()) {
                assertThat(canonical.get(section).equals(after.get(section))).as(section).isTrue();
            }
        }
    }

    @Test
    void invalidFilterCannotHideBehindEmptyResults() {
        for (String field : List.of("practice","enrollment_status","risk_level")) {
            var filter = mapper.createObjectNode().put("care_manager","unassigned").put(field,123);
            assertThat(post("/search",filter,true).getStatusCode().value()).isEqualTo(400);
            assertThat(post("/worklist",filter,true).getStatusCode().value()).isEqualTo(400);
        }
    }

    @Test
    void lateHistoryCannotEraseReportingNumberInEitherOrder() {
        for (boolean late : List.of(true,false)) {
            String id = late ? "report-first" : "history-first";
            var report = reachable(id).put("last_contact_at","2026-01-05T10:00:00Z")
                    .put("last_contact_outcome","wrong_number");
            var old = reachable(id).put("phone","2025550180");
            if (!late) members("2026-01-01",old);
            members("2026-01-10",report);
            assertRestricted(id,"WRONG_NUMBER");
            members("2026-01-01",old);
            members("2026-01-10",report);
            assertRestricted(id,"WRONG_NUMBER");
            // Success between two incompatible observations cannot clear either.
            var ambiguous = report.deepCopy().put("last_contact_at","2026-01-06T10:00:00Z")
                    .put("last_contact_outcome","reached");
            members("2026-01-11",ambiguous);
            assertRestricted(id,"WRONG_NUMBER");
            members("2026-01-12",old);
            assertRestricted(id,"WRONG_NUMBER");
            members("2026-01-13",reachable(id));
            var corrected = report.deepCopy().put("last_contact_at","2026-01-14T12:00:00Z")
                    .put("last_contact_outcome","reached");
            members("2026-01-14",corrected);
            members("2026-01-01",old);
            members("2026-01-10",report);
            assertThat(lookup(id).path("actionable").asBoolean()).isTrue();
            members("2026-01-15",old);
            assertRestricted(id,"WRONG_NUMBER");
            var opted = corrected.deepCopy();
            opted.withObject("/contact_prefs").put("do_not_contact",true);
            members("2026-01-16",opted);
            assertRestricted(id,"opt_out_or_unknown");
            members("2026-01-17",corrected.deepCopy().put("enrollment_status","deceased"));
            members("2026-01-18",corrected);
            assertRestricted(id,"deceased");
        }
    }
    @Test
    void staleClientMustNotFailReplacementEvenAfterReturningToOriginalDigits() {
        var a = reachable("stale-device");
        var b = a.deepCopy().put("phone","2025550179");
        members("2026-01-01",a);
        var captured = event(lookup("stale-device")).put("outcome","wrong_number");
        members("2026-02-01",b);
        assertThat(post("/outcomes",captured,true).getStatusCode().value()).isEqualTo(409);
        assertThat(lookup("stale-device").path("actionable").asBoolean()).isTrue();
        members("2026-03-01",a);
        assertThat(post("/outcomes",captured,true).getStatusCode().value()).isEqualTo(409);
        assertThat(lookup("stale-device").path("actionable").asBoolean()).isTrue();
        assertThat(db.queryForObject("select count(*) from outcome where retry_key=?::uuid",
                Integer.class,captured.get("request_id").asText())).isZero();
    }

    @Test
    void committedReceiptWinsOverReplacementButChangedRetryIsDenied() {
        var a = reachable("before-import").put("care_manager","Capture");
        members("2026-01-01",a);
        var original = lookup("before-import");
        var version = original.path("destination_version").asText();
        assertThat(UUID.fromString(version).version()).isEqualTo(4);
        for (String route : List.of("/search","/worklist")) {
            var list = ok(route,mapper.createObjectNode().put("care_manager","Capture"));
            assertThat(list.at("/items/0/destination_version").asText()).isEqualTo(version);
        }
        var attempt = event(original).put("outcome","wrong_number");
        var receipt = ok("/outcomes",attempt);
        members("2026-03-03",a.deepCopy().put("phone","2025550170"));
        var next = lookup("before-import");
        assertThat(next.path("actionable").asBoolean()).isTrue();
        var fresh = next.get("destination_version").asText();
        assertThat(fresh.equals(version)).isFalse();
        var replay = ok("/outcomes",attempt);
        assertThat(replay.path("replay").asBoolean()).isTrue();
        assertThat(receipt.get("recordedAt").equals(replay.get("recordedAt"))).isTrue();
        var conflict = post("/outcomes",attempt.deepCopy().put("destination_version",fresh),true);
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getBody().toString().contains(version)).isFalse();
        var stripped = attempt.deepCopy();
        stripped.remove("destination_version");
        assertThat(post("/outcomes",stripped,true).getStatusCode().value()).isEqualTo(409);
        members("2026-03-04",a);
        assertRestricted("before-import","WRONG_NUMBER");
    }

    @Test
    void destinationTokenRequiresMatchingTenantMemberAndSnapshot() {
        var a = reachable("scope-a");
        members("2026-01-01",a,reachable("scope-b"));
        var member = lookup("scope-a");
        String version = member.path("destination_version").asText();
        var missing = event(member);
        missing.remove("destination_version");
        assertThat(post("/outcomes",missing,true).getStatusCode().value()).isEqualTo(400);
        var demo = ok("/demo/lookup",mapper.createObjectNode().put("member_id","demo-1"));
        for (JsonNode other : List.of(lookup("scope-b"),demo)) {
            var swapped = event(member).put("destination_version",other.get("destination_version").asText());
            assertThat(post("/outcomes",swapped,true).getStatusCode().value()).isEqualTo(409);
        }
        assertThat(post("/demo/outcomes",event(demo).put("destination_version",version),false)
                .getStatusCode().value()).isEqualTo(409);
        var sparse = a.deepCopy();
        sparse.remove("phone");
        members("2026-02-01",sparse);
        members("2025-12-01",a.deepCopy().put("phone","2025550156"));
        members("2026-01-01",a);
        assertThat(lookup("scope-a").path("destination_version").asText().equals(version)).isTrue();
        assertThat(ok("/outcomes",event(member)).get("replay").asBoolean()).isFalse();
    }

    @Test
    void stickyDeathHasOneEnrollmentValueForLookupSearchAndWorklist() {
        var start = row("sticky-filter").put("care_manager","Enrollment");
        members("2026-01-01",start);
        members("2026-02-01",start.deepCopy().put("enrollment_status","deceased"));
        members("2026-03-01",start);
        var current = lookup("sticky-filter");
        assertThat(current.path("enrollment_status").asText()).isEqualTo("deceased");
        assertThat(current.path("actionable").asBoolean()).isFalse();
        var query = mapper.createObjectNode().put("care_manager","Enrollment");
        query.put("enrollment_status","active");
        assertThat(ok("/search",query).get("total").asInt()).isZero();
        assertThat(ok("/worklist",query).get("total").asInt()).isZero();
        query.put("enrollment_status","deceased");
        assertThat(ok("/search",query).at("/items/0").equals(current)).isTrue();
        assertThat(ok("/worklist",query).get("total").asInt()).isZero();
    }

    @Test
    void inconsistentReportsOfOneSuccessCannotLiftRestriction() {
        var original = reachable("ambiguous-success");
        var bad = original.deepCopy().put("last_contact_at","2026-02-01T10:00:00Z")
                .put("last_contact_outcome","wrong_number");
        var reached = original.deepCopy().put("last_contact_at","2026-02-02T10:00:00Z")
                .put("last_contact_outcome","reached");
        var conflicting = reached.deepCopy().put("phone","2025550180");
        members("2026-02-04",original);
        members("2026-02-03",conflicting);
        members("2026-02-02",reached);
        members("2026-02-01",bad);
        assertRestricted("ambiguous-success","WRONG_NUMBER");
        members("2026-02-05",reached.deepCopy().put("last_contact_at","2026-02-05T10:00:00Z"));
        assertThat(lookup("ambiguous-success").path("actionable").asBoolean()).isTrue();
    }

    @Test
    void backfillsOnlyAddWrongNumberCandidatesUntilSpecificCorrection() {
        var orders = List.of(
                List.of(1,10,11,3), List.of(1,3,10,11),
                List.of(11,10,3,1), List.of(3,11,1,10), List.of(10,1,3,11));
        int index = 0;
        for (var order : orders) {
            String id = "history-order-" + index++;
            var a = reachable(id);
            var b = a.deepCopy().put("phone","2025550180");
            var report = b.deepCopy().put("last_contact_at","2026-01-05T12:00:00Z")
                    .put("last_contact_outcome","wrong_number");
            var pages = Map.of(1,a, 3,b, 10,report, 11,a);
            var seen = new HashSet<Integer>();
            for (int day : order) {
                members(LocalDate.of(2026,1,day).toString(),pages.get(day));
                seen.add(day);
                if (seen.containsAll(List.of(1,10,11))) assertRestricted(id,"WRONG_NUMBER");
            }
            var frozen = lookup(id);
            for (int day : List.of(11,10,1,3)) {
                assertThat(members(LocalDate.of(2026,1,day).toString(),pages.get(day))
                        .path("inserted").asInt()).isZero();
            }
            assertThat(lookup(id).equals(frozen)).isTrue();
            // Each additional observation displaces the previous floor candidate.
            for (int day : List.of(2,4,5,8)) {
                members(LocalDate.of(2026,1,day).toString(),
                        b.deepCopy().put("phone","202555019" + day));
                assertRestricted(id,"WRONG_NUMBER");
            }
            var success = a.deepCopy().put("last_contact_at","2026-01-12T10:00:00Z")
                    .put("last_contact_outcome","reached");
            members("2026-01-12",success);
            assertThat(lookup(id).path("actionable").asBoolean()).isTrue();
            assertThat(lookup(id).get("allowed_channels").size()).isEqualTo(2);
            members("2026-01-13",b);
            assertRestricted(id,"WRONG_NUMBER");
            members("2026-01-14",a);
            assertThat(lookup(id).path("actionable").asBoolean()).isTrue();
        }
    }

    @Test
    void sameDayBackfillCannotNarrowAnUnidentifiedReportingDestination() {
        var original = reachable("sparse-history");
        var sparse = original.deepCopy().put("last_contact_at","2026-01-05T10:00:00Z")
                .put("last_contact_outcome","wrong_number");
        sparse.remove("phone");
        members("2026-01-10",sparse);
        members("2026-01-11",original);
        assertRestricted("sparse-history","WRONG_NUMBER");
        members("2026-01-10",original.deepCopy().put("phone","2025550160"));
        assertRestricted("sparse-history","WRONG_NUMBER");
    }

    private ObjectNode update(String id, String at, String state) {
        var entry = mapper.createObjectNode().put("subject_id",id).put("record_version",2)
                .put("source_updated_at",at);
        if (state != null) entry.putObject("consent").put("outreach_status",state);
        return entry;
    }

    private ObjectNode batch(JsonNode... rows) {
        var page = mapper.createObjectNode().put("schema_version",2);
        var data = page.putArray("records");
        for (var row : rows) data.add(row);
        return page;
    }

    private JsonNode delta(JsonNode... rows) {
        return ok("/imports/members",batch(rows));
    }

    @Test
    void deltaOnlyIdentityHasPhoneOnlyAndPreservesLegacyContract() {
        var first = update("isolated-v2","2026-07-01T04:00:00.123456789Z","opted_in")
                .put("status","active").put("care_manager","Overlap").put("risk_tier",4);
        first.putObject("contact").put("phone_e164","+12025550101");
        first.putArray("open_gaps").add("A").add("B");
        first.putObject("last_outreach").put("at","2026-06-02T09:45:00Z").put("outcome","voicemail");
        assertThat(delta(first,first).path("inserted").asInt()).isOne();
        var member = lookup("isolated-v2");
        assertThat(member.path("actionable").asBoolean()).isTrue();
        assertThat(member.get("allowed_channels").toString()).isEqualTo("[\"phone\"]");
        assertThat(member.get("risk_level").asText()).isEqualTo("Very High");
        assertThat(member.get("last_contact_outcome").asText()).isEqualTo("voicemail");
        assertThat(member.at("/field_updated_at/risk_level").asText()).isEqualTo("2026-07-01T04:00:00.123456789Z");
        assertThat(post("/outcomes",event(member).put("channel","sms"),true).getStatusCode().value()).isEqualTo(409);
        assertThat(ok("/worklist",mapper.createObjectNode().put("care_manager","Overlap"))
                .path("total").asInt()).isOne();
        var old = row("isolated-v2").put("phone","2025550121").put("risk_level","Low");
        members("2026-06-01",old);
        assertThat(delta(first).get("inserted").asInt()).isZero();
        var replay = lookup("isolated-v2");
        assertThat(replay.get("ref").equals(member.get("ref"))).isTrue();
        assertThat(replay.get("destination_version").equals(member.get("destination_version"))).isTrue();
        assertThat(replay.get("risk_level").asText()).isEqualTo("Very High");
        assertThat(ok("/demo/search",mapper.createObjectNode()).get("total").asInt()).isEqualTo(12);
        assertThat(post("/demo/lookup",old,false).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void fieldClocksRespectNanosecondsSparseValuesAndOlderEvidenceInEitherOrder() {
        for (boolean reverse : List.of(true,false)) {
            String id = reverse ? "disordered" : "ordered";
            var origin = row(id).put("risk_level","Low").put("first_name","Example")
                    .put("last_contact_at","2026-01-03T10:00:00Z").put("last_contact_outcome","voicemail");
            var old = update(id,"2026-01-01T15:00:00Z","opted_in").put("care_manager","Earlier")
                    .put("risk_tier",4).put("last_name","Known");
            var first = update(id,"2026-01-06T15:00:00.000000001Z","opted_in").put("risk_tier",4);
            var newer = update(id,"2026-01-06T15:00:00.000000002Z",null).put("risk_tier",2)
                    .putNull("care_manager").putNull("open_gaps").putNull("first_name");
            newer.putObject("last_outreach").putNull("at").putNull("outcome");
            if (reverse) delta(newer,first,old);
            members("2026-01-05",origin);
            if (!reverse) delta(old,first,newer);
            var found = lookup(id);
            assertThat(found.get("care_manager").asText()).isEqualTo("Test");
            assertThat(found.get("first_name").asText()).isEqualTo("Example");
            assertThat(found.get("last_name").asText()).isEqualTo("Known");
            assertThat(found.get("risk_level").asText()).isEqualTo("Moderate");
            assertThat(found.get("last_contact_outcome").asText()).isEqualTo("voicemail");
            assertThat(found.get("open_gaps").size()).isEqualTo(2);
            assertThat(found.get("conflicts").isEmpty()).isTrue();
            assertThat(found.at("/field_updated_at/risk_level").asText()).endsWith("000000002Z");
            delta(first,old,newer);
            members("2026-01-05",origin);
            assertThat(found.equals(lookup(id))).isTrue();
            members("2026-01-07",origin);
            assertThat(lookup(id).path("risk_level").asText()).isEqualTo("Low");
        }
    }

    @Test
    void overlappingVetoesNeedExplicitNewerConfirmationAndRespectChannelDenials() {
        for (String state : List.of("unknown","opted_out")) {
            String id = "blocked-" + state;
            var v1 = row(id).put("care_manager","Safety");
            members("2026-05-01",v1);
            var denied = update(id,"2026-05-03T12:00:00Z",state);
            var permission = update(id,"2026-05-03T18:00:00Z","opted_in");
            delta(permission,denied);
            assertRestricted(id,"opt_out_or_unknown");
            assertThat(lookup(id).get("outreach_status").asText()).isEqualTo(state);
            var partial = update(id,"2026-05-04T01:00:00Z",null);
            partial.putObject("consent").putNull("outreach_status");
            delta(partial,update(id,"2026-05-02T04:00:00Z","opted_in"));
            members("2026-05-05",v1);
            assertRestricted(id,"opt_out_or_unknown");
            var release = update(id,"2026-05-06T10:00:00Z","opted_in");
            delta(release);
            var allowed = lookup(id);
            assertThat(allowed.path("actionable").asBoolean()).isTrue();
            assertThat(allowed.get("allowed_channels").toString()).isEqualTo("[\"phone\"]");
            assertThat(post("/outcomes",event(allowed).put("channel","sms"),true).getStatusCode().value())
                    .isEqualTo(409);
            delta(denied);
            assertThat(lookup(id).equals(allowed)).isTrue();
        }
    }

    @Test
    void lateV1OptOutBeatsTiedOrOlderConfirmationButNewDayCanCorrect() {
        var source = reachable("vendor-overlap");
        source.withObject("/contact_prefs").put("do_not_contact",true);
        var sameDay = update("vendor-overlap","2026-04-05T23:59:59Z","opted_in");
        delta(sameDay,update("vendor-overlap","2026-04-03T10:00:00Z","opted_in"));
        members("2026-04-05",source);
        assertRestricted("vendor-overlap","opt_out_or_unknown");
        delta(update("vendor-overlap","2026-04-06T00:00:00Z","opted_in"));
        assertThat(lookup("vendor-overlap").path("actionable").asBoolean()).isTrue();
        members("2026-04-07",source);
        delta(sameDay);
        assertRestricted("vendor-overlap","opt_out_or_unknown");
    }

    @Test
    void versionChecksAndToggleIsolateInvalidRowsWithoutDiscardingTrustedSafety() {
        var good = update("legit-v2","2026-06-02T00:00:00Z","opted_in").put("risk_tier",2);
        for (var malformed : List.of(batch(good).put("schema_version",3),
                batch(good).put("schema_version","2"),batch(good).putNull("records"),
                batch(good).put("snapshot_date","2026-06-01"),batch(good).putArray("data").objectNode())) {
            assertThat(post("/imports/members",malformed,true).getStatusCode().value()).isEqualTo(400);
        }
        assertThat(post("/imports/claims",batch(good),true).getStatusCode().value()).isEqualTo(400);
        assertThat(post("/imports/members",batch(good),false).getStatusCode().value()).isEqualTo(401);
        assertThat(post("/demo/imports/members",batch(good),false).getStatusCode().value()).isEqualTo(401);
        members("2026-05-01",reachable("malformed-v2"),reachable("bad-death"),reachable("trusted"));
        var deny = update("malformed-v2","2026-05-03T10:00:00Z","opted_out")
                .put("risk_tier",5).put("first_name","Discard");
        var death = update("bad-death","2026-05-03T10:00:00Z","opted_in").put("status","deceased");
        death.putObject("contact").put("phone_e164","invalid");
        var wrongVersion = good.deepCopy().put("record_version",1);
        var invalidTime = good.deepCopy().put("source_updated_at","not-a-date");
        var padded = deny.deepCopy().put("subject_id"," trusted ");
        var absent = deny.deepCopy();
        absent.remove("subject_id");
        var result = delta(deny,death,wrongVersion,padded,absent,invalidTime,good);
        assertThat(result.path("rejected").asInt()).isEqualTo(6);
        assertThat(result.path("inserted").asInt()).isOne();
        assertThat(lookup("malformed-v2").has("first_name")).isFalse();
        assertThat(lookup("trusted").path("actionable").asBoolean()).isTrue();
        assertRestricted("malformed-v2","opt_out_or_unknown");
        assertRestricted("bad-death","deceased");
        var disabled = new ExportReader(db,mapper,false);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> disabled.ingest("exports",batch(good),true))
                .isInstanceOf(IllegalArgumentException.class);
        members("2026-06-10",reachable("malformed-v2"));
        assertRestricted("malformed-v2","opt_out_or_unknown");
        delta(update("malformed-v2","2026-06-11T12:00:00Z","opted_in"));
        assertThat(lookup("malformed-v2").get("actionable").asBoolean()).isTrue();
        assertRestricted("bad-death","deceased");
    }

    @Test
    void clinicalEvidenceSurvivesSchemaTransitionAndSparseUpdates() {
        var source = row("delta-gaps");
        var claims = mapper.createObjectNode();
        claims.putArray("data").addObject().put("member_id","delta-gaps").put("code","A")
                .put("note","closes_gap").put("service_date","2026-02-04").put("received_date","2026-04-01");
        members("2026-02-01",source);
        ok("/imports/claims",claims);
        var replacement = update("delta-gaps","2026-03-01T00:00:00Z","opted_in");
        replacement.putArray("open_gaps").add("C").add("A");
        delta(replacement);
        assertThat(lookup("delta-gaps").get("open_gaps").toString()).isEqualTo("[\"C\"]");
        assertThat(ok("/imports/claims",claims).get("inserted").asInt()).isZero();
        delta(update("delta-gaps","2026-03-02T00:00:00Z",null).putNull("open_gaps"));
        assertThat(lookup("delta-gaps").get("open_gaps").size()).isOne();
        var empty = update("delta-gaps","2026-03-03T00:00:00Z",null);
        empty.putArray("open_gaps");
        delta(empty);
        assertThat(lookup("delta-gaps").get("open_gaps").size()).isZero();
        assertThat(lookup("delta-gaps").get("actionable").asBoolean()).isFalse();
        delta(replacement);
        assertThat(lookup("delta-gaps").get("open_gaps").size()).isZero();
    }

    @Test
    void e164CannotEvadeBoundFailuresOrBreakRecordedReceipts() {
        var before = reachable("overlap-outcomes");
        members("2026-01-01",before);
        var old = lookup("overlap-outcomes");
        var failure = event(old).put("outcome","wrong_number");
        var receipt = ok("/outcomes",failure);
        var restated = update("overlap-outcomes","2026-03-04T12:00:00Z","opted_in");
        restated.putObject("contact").put("phone_e164","+12025550101");
        delta(restated);
        assertRestricted("overlap-outcomes","WRONG_NUMBER");
        var corrected = restated.deepCopy().put("source_updated_at","2026-03-05T00:00:00Z");
        corrected.withObject("/contact").put("phone_e164","+12025550134");
        delta(corrected);
        var now = lookup("overlap-outcomes");
        assertThat(now.path("actionable").asBoolean()).isTrue();
        assertThat(now.get("ref").equals(old.get("ref"))).isTrue();
        assertThat(now.get("destination_version").equals(old.get("destination_version"))).isFalse();
        assertThat(post("/outcomes",event(old),true).getStatusCode().value()).isEqualTo(409);
        assertThat(ok("/outcomes",failure).get("recordedAt").equals(receipt.get("recordedAt"))).isTrue();
        assertThat(post("/outcomes",failure.deepCopy().put("channel","sms"),true)
                .getStatusCode().value()).isEqualTo(409);
        delta(corrected,restated,corrected);
        assertThat(lookup("overlap-outcomes").equals(now)).isTrue();
        members("2026-03-06",before);
        assertRestricted("overlap-outcomes","WRONG_NUMBER");
    }

    @Test
    void disenrollmentMayBeCorrectedButDeathAndChannelVetoSurvive() {
        var start = reachable("inactive-overlap");
        start.withObject("/contact_prefs").put("phone",false);
        members("2026-01-01",start);
        var inactive = update("inactive-overlap","2026-01-02T09:00:00Z","opted_in")
                .put("status","disenrolled");
        var active = update("inactive-overlap","2026-01-02T10:00:00Z","opted_in").put("status","active");
        delta(inactive);
        assertRestricted("inactive-overlap","inactive_or_unknown");
        var filter = mapper.createObjectNode().put("care_manager","Safety").put("enrollment_status","disenrolled");
        assertThat(ok("/search",filter).path("total").asInt()).isOne();
        assertThat(ok("/worklist",filter).path("total").asInt()).isZero();
        delta(active,inactive);
        var restored = lookup("inactive-overlap");
        assertThat(restored.path("actionable").asBoolean()).isTrue();
        assertThat(restored.path("allowed_channels").toString()).isEqualTo("[\"sms\"]");
        assertThat(post("/outcomes",event(restored),true).getStatusCode().value()).isEqualTo(409);
        delta(inactive.deepCopy().put("status","deceased").put("source_updated_at","2025-12-31T00:00:00Z"));
        delta(active);
        assertRestricted("inactive-overlap","deceased");
    }

    @Test
    void sameDayCrossVersionDisputesAreDeterministicAndFailClosed() {
        var origin = reachable("day-overlap").put("risk_level","Low");
        var change = update("day-overlap","2026-04-02T18:00:00Z","opted_in").put("risk_tier",4);
        delta(change);
        members("2026-04-02",origin);
        var first = lookup("day-overlap");
        assertThat(first.path("conflicts").toString()).contains("risk_level");
        assertRestricted("day-overlap","conflict");
        delta(change);
        members("2026-04-02",origin);
        assertThat(lookup("day-overlap").equals(first)).isTrue();
        delta(update("day-overlap","2026-04-03T11:10:00Z",null).put("risk_tier",3));
        assertThat(lookup("day-overlap").path("actionable").asBoolean()).isTrue();
    }

    @Test
    void rejectedPhoneDenialVetoesDeltaFallbackUntilNewerV1PhoneGrant() {
        for (boolean denialFirst : List.of(true,false)) {
            String id = denialFirst ? "denial-first" : "delta-first";
            var invalid = row(id).put("last_contact_at","bad-time");
            invalid.withObject("/contact_prefs").put("phone",false);
            var active = update(id,"2026-02-02T09:00:00Z","opted_in")
                    .put("status","active").put("care_manager","Safety");
            active.putObject("contact").put("phone_e164","+12025550101");
            active.putArray("open_gaps").add("A").add("B");

            if (!denialFirst) delta(active);
            assertThat(members("2026-02-01",invalid).get("rejected").asInt()).isOne();
            delta(active);
            assertRestricted(id,"no_channel");
            var blocked = lookup(id);
            assertThat(blocked.at("/contact_prefs/phone").asBoolean()).isFalse();
            assertThat(blocked.path("outreach_status").asText()).isEqualTo("opted_in");
            members("2026-02-01",invalid);
            delta(active);
            assertThat(lookup(id).equals(blocked)).isTrue();
            assertRestricted(id,"no_channel");

            var grant = row(id).put("care_manager","Safety");
            members("2026-02-01",grant);
            assertRestricted(id,"no_channel");
            members("2026-02-03",grant);
            members("2026-02-01",invalid);
            delta(active);
            var restored = lookup(id);
            assertThat(restored.path("actionable").asBoolean()).isTrue();
            assertThat(restored.path("allowed_channels").toString()).isEqualTo("[\"phone\"]");
            assertThat(ok("/outcomes",event(restored)).path("replay").asBoolean()).isFalse();
        }
    }
}
