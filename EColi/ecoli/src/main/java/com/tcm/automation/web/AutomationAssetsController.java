package com.tcm.automation.web;

import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.runner.LocatorTester;
import com.tcm.automation.service.ObjectBankService;
import com.tcm.automation.service.TestFiles;
import com.tcm.automation.service.ValidationException;
import com.tcm.model.User;
import com.tcm.web.AuthInterceptor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/** A project's Object Bank and a script's Test Files. Every address checks who owns the project or script. */
@RestController
@RequestMapping("/api/automation")
public class AutomationAssetsController {

    private final ObjectBankService bank;
    private final TestFiles files;
    private final LocatorTester locatorTester;
    private final com.tcm.service.SuiteService suites;

    public AutomationAssetsController(ObjectBankService bank, TestFiles files, LocatorTester locatorTester, com.tcm.service.SuiteService suites) {
        this.bank = bank;
        this.files = files;
        this.locatorTester = locatorTester;
        this.suites = suites;
    }

    // ------------------------------------------------------------------ Object Bank

    @GetMapping("/projects/{projectId}/object-bank")
    public List<ObjectBankService.View> items(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String projectId) {
        return bank.list(user.getId(), projectId);
    }

    @PostMapping("/projects/{projectId}/object-bank")
    public ObjectBankService.View create(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String projectId, @RequestBody ObjectBankService.Change body) {
        return bank.create(user.getId(), user.getName(), projectId, body);
    }

    @PutMapping("/projects/{projectId}/object-bank/{id}")
    public ObjectBankService.View update(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String projectId, @PathVariable String id,
                                         @RequestBody ObjectBankService.Change body) {
        return bank.update(user.getId(), user.getName(), projectId, id, body);
    }

    @DeleteMapping("/projects/{projectId}/object-bank/{id}")
    public ResponseEntity<Void> delete(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String projectId, @PathVariable String id) {
        bank.delete(user.getId(), projectId, id);
        return ResponseEntity.noContent().build();
    }

    public record PageTest(String url, AutomationScript.Locator locator) {}

    /** Test locator for an item: opens the page and counts the matches. */
    @PostMapping("/projects/{projectId}/object-bank/test")
    public LocatorTester.Result test(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String projectId, @RequestBody PageTest body) {
        suites.project(projectId, user.getId()).orElseThrow(() -> new NoSuchElementException("Project not found"));
        return locatorTester.testOnPage(body.url(), body.locator());
    }

    // ------------------------------------------------------------------ Test Files

    @GetMapping("/scripts/{id}/files")
    public Map<String, Object> list(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("files", files.list(user.getId(), id));
        out.put("maxBytes", TestFiles.MAX_BYTES);
        return out;
    }

    @PostMapping("/scripts/{id}/files")
    public TestFiles.Info upload(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @RequestParam("file") MultipartFile file,
                                 @RequestParam(value = "replace", defaultValue = "false") boolean replace) throws IOException {
        if (file.getSize() > TestFiles.MAX_BYTES) {
            throw new ValidationException(file.getOriginalFilename() + " is " + String.format(java.util.Locale.ROOT, "%.1f MB", file.getSize() / 1048576.0)
                    + ". Test files can be 20 MB at most.");
        }
        return files.upload(user.getId(), user.getName(), id, file.getOriginalFilename(), file.getBytes(), replace);
    }

    @DeleteMapping("/scripts/{id}/files/{name}")
    public ResponseEntity<Void> deleteFile(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String name) {
        files.delete(user.getId(), id, name);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/scripts/{id}/files/{name}")
    public ResponseEntity<byte[]> download(@RequestAttribute(AuthInterceptor.USER) User user, @PathVariable String id, @PathVariable String name) {
        byte[] b = files.read(user.getId(), id, name).orElseThrow(() -> new NoSuchElementException("Test file not found"));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .body(b);
    }

    @ExceptionHandler(ValidationException.class)
    public ResponseEntity<Map<String, Object>> invalid(ValidationException e) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error", e.getMessage());
        out.put("problems", e.problems());
        return ResponseEntity.badRequest().body(out);
    }
}
