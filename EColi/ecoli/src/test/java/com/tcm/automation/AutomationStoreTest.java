package com.tcm.automation;

import com.tcm.automation.service.LocalAutomationStore;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** StepCraft's file storage and settings. */
class AutomationStoreTest {

    @Test
    void savesReadsListsAndDeletes() throws Exception {
        Path dir = Files.createTempDirectory("sc");
        LocalAutomationStore store = new LocalAutomationStore(dir.toString());

        assertTrue(store.read("scripts/a.json").isEmpty());
        assertEquals(List.of(), store.list("scripts"));

        store.save("scripts/b.json", "two".getBytes());
        store.save("scripts/a.json", "one".getBytes());
        store.save("scripts/a.json", "changed".getBytes());
        store.save("runs/r1/shot.png", new byte[]{1, 2});

        assertEquals("changed", new String(store.read("scripts/a.json").orElseThrow()));
        assertEquals(List.of("scripts/a.json", "scripts/b.json"), store.list("scripts"));
        assertTrue(Files.exists(dir.resolve("automation/scripts/a.json")), "it lives in data/automation");
        try (Stream<Path> files = Files.walk(dir)) {
            assertTrue(files.noneMatch(p -> p.toString().endsWith(".tmp")), "no temp files are left behind");
        }

        assertTrue(store.delete("scripts/a.json"));
        assertFalse(store.delete("scripts/a.json"));
        store.deleteFolder("runs/r1");
        assertTrue(store.read("runs/r1/shot.png").isEmpty());
        store.deleteFolder("runs/none"); // nothing to delete is fine
    }

    @Test
    void savingWorksWhileTheFileIsBeingReadAllTheTime() throws Exception {
        LocalAutomationStore store = new LocalAutomationStore(Files.createTempDirectory("sc").toString());
        store.save("runs/r.json", "0".getBytes());
        java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean();
        Thread reader = new Thread(() -> {
            while (!done.get()) assertTrue(store.read("runs/r.json").isPresent());
        });
        reader.start();
        for (int i = 1; i <= 300; i++) store.save("runs/r.json", String.valueOf(i).getBytes());
        done.set(true);
        reader.join();
        assertEquals("300", new String(store.read("runs/r.json").orElseThrow()));
    }

    @Test
    void keysCantLeaveTheAutomationFolder() throws Exception {
        LocalAutomationStore store = new LocalAutomationStore(Files.createTempDirectory("sc").toString());
        for (String bad : List.of("../secret.txt", "scripts/../../secret.txt", "", " ")) {
            assertThrows(IllegalArgumentException.class, () -> store.save(bad, new byte[0]), bad);
            assertThrows(IllegalArgumentException.class, () -> store.read(bad), bad);
        }
        assertThrows(IllegalArgumentException.class, () -> store.deleteFolder("."));
    }

    @Test
    void settingsKeepToTheirLimits_andFindThePracticeSite() {
        AutomationSettings s = new AutomationSettings(0, 999_999, "", true, 0, 8080);
        assertEquals(1, s.maxParallelRuns());
        assertEquals(AutomationSettings.MAX_WAIT_MS, s.baseWaitMs());
        assertEquals(1, s.keepRuns());
        assertEquals("http://localhost:8080", s.practiceOrigin(), "empty means this app's own address");
        assertEquals("http://qa.local:9000", new AutomationSettings(1, 30000, "http://qa.local:9000/practice/", true, 50, 8080).practiceOrigin());
    }
}
