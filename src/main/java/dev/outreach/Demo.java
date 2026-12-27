package dev.outreach;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
class Demo implements ApplicationRunner {
    private final ExportReader reader;
    private final ObjectMapper mapper;

    Demo(ExportReader reader, ObjectMapper mapper) {
        this.reader = reader;
        this.mapper = mapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        var page = mapper.createObjectNode().put("snapshot_date","2026-01-01");
        var rows = page.putArray("data");
        for (int i = 1; i <= 12; i++) {
            var row = rows.addObject().put("member_id","demo-" + i)
                    .put("first_name","Example").put("last_name","Fixture " + i)
                    .put("phone","2025550100").put("care_manager", i <= 8 ? "North" : "South")
                    .put("risk_level", Golden.RISK.get(i % 4))
                    .put("enrollment_status",i == 10 ? "deceased" : i == 11 ? "pending" : "active");
            row.putObject("contact_prefs").put("phone",true).put("sms",i % 2 == 0)
                    .put("do_not_contact",i == 8);
            var gaps = row.putArray("open_gaps").add("A");
            if (i % 3 == 0) gaps.add("B");
        }
        reader.ingest("demo",page,true);
        var claims = mapper.createObjectNode();
        claims.putArray("data").addObject().put("member_id","demo-2").put("code","A")
                .put("service_date","2026-01-02").put("received_date","2026-01-15")
                .put("note","closes_gap");
        reader.ingest("demo",claims,false);
    }
}
