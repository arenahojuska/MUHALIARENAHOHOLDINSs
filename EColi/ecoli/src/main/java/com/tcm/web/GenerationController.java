package com.tcm.web;

import com.tcm.gen.DesignExporter;
import com.tcm.gen.DocumentReader;
import com.tcm.gen.Generation;
import com.tcm.gen.GenerationService;
import com.tcm.model.Suite;
import com.tcm.model.TestCase;
import com.tcm.model.User;
import com.tcm.service.SuiteService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Test case generation: upload requirements (BRS as PDF or Word, Excel, screen pictures, API specs) and get a
 * business process flow, a traceability matrix and test case designs, which can be downloaded and saved to a
 * project as a suite. Every call works on the signed-in user's own generations.
 */
@RestController
@RequestMapping("/api/generations")
public class GenerationController {

    private final GenerationService generations;
    private final SuiteService suites;
    private final DesignExporter exporter = new DesignExporter();

    public GenerationController(GenerationService generations, SuiteService suites) {
        this.generations = generations;
        this.suites = suites;
    }

    /** A generation in a list (without the full results). */
    public record Summary(String id, String projectId, String name, String status, String stage, int progress, String error,
                          Instant createdAt, Instant finishedAt, String createdBy, int requirements, int steps,
                          int scenarios, int testCases, int questions, String suiteId) {
        static Summary of(Generation g) {
            return new Summary(g.id, g.projectId, g.name, g.status.name(), g.stage, g.progress, g.error, g.createdAt,
                    g.finishedAt, g.createdBy, g.requirements.size(), g.flow.size(), g.scenarios.size(), g.testCases.size(), g.questions.size(), g.suiteId);
        }
    }

    public record SaveRequest(String projectId, String name) {}

    public record PromptRequest(String prompt, String scenarioId) {}

    public record ExecutionRequest(String execution) {}

    @GetMapping
    public List<Summary> list(@RequestAttribute(AuthInterceptor.USER) User user, @RequestParam(required = false) String projectId) {
        return generations.list(user.getId(), projectId).stream().map(Summary::of).toList();
    }

