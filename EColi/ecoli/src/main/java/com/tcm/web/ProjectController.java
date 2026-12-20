package com.tcm.web;

import com.tcm.excel.ExcelExporter;
import com.tcm.model.Project;
import com.tcm.model.Status;
import com.tcm.model.Suite;
import com.tcm.model.User;
import com.tcm.service.SuiteService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/** Projects: each groups test suites, and its overview and chart cover all of them. Only the signed-in user's own. */
@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final SuiteService service;
    private final com.tcm.gen.GenerationService generations;
    private final com.tcm.automation.service.ScriptService automation;
    private final com.tcm.gen.ProjectDesignService designs;

    public ProjectController(SuiteService service, com.tcm.gen.GenerationService generations,
                             com.tcm.automation.service.ScriptService automation, com.tcm.gen.ProjectDesignService designs) {
        this.service = service;
        this.generations = generations;
        this.automation = automation;
        this.designs = designs;
    }

    // ---- master list 1B: what Test case generation produced for this project (the project tabs come in R4)

    /** The latest version of the requirements, flow, scenarios and matrix, and the list of versions. 404 when the project wasn't generated. */
    @GetMapping("/{id}/design")
    public ResponseEntity<Map<String, Object>> design(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return designs.design(user.getId(), id).map(d -> {
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            out.put("latest", d.latest());
            out.put("versions", d.versions.stream().map(v -> Map.of("number", v.number, "at", v.at, "partial", v.partial,
                    "changes", v.changes == null ? "" : v.changes, "generationName", v.generationName == null ? "" : v.generationName)).toList());
            return ResponseEntity.ok(out);
        }).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/design/versions/{number}")
    public com.tcm.gen.ProjectDesign.Version designVersion(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                                           @PathVariable int number) {
        return designs.version(user.getId(), id, number);
    }

    /** Requirements × test cases from the project's test cases now, with each test case's latest run status. */
    @GetMapping("/{id}/design/matrix")
    public com.tcm.gen.ProjectDesignService.Matrix matrix(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        return designs.matrix(user.getId(), id);
    }

    /** The matrix as it is now, as Excel (xlsx) or PDF (pdf). */
    @GetMapping("/{id}/design/matrix/{format:xlsx|pdf}")
    public ResponseEntity<byte[]> matrixFile(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                             @PathVariable String format) throws IOException {
        Project p = service.project(id, user.getId()).orElseThrow(() -> new NoSuchElementException("Project not found"));
        com.tcm.gen.ProjectDesignService.Matrix m = designs.matrix(user.getId(), id);
        if (m.rows().isEmpty()) throw new IllegalArgumentException("This project has no requirements yet.");
        boolean pdf = "pdf".equals(format);
        return file(pdf ? new com.tcm.gen.DesignPdf().matrix(p.getName(), m) : new com.tcm.gen.DesignExporter().projectMatrixXlsx(p.getName(), m),
                p.getName() + " - Traceability matrix." + format,
                pdf ? "application/pdf" : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    }

    /** The flow diagram as PDF. The browser draws the diagram, so it sends the picture (PNG). */
    @PostMapping(value = "/{id}/design/flow.pdf", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<byte[]> flowPdf(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                          @RequestParam("file") org.springframework.web.multipart.MultipartFile picture) throws IOException {
        Project p = service.project(id, user.getId()).orElseThrow(() -> new NoSuchElementException("Project not found"));
        if (picture.isEmpty() || picture.getSize() > 10L * 1024 * 1024) throw new IllegalArgumentException("Send the diagram as a PNG picture of up to 10 MB.");
        return file(new com.tcm.gen.DesignPdf().picture("Business process flow – " + p.getName(), picture.getBytes()),
                p.getName() + " - Business process flow.pdf", "application/pdf");
    }

    private static ResponseEntity<byte[]> file(byte[] bytes, String name, String type) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(name.replaceAll("[\\\\/:*?\"<>|]", "_"), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(type))
                .body(bytes);
    }

    /** A source document the project was generated from. */
    @GetMapping("/{id}/design/versions/{number}/sources/{name}")
    public ResponseEntity<byte[]> designSource(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id,
                                               @PathVariable int number, @PathVariable String name) throws java.io.IOException {
        java.nio.file.Path p = designs.source(user.getId(), id, number, name);
        return ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, org.springframework.http.ContentDisposition.attachment()
                        .filename(name, java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM)
                .body(java.nio.file.Files.readAllBytes(p));
    }

    /** A project with its totals across all its suites. */
    public record ProjectSummary(String id, String name, Instant createdAt, int suites, int total, Map<Status, Integer> counts) {}

    public record NameBody(String name) {}

    private ProjectSummary summary(User user, Project p) {
        List<Suite> suites = service.suitesIn(user.getId(), p.getId());
        Map<Status, Integer> counts = new EnumMap<>(Status.class);
        for (Status s : Status.values()) counts.put(s, 0);
        int total = 0;
        for (Suite s : suites) {
            total += s.getTestCases().size();
            s.counts().forEach((k, v) -> counts.merge(k, v, Integer::sum));
        }
        return new ProjectSummary(p.getId(), p.getName(), p.getCreatedAt(), suites.size(), total, counts);
    }

    @GetMapping
    public List<ProjectSummary> list(@RequestAttribute(AuthInterceptor.USER) User user) {
        return service.projects(user.getId()).stream().map(p -> summary(user, p)).toList();
    }

    @PostMapping
    public ProjectSummary create(@RequestAttribute(AuthInterceptor.USER) User user, @RequestBody NameBody body) {
        return summary(user, service.createProject(user.getId(), body.name()));
    }

    @PatchMapping("/{id}")
    public ProjectSummary rename(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestBody NameBody body) {
        return summary(user, service.renameProject(user.getId(), id, body.name()));
    }

    /** Deletes the project and all its suites. Returns how many suites were deleted. */
    @DeleteMapping("/{id}")
    public Map<String, Integer> delete(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        service.project(id, user.getId()).orElseThrow(() -> new NoSuchElementException("Project not found"));
        automation.deleteProject(user.getId(), id); // its automation scripts and their runs go too (first: a run may need stopping)
        int n = service.deleteProject(user.getId(), id);
        generations.deleteProject(user.getId(), id); // its generated test designs go too
        designs.deleteProject(user.getId(), id); // and the requirements, flow and matrix copied into it
        return Map.of("deletedSuites", n);
    }

    /** Project report: the chart and totals for the whole project, a row per suite, and every test case. */
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) throws IOException {
        Project p = service.project(id, user.getId()).orElseThrow(() -> new NoSuchElementException("Project not found"));
        byte[] bytes = new ExcelExporter().exportProject(p.getName(), service.suitesIn(user.getId(), id));
        String fileName = p.getName().replaceAll("[\\\\/:*?\"<>|]", "_") + " - Project report.xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }
}
