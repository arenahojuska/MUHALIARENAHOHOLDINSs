package com.tcm.automation.web;

import com.tcm.automation.importer.ImportDraft;
import com.tcm.automation.importer.ReportImportService;
import com.tcm.automation.importer.ReportParser;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.runner.LocatorTester;
import com.tcm.automation.service.ValidationException;
import com.tcm.model.User;
import com.tcm.web.AuthInterceptor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Part 2E: import from a TestFlow Report Steps report. Every address checks the signed-in user owns the project, script and import. */
@RestController
@RequestMapping("/api/automation")
public class ReportImportController {

    private final ReportImportService imports;

    public ReportImportController(ReportImportService imports) {
        this.imports = imports;
    }

    /** What the upload screen accepts. */
    @GetMapping("/import/formats")
    public Map<String, Object> formats() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("formats", List.of(".pdf", ".json", ".html"));
        out.put("maxBytes", ReportParser.MAX_BYTES);
        out.put("maxPages", ReportParser.MAX_PAGES);
        return out;
    }

    /** Uploads a report and starts reading it. scriptId: add the steps to the end of that script; empty: a new script. */
    @PostMapping("/projects/{projectId}/imports")
    public ReportImportService.View start(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String projectId,
                                          @RequestParam("file") MultipartFile file,
                                          @RequestParam(value = "scriptId", required = false) String scriptId,
                                          @RequestParam(value = "oneStep", defaultValue = "false") boolean oneStep,
                                          @RequestParam(value = "requestData", defaultValue = "false") boolean requestData,
                                          @RequestParam(value = "objectBank", defaultValue = "false") boolean objectBank,
                                          @RequestParam(value = "suggestChecks", defaultValue = "false") boolean suggestChecks) throws IOException {
        if (file.getSize() > ReportParser.MAX_BYTES) {
            throw new ValidationException(String.format(java.util.Locale.ROOT, "%s is %.1f MB. Reports can be 20 MB at most.",
                    file.getOriginalFilename(), file.getSize() / 1048576.0));
        }
        return imports.start(user.getId(), projectId, scriptId, file.getOriginalFilename(), file.getBytes(),
                new ReportImportService.Options(oneStep, requestData, objectBank, suggestChecks));
    }

    @GetMapping("/imports/{id}")
    public ReportImportService.View get(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return imports.get(user.getId(), id);
    }

    /** Create script: saves what the review screen kept. */
    @PostMapping("/imports/{id}/create")
    public ReportImportService.Created create(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody ImportDraft draft) {
        return imports.create(user.getId(), user.getName(), id, draft);
    }

    /** Cancel: nothing is saved. */
    @DeleteMapping("/imports/{id}")
    public ResponseEntity<Void> cancel(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        imports.cancel(user.getId(), id);
        return ResponseEntity.noContent().build();
    }

    public record LocatorTest(AutomationScript.Step step, int actionIndex, String field) {}

    @PostMapping("/imports/{id}/test-locator")
    public LocatorTester.Result testLocator(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody LocatorTest body) {
        return imports.testLocator(user.getId(), id, body.step(), body.actionIndex(), body.field() == null || body.field().isBlank() ? null : body.field());
    }

    @ExceptionHandler(ValidationException.class)
    public ResponseEntity<Map<String, Object>> invalid(ValidationException e) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error", e.getMessage());
        out.put("problems", e.problems());
        return ResponseEntity.badRequest().body(out);
    }
}