    /** Which files the generator reads. */
    @GetMapping("/formats")
    public Map<String, List<String>> formats() {
        return Map.of("extensions", DocumentReader.ACCEPTED);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Generation start(@RequestAttribute(AuthInterceptor.USER) User user,
                            @RequestParam String projectId, @RequestParam String name,
                            @RequestParam(required = false) String notes,
                            @RequestParam(value = "files", required = false) List<MultipartFile> files,
                            @RequestParam(required = false) Boolean createProject,
                            @RequestParam(required = false) String projectMode,
                            @RequestParam(required = false) String targetProjectId,
                            @RequestParam(required = false) String projectName) throws IOException {
        suites.project(projectId, user.getId()).orElseThrow(() -> new NoSuchElementException("Project not found"));
        // Master list 1B: where the test cases go in Test management when it's done
        Generation.ProjectTarget target = new Generation.ProjectTarget();
        target.create = createProject == null || createProject;
        target.mode = projectMode == null || projectMode.isBlank() ? "new" : projectMode;
        target.projectId = targetProjectId;
        target.name = projectName;
        GenerationService.checkTarget(target);
        if (target.create && "existing".equals(target.mode)) {
            suites.project(target.projectId, user.getId()).orElseThrow(() -> new NoSuchElementException("The project to add the test cases to wasn't found."));
        }
        List<GenerationService.Upload> uploads = new ArrayList<>();
        long total = 0;
        for (MultipartFile f : files == null ? List.<MultipartFile>of() : files) {
            if (f.isEmpty()) continue;
            total += f.getSize();
            uploads.add(new GenerationService.Upload(f.getOriginalFilename(), f.getBytes()));
        }
        if (total > 25L * 1024 * 1024) throw new IllegalArgumentException("The files add up to more than 25 MB. Upload fewer or smaller files.");
        return generations.start(user.getId(), user.getName(), projectId, name, notes, uploads, target);
    }

    @GetMapping("/{id}")
    public Generation get(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return generations.owned(id, user.getId());
    }

    /** Live progress: small enough to ask for every two seconds. */
    @GetMapping("/{id}/progress")
    public com.tcm.gen.GenerationProgress progress(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return generations.progress(user.getId(), id);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return generations.delete(user.getId(), id) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    /** Runs it again from the same documents. */
    @PostMapping("/{id}/retry")
    public Generation retry(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return generations.retry(user.getId(), id);
    }

    /** Carries on a paused or stopped generation from where it got to. */
    @PostMapping("/{id}/continue")
    public Generation continueRun(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return generations.continueRun(user.getId(), id);
    }

    /** Stops a running generation after the step it's on; Continue generating carries on later. */
    @PostMapping("/{id}/pause")
    public Generation pause(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return generations.pause(user.getId(), id);
    }

    /** The user's own prompt for the finished test cases, e.g. "Add negative tests for the amount field". */
    @PostMapping("/{id}/prompt")
    public Generation prompt(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                             @RequestBody PromptRequest body) {
        return generations.refine(user.getId(), user.getName(), id, body == null ? null : body.prompt(), body == null ? null : body.scenarioId());
    }

    /** Marks a test case Manual or Automation. */
    @PutMapping("/{id}/cases/{number}/execution")
    public Generation.GenCase execution(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                        @PathVariable int number, @RequestBody ExecutionRequest body) {
        return generations.setExecution(user.getId(), id, number, body == null ? null : body.execution());
    }

    /**
     * Updated requirements as files and/or pasted text: finds what's new, changed or no longer applies and updates
     * the test cases to match.
     */
    @PostMapping(value = "/{id}/requirements", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Generation requirements(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                   @RequestParam(required = false) String text,
                                   @RequestParam(value = "files", required = false) List<MultipartFile> files) throws IOException {
        List<GenerationService.Upload> uploads = new ArrayList<>();
        long total = 0;
        for (MultipartFile f : files == null ? List.<MultipartFile>of() : files) {
            if (f.isEmpty()) continue;
            total += f.getSize();
            uploads.add(new GenerationService.Upload(f.getOriginalFilename(), f.getBytes()));
        }
        if (total > 25L * 1024 * 1024) throw new IllegalArgumentException("The files add up to more than 25 MB. Upload fewer or smaller files.");
        return generations.changeRequirements(user.getId(), user.getName(), id, text, uploads);
    }

    /** Puts back the test cases from before the last prompt. */
    @PostMapping("/{id}/undo")
    public Generation undo(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return generations.undo(user.getId(), id);
    }

    /**
     * Makes (or updates) the Test management project now: Try again after it failed, or "Create the project from
     * what's done so far" for a generation that stopped or failed (marked as partial). Body: the project choice, used
     * only when there's no project yet.
     */
    @PostMapping("/{id}/project")
    public Generation makeProject(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                  @RequestBody(required = false) Generation.ProjectTarget body) {
        if (body != null && "existing".equals(body.mode)) {
            suites.project(body.projectId, user.getId()).orElseThrow(() -> new NoSuchElementException("The project to add the test cases to wasn't found."));
        }
        return generations.makeProjectNow(user.getId(), id, body);
    }

    /** Saves the test cases to a project as a new suite (ready to run). */
    @PostMapping("/{id}/save")
    public Suite save(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                      @RequestBody(required = false) SaveRequest body) throws IOException {
        Generation g = generations.owned(id, user.getId());
        if (g.status != Generation.Status.DONE || g.testCases.isEmpty()) throw new IllegalArgumentException("There are no test cases to save yet.");
        String projectId = body != null && body.projectId() != null ? body.projectId() : g.projectId;
        suites.project(projectId, user.getId()).orElseThrow(() -> new NoSuchElementException("Project not found"));
        byte[] xlsx = exporter.testCasesXlsx(g, false);
        Suite suite = suites.importWorkbook(user.getId(), projectId, DesignExporter.testCasesName(g), xlsx, list -> {
            // The workbook's columns have no room for these, so they're added to the suite directly
            for (int i = 0; i < list.size() && i < g.testCases.size(); i++) {
                TestCase tc = list.get(i);
                Generation.GenCase gc = g.testCases.get(i);
                tc.setPreconditions(gc.preconditions);
                tc.setTestData(gc.testData);
                tc.setPriority(gc.priority);
                g.scenarios.stream().filter(s -> s.id.equals(gc.scenarioId)).findFirst()
                        .ifPresent(s -> tc.setScenario(s.id + " " + s.name));
                if (!gc.requirementIds.isEmpty()) tc.getOtherFields().put("Requirements", String.join(", ", gc.requirementIds));
                tc.getOtherFields().put("Category", gc.category);
                if (gc.notes != null) tc.getOtherFields().put("Notes", gc.notes);
                tc.getOtherFields().put("Execution Type", gc.execution == null ? "Manual" : gc.execution);
            }
        });
        String name = body != null && body.name() != null && !body.name().isBlank() ? body.name().trim() : g.name;
        suite = suites.rename(user.getId(), suite.getId(), name);
        generations.markSaved(user.getId(), id, suite.getId());
        return suite;
    }

    /** The flow diagram as drawn in the browser (PNG), so the Word document can include it. */
    @PostMapping(value = "/{id}/flow-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Boolean> flowImage(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                          @RequestParam("file") MultipartFile file) throws IOException {
        generations.saveFlowImage(user.getId(), id, file.getBytes());
        return Map.of("saved", true);
    }

    /** what: testcases (Excel), traceability (Excel), flow (Word), diagram (PNG) or all (zip). */
    @GetMapping("/{id}/download/{what}")
    public ResponseEntity<byte[]> download(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                           @PathVariable String what) throws IOException {
        Generation g = generations.owned(id, user.getId());
        if (g.status != Generation.Status.DONE) throw new IllegalArgumentException("It isn't finished yet.");
        byte[] png = generations.flowImage(user.getId(), id);
        String xlsx = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        return switch (what) {
            case "testcases" -> file(exporter.testCasesXlsx(g), DesignExporter.testCasesName(g), xlsx);
            case "traceability" -> file(exporter.traceabilityXlsx(g), DesignExporter.traceabilityName(g), xlsx);
            case "flow" -> file(exporter.flowDocx(g, png), DesignExporter.flowName(g),
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            case "diagram" -> {
                if (png == null) throw new IllegalArgumentException("Open the result once so the diagram is drawn, then download it.");
                yield file(png, g.name + " - Process Flow Diagram.png", "image/png");
            }
            case "all" -> file(exporter.zip(g, png), DesignExporter.zipName(g), "application/zip");
            default -> throw new NoSuchElementException("Unknown download");
        };
    }

    private static ResponseEntity<byte[]> file(byte[] bytes, String name, String type) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(type))
                .body(bytes);
    }
}
