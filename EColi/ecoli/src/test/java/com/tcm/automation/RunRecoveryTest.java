package com.tcm.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tcm.automation.model.AutomationRun;
import com.tcm.automation.model.AutomationRun.ActionResult;
import com.tcm.automation.model.AutomationRun.ActionStatus;
import com.tcm.automation.model.AutomationRun.Status;
import com.tcm.automation.runner.Browsers;
import com.tcm.automation.service.*;
import com.tcm.service.SuiteService;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Runs that were going when the app stopped never stay stuck. No browser needed. */
class RunRecoveryTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static ActionResult result(ActionStatus s) {
        ActionResult r = new ActionResult();
        r.status = s;
        return r;
    }

    @Test
    void anythingUnfinishedAtStartupIsMarkedFailed() throws Exception {
        Path dir = Files.createTempDirectory("sc");
        LocalAutomationStore store = new LocalAutomationStore(dir.toString());
        for (Status status : List.of(Status.QUEUED, Status.RUNNING, Status.PASSED)) {
            AutomationRun r = new AutomationRun();
            r.id = "r" + status;
            r.ownerId = "u1";
            r.scriptId = "s1";
            r.queuedAt = Instant.now();
            r.status = status;
            r.results.add(result(ActionStatus.PASSED));
            r.results.add(result(status == Status.PASSED ? ActionStatus.PASSED : ActionStatus.RUNNING));
            r.results.add(result(status == Status.PASSED ? ActionStatus.PASSED : ActionStatus.WAITING));
            store.save("runs/" + r.id + ".json", mapper.writeValueAsBytes(r));
        }
        AutomationSettings settings = new AutomationSettings(1, 30000, "", true, 50, 8080);
        SuiteService suites = new SuiteService(mapper, dir.toString(), "u1");
        ScriptValidator validator = new ScriptValidator(new PracticeFiles());
        com.tcm.automation.service.ObjectBankStore bank = new com.tcm.automation.service.ObjectBankStore(mapper, store);
        ScriptService scripts = new ScriptService(mapper, store, settings, suites, validator, bank);
        RunService runs = new RunService(mapper, store, settings, scripts, validator, new PracticeFiles(), new Browsers(), bank,
                new com.tcm.automation.service.TestFiles(store, scripts, mapper));

        for (String id : List.of("rQUEUED", "rRUNNING")) {
            AutomationRun r = runs.owned(id, "u1");
            assertEquals(Status.FAILED, r.status);
            assertEquals("The runner stopped unexpectedly", r.error);
            assertEquals(List.of(ActionStatus.PASSED, ActionStatus.FAILED, ActionStatus.SKIPPED), r.results.stream().map(x -> x.status).toList());
            AutomationRun saved = mapper.readValue(store.read("runs/" + id + ".json").orElseThrow(), AutomationRun.class);
            assertEquals(Status.FAILED, saved.status, "and it's saved that way");
        }
        assertEquals(Status.PASSED, runs.owned("rPASSED", "u1").status, "finished runs are left alone");
    }
}
