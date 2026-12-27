package dev.outreach;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "API_KEY=migration-test")
@Testcontainers
class PopulatedMigrationTest {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final UUID oldRef = UUID.randomUUID();
    static final UUID oldRetry = UUID.randomUUID();
    static final UUID boundRef = UUID.randomUUID();
    static final UUID boundRetry = UUID.randomUUID();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        var source = new DriverManagerDataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
        Flyway.configure().dataSource(source).target("2").load().migrate();
        var db = new JdbcTemplate(source);
        db.update("insert into member values ('exports','old',?),('exports','bound',?)",oldRef,boundRef);
        db.update("""
                insert into snapshot(tenant,source_id,as_of,payload)
                select tenant,source_id,date '2026-01-01',
                    '{"phone":"2025550105","enrollment_status":"active","open_gaps":["A"],
                      "contact_prefs":{"phone":true,"sms":true,"do_not_contact":false}}'::jsonb
                from member
                """);
        db.update("""
                insert into outcome(tenant,retry_key,ref,occurred_at,recorded_at,channel,result)
                values ('exports',?,?,'2026-01-02T12:00:00Z','2026-01-02T13:00:00Z','phone','wrong_number')
                """,oldRetry,oldRef);
        Flyway.configure().dataSource(source).target("4").load().migrate();
        db.update("""
                insert into outcome(tenant,retry_key,ref,occurred_at,recorded_at,channel,result,destination)
                values ('exports',?,?,'2026-01-02T12:00:00Z','2026-01-02T13:00:00Z','phone','wrong_number','2025550105')
                """,boundRetry,boundRef);
        // The normal application startup must migrate real populated V4 tables.
        registry.add("spring.datasource.url",postgres::getJdbcUrl);
        registry.add("spring.datasource.username",postgres::getUsername);
        registry.add("spring.datasource.password",postgres::getPassword);
    }

    @Autowired ObjectMapper mapper;
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;

    private JsonNode send(String path, ObjectNode data, int expected) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-API-Key","migration-test");
        var response = http.postForEntity(path,new HttpEntity<>(data,headers),JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(expected);
        return response.getBody();
    }

    private JsonNode find(String key) {
        return send("/lookup",mapper.createObjectNode().put("member_id",key),200);
    }

    @Test
    void existingReferencesRestrictionsAndReceiptsSurviveUpgrade() {
        assertThat(db.queryForObject("select count(*) from flyway_schema_history where success",
                Integer.class)).isEqualTo(5);
        for (String id : new String[]{"old","bound"}) {
            boolean legacy = id.equals("old");
            var record = find(id);
            var ref = legacy ? oldRef : boundRef;
            assertThat(ref.toString().equals(record.path("ref").asText())).isTrue();
            assertThat(record.path("reason").asText()).isEqualTo("WRONG_NUMBER");
            var request = mapper.createObjectNode().put("ref",ref.toString())
                    .put("request_id",(legacy ? oldRetry : boundRetry).toString()).put("channel","phone")
                    .put("occurred_at","2026-01-02T12:00:00Z").put("outcome","wrong_number");
            var receipt = send("/outcomes",request,200);
            assertThat(receipt.path("replay").asBoolean()).isTrue();
            assertThat(receipt.path("recordedAt").asText()).isEqualTo("2026-01-02T13:00:00Z");
            send("/outcomes",request.deepCopy().put("channel","sms"),409);
            var page = mapper.createObjectNode().put("snapshot_date","2026-01-03");
            var correction = page.putArray("data").addObject().put("member_id",id).put("phone","2025550106");
            correction.set("contact_prefs",record.get("contact_prefs"));
            send("/imports/members",page,200);
            assertThat(send("/outcomes",request,200).get("recordedAt")).isEqualTo(receipt.get("recordedAt"));
            var latest = find(id);
            assertThat(latest.get("suppressed").asBoolean()).isEqualTo(legacy);
            var fresh = request.deepCopy().put("request_id",UUID.randomUUID().toString())
                    .put("occurred_at","2026-01-04T11:00:00Z");
            send("/outcomes",fresh,400);
            fresh.put("destination_version",record.path("destination_version").asText());
            send("/outcomes",fresh,409);
            fresh.put("destination_version",latest.path("destination_version").asText());
            send("/outcomes",fresh,legacy ? 409 : 200);
            assertThat(find(id).path("suppressed").asBoolean()).isTrue();
        }
        assertThat(db.queryForObject("select count(*) from outcome where tenant='exports'",Integer.class))
                .isEqualTo(3);
    }
}
