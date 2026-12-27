package dev.outreach;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

import static dev.outreach.ExportReader.*;

@RestController
class Api {
    private static final Logger log = LoggerFactory.getLogger(Api.class);
    private final Ledger ledger;
    private final ExportReader reader;

    private final Outcomes outcomes;

    Api(Ledger ledger, ExportReader reader, Outcomes outcomes) {
        this.outcomes = outcomes;
        this.ledger = ledger;
        this.reader = reader;
    }

    @GetMapping("/status")
    Map<String,Object> home() {
        return ledger.status("exports");
    }

    @PostMapping("/imports/{feed:members|claims}")
    Report ingest(@RequestAttribute String tenant, @PathVariable String feed, @RequestBody JsonNode body) {
        require("exports".equals(tenant));
        Report report = reader.ingest(tenant,body,feed.equals("members"));
        log.atInfo().addKeyValue("feed",feed).addKeyValue("inserted",report.inserted())
                .addKeyValue("rejected",report.rejected()).log("import_complete");
        return report;
    }

    @PostMapping({"/lookup","/demo/lookup"})
    JsonNode lookup(@RequestAttribute String tenant, @RequestBody JsonNode body) {
        return ledger.read(tenant,required(body,"member_id")).stream().findFirst()
                .orElseThrow(Missing::new).view();
    }

    @PostMapping({"/{operation:search|worklist}","/demo/{operation:search|worklist}"})
    Map<String,Object> list(@RequestAttribute String tenant, @RequestBody JsonNode body,
                            @PathVariable String operation) {
        require(body.isObject());
        body.fieldNames().forEachRemaining(key -> require(Set.of("care_manager","measure",
                "practice","risk_level","enrollment_status","page","size").contains(key)));
        boolean work = operation.equals("worklist");
        String manager = work || body.has("care_manager") ? required(body,"care_manager") : null;
        String measure = body.has("measure") ? required(body,"measure") : null;
        String risk = body.has("risk_level") ? required(body,"risk_level") : null;
        String enrollment = body.has("enrollment_status") ? required(body,"enrollment_status") : null;
        boolean practice = body.has("practice");
        if (practice) required(body,"practice");
        int page = number(body,"page",1,1000000);
        int size = number(body,"size",25,100);
        var matches = ledger.read(tenant,null).stream()
                .filter(m -> !work || m.actionable())
                .filter(m -> manager == null || manager.equals(m.fields.path("care_manager").asText()))
                .filter(m -> measure == null || m.gaps.contains(measure))
                .filter(m -> !practice)
                .filter(m -> risk == null || risk.equals(m.fields.path("risk_level").asText()))
                .filter(m -> enrollment == null || enrollment.equals(m.fields.path("enrollment_status").asText()))
                .sorted(Golden.ORDER).toList();
        var items = matches.stream().skip((long)(page-1)*size).limit(size).map(Golden::view).toList();
        return Map.of("items",items,"total",matches.size(),"page",page,"size",size);
    }

    private static int number(JsonNode body, String key, int fallback, int max) {
        if (!body.has(key)) return fallback;
        JsonNode value = body.get(key);
        require(value.isIntegralNumber() && value.canConvertToInt() && value.asInt()>0 && value.asInt()<=max);
        return value.asInt();
    }

    @PostMapping({"/outcomes","/demo/outcomes"})
    Outcomes.Receipt contact(@RequestAttribute String tenant, @RequestBody JsonNode body) {
        return outcomes.submit(tenant,body);
    }

    @ExceptionHandler(Outcomes.Stale.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Map<String,String> stale() {
        return Map.of("error","stale_destination");
    }

    @ExceptionHandler(Outcomes.Conflict.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Map<String,String> conflict() {
        return Map.of("error","conflicting_retry_or_channel_denied");
    }

    @ExceptionHandler(Outcomes.Full.class)
    @ResponseStatus(HttpStatus.TOO_MANY_REQUESTS)
    Map<String,String> full() {
        return Map.of("error","demo_capacity");
    }

    static class Missing extends RuntimeException {}

    @ExceptionHandler(Missing.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    Map<String,String> absent() {
        return Map.of("error","not_found");
    }

    @ExceptionHandler({IllegalArgumentException.class,org.springframework.http.converter.HttpMessageNotReadableException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String,String> invalid() {
        return Map.of("error","invalid_request");
    }

    @ExceptionHandler({org.springframework.web.servlet.resource.NoResourceFoundException.class,
            org.springframework.web.HttpRequestMethodNotSupportedException.class})
    @ResponseStatus(HttpStatus.NOT_FOUND)
    Map<String,String> unknown() {
        return absent();
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> fault() {
        log.error("request_failed");
        return ResponseEntity.internalServerError().body(Map.of("error","unavailable"));
    }
}
