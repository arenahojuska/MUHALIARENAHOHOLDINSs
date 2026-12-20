package com.tcm.web;

import com.tcm.excel.ExcelExporter;
import com.tcm.model.Status;
import com.tcm.model.Suite;
import com.tcm.model.TestCase;
import com.tcm.model.User;
import com.tcm.service.SuiteService;
import com.tcm.word.WordExporter;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;

/** REST API used by the front end (frontend/src). Every call works on the signed-in user's own suites. */
@RestController
@RequestMapping("/api/suites")
public class SuiteController {

    private final SuiteService service;

    public SuiteController(SuiteService service) {
        this.service = service;
    }

    /** Short version of a suite for the suite picker. */
    public record SuiteSummary(String id, String projectId, String name, String fileName, Instant uploadedAt, String layout,
                               int total, Map<Status, Integer> counts) {
        static SuiteSummary of(Suite s) {
            return new SuiteSummary(s.getId(), s.getProjectId(), s.getName(), s.getFileName(), s.getUploadedAt(), s.getLayout(),
                    s.getTestCases().size(), s.counts());
        }
    }

    /** Body for updating one test case; any field left out is not changed. "Tested by" is the signed-in user. */
    public record ResultUpdate(Status status, String actualResult, String comment, List<SuiteService.StepResult> steps) {}

    /** Body for setting one outcome on several test cases. */
    public record BulkOutcome(List<Integer> numbers, Status status) {}

    /** Body for renaming a suite and/or moving it to another project; leave a field out to keep it. */
    public record Rename(String name, String projectId) {}

