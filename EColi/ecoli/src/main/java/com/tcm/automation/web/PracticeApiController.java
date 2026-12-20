package com.tcm.automation.web;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * The practice site's server calls, with no sign-in. Too many days gets a 422, so tests can see a failed request;
 * the slow call answers after a few seconds, for the waits.
 */
@RestController
@RequestMapping("/practice/api")
public class PracticeApiController {

    public record LeaveRequest(Integer days) {}

    @PostMapping("/leave")
    public ResponseEntity<Map<String, String>> leave(@RequestBody LeaveRequest body) {
        if (body.days() == null || body.days() > 15) {
            return ResponseEntity.unprocessableEntity().body(Map.of("error", "Not enough leave"));
        }
        return ResponseEntity.ok(Map.of("status", "saved"));
    }

    /** Answers after ms milliseconds (at most 10 seconds). */
    @GetMapping("/slow")
    public ResponseEntity<Map<String, Object>> slow(@RequestParam(defaultValue = "3000") long ms) throws InterruptedException {
        Thread.sleep(Math.max(0, Math.min(ms, 10_000)));
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(Map.of("records", 42));
    }
}
