package dev.outreach;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

import static dev.outreach.ExportReader.*;

@RestController
class Api {
    private static final Logger log = LoggerFactory.getLogger(Api.class);
    private final Ledger ledger;
    private final ExportReader reader;

    Api(Ledger ledger, ExportReader reader) {
        this.ledger = ledger;
        this.reader = reader;
    }

    @GetMapping("/")
    Map<String,Object> home() {
        return ledger.status("exports");
    }

    @PostMapping("/imports/{feed:members|claims}")
    Report ingest(@RequestAttribute String tenant, @PathVariable String feed, @RequestBody JsonNode body) {
        Report report = reader.ingest(tenant,body,feed.equals("members"));
        log.atInfo().addKeyValue("feed",feed).addKeyValue("inserted",report.inserted())
                .addKeyValue("rejected",report.rejected()).log("import_complete");
        return report;
    }

    @PostMapping("/lookup")
    JsonNode lookup(@RequestAttribute String tenant, @RequestBody JsonNode body) {
        return ledger.read(tenant,required(body,"member_id")).stream().findFirst()
                .orElseThrow(Missing::new).view();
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

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> fault() {
        log.error("request_failed");
        return ResponseEntity.internalServerError().body(Map.of("error","unavailable"));
    }
}