    /** Body for deleting several suites at once. */
    public record DeleteMany(List<String> ids) {}

    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    @GetMapping
    public List<SuiteSummary> list(@RequestAttribute(AuthInterceptor.USER) User user) {
        return service.all(user.getId()).stream().map(SuiteSummary::of).toList();
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Suite upload(@RequestAttribute(AuthInterceptor.USER) User user, @RequestParam("file") MultipartFile file,
                        @RequestParam(required = false) String projectId) throws IOException {
        String name = file.getOriginalFilename() == null ? "upload.xlsx" : file.getOriginalFilename();
        String lower = name.toLowerCase(Locale.ROOT);
        if (!(lower.endsWith(".xlsx") || lower.endsWith(".xlsm") || lower.endsWith(".xls") || lower.endsWith(".html") || lower.endsWith(".htm"))) {
            throw new IllegalArgumentException("Upload an Excel file (.xlsx or .xls) or an HTML report (.html). \"" + name + "\" isn't one.");
        }
        if (file.isEmpty()) throw new IllegalArgumentException("\"" + name + "\" is empty.");
        try (InputStream in = file.getInputStream()) {
            return service.importExcel(user.getId(), projectId, name, in);
        }
    }

    @GetMapping("/{id}")
    public Suite get(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return service.get(id, user.getId()).orElseThrow(() -> new NoSuchElementException("Suite not found"));
    }

    @PatchMapping("/{id}")
    public SuiteSummary rename(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody Rename body) {
        if (body.projectId() != null) service.moveSuite(user.getId(), id, body.projectId());
        return SuiteSummary.of(body.name() != null ? service.rename(user.getId(), id, body.name())
                : service.get(id, user.getId()).orElseThrow(() -> new NoSuchElementException("Suite not found")));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return service.delete(user.getId(), id) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    /** Deletes several suites (and their stored Excel copies) at once. Returns how many were deleted. */
    @PostMapping("/delete")
    public Map<String, Integer> deleteMany(@RequestAttribute(AuthInterceptor.USER) User user, @RequestBody DeleteMany body) {
        if (body.ids() == null || body.ids().isEmpty()) throw new IllegalArgumentException("Choose at least one suite to delete.");
        return Map.of("deleted", service.deleteMany(user.getId(), body.ids()));
    }

    @PutMapping("/{id}/testcases/{number}")
    public TestCase updateResult(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable int number,
                                 @RequestBody ResultUpdate body) {
        return service.updateResult(user.getId(), id, number, body.status(), body.actualResult(), body.comment(),
                user.getName(), body.steps());
    }

    public record NewSuite(String name, String projectId) {}

    /** Body for a new or changed test case: its text, the sheet a new one belongs with, and the requirements it covers (left out = unchanged). */
    public record NewCase(String externalId, String title, String scenario, String priority, String preconditions,
                          String testData, String expectedResult, List<SuiteService.StepEdit> steps, String sheet, List<String> requirements) {
        SuiteService.CaseEdit edit() {
            return new SuiteService.CaseEdit(externalId, title, scenario, priority, preconditions, testData, expectedResult, steps);
        }
    }

    /** An empty suite, to write test cases in the app instead of uploading Excel. */
    @PostMapping("/create")
    public Suite create(@RequestAttribute(AuthInterceptor.USER) User user, @RequestBody NewSuite body) {
        return service.createSuite(user.getId(), body.projectId(), body.name());
    }

    /** Adds a new test case at the end of the suite. Returns it (with its number). */
    @PostMapping("/{id}/testcases")
    public TestCase addCase(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody NewCase body) {
        SuiteService.checkRequirementIds(body.requirements()); // before anything is saved
        TestCase added = service.addCase(user.getId(), id, body.edit(), body.sheet(), user.getName());
        return service.linkRequirements(user.getId(), id, added.getNumber(), body.requirements());
    }

    /** Deletes a test case; the ones after it move up a number. Returns the updated suite. */
    @DeleteMapping("/{id}/testcases/{number}")
    public Suite deleteCase(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable int number) {
        return service.deleteCase(user.getId(), id, number);
    }

    /** Changes a test case's text and steps (title, ID, preconditions, steps, ...). Returns the updated test case. */
    @PutMapping("/{id}/testcases/{number}/details")
    public TestCase editCase(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable int number,
                             @RequestBody NewCase body) {
        SuiteService.checkRequirementIds(body.requirements());
        service.editCase(user.getId(), id, number, body.edit(), user.getName());
        return service.linkRequirements(user.getId(), id, number, body.requirements());
    }

    /**
     * Adds a screenshot (multipart field "file") to a step. step is the 1-based step number;
     * leave it out to add the screenshot to the test case as a whole. Returns the updated test case.
     */
    @PostMapping(value = "/{id}/testcases/{number}/screenshots", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public TestCase addScreenshot(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                  @PathVariable int number, @RequestParam(required = false) Integer step,
                                  @RequestParam("file") MultipartFile file) throws IOException {
        return service.addScreenshot(user.getId(), id, number, step == null ? null : step - 1, file.getBytes(), user.getName());
    }

    /** The screenshot image itself. */
    @GetMapping("/{id}/screenshots/{shotId}")
    public ResponseEntity<byte[]> screenshot(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                             @PathVariable String shotId) throws IOException {
        SuiteService.ScreenshotFile f = service.screenshot(user.getId(), id, shotId)
                .orElseThrow(() -> new NoSuchElementException("Screenshot not found"));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(f.meta().contentType()))
                // A screenshot never changes (a new one gets a new id), so the browser can keep it.
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=31536000, immutable")
                .header("X-Content-Type-Options", "nosniff")
                .body(java.nio.file.Files.readAllBytes(f.path()));
    }

    @DeleteMapping("/{id}/testcases/{number}/screenshots/{shotId}")
    public TestCase deleteScreenshot(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                     @PathVariable int number, @PathVariable String shotId) {
        return service.deleteScreenshot(user.getId(), id, number, shotId);
    }

    @PostMapping("/{id}/outcome")
    public List<TestCase> markOutcome(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody BulkOutcome body) {
        return service.markOutcome(user.getId(), id, body.numbers(), body.status(), user.getName());
    }

    @PostMapping("/{id}/reset")
    public Suite reset(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return service.resetResults(user.getId(), id);
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) throws IOException {
        Suite suite = service.get(id, user.getId()).orElseThrow(() -> new NoSuchElementException("Suite not found"));
        byte[] bytes = new ExcelExporter().export(suite, service.original(id, user.getId()));
        String fileName = suite.getName().replaceAll("[\\\\/:*?\"<>|]", "_") + " - Results.xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }

    /** Word test evidence document for one test case. */
    @GetMapping("/{id}/testcases/{number}/word")
    public ResponseEntity<byte[]> word(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable int number) throws IOException {
        Suite suite = service.get(id, user.getId()).orElseThrow(() -> new NoSuchElementException("Suite not found"));
        TestCase tc = suite.getTestCases().stream().filter(t -> t.getNumber() == number).findFirst()
                .orElseThrow(() -> new NoSuchElementException("Test case " + number + " not found"));
        return download(new WordExporter(s -> service.screenshotBytes(id, s)).document(suite, tc), WordExporter.fileName(tc), DOCX);
    }

    /**
     * A zip of Word test evidence documents. numbers is a comma-separated list such as "1,4,7";
     * leave it out to get every test case in the suite.
     */
    @GetMapping("/{id}/word-zip")
    public ResponseEntity<byte[]> wordZip(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                          @RequestParam(required = false) String numbers) throws IOException {
        Suite suite = service.get(id, user.getId()).orElseThrow(() -> new NoSuchElementException("Suite not found"));
        List<TestCase> picked = new ArrayList<>();
        if (numbers == null || numbers.isBlank()) {
            picked.addAll(suite.getTestCases());
        } else {
            for (String part : numbers.split(",")) {
                if (part.isBlank()) continue;
                int n;
                try {
                    n = Integer.parseInt(part.trim());
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("\"" + part.trim() + "\" isn't a test case number.");
                }
                suite.getTestCases().stream().filter(t -> t.getNumber() == n).findFirst().ifPresent(picked::add);
            }
        }
        if (picked.isEmpty()) throw new IllegalArgumentException("Choose at least one test case.");
        return download(new WordExporter(s -> service.screenshotBytes(id, s)).zip(suite, picked), WordExporter.zipName(suite), "application/zip");
    }

    private static ResponseEntity<byte[]> download(byte[] bytes, String fileName, String type) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(type))
                .body(bytes);
    }
}
