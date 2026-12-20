package com.tcm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tcm.excel.ExcelExporter;
import com.tcm.excel.SheetData;
import com.tcm.excel.TestCaseExtractor;
import com.tcm.model.Project;
import com.tcm.model.Status;
import com.tcm.model.Suite;
import com.tcm.service.SuiteService;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.*;

/** Projects that group test suites. Run with: mvn test */
class ProjectTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static TestCaseExtractor.Result tests(int n) {
        List<List<String>> rows = new java.util.ArrayList<>();
        rows.add(List.of("ID", "Title", "Expected Result"));
        for (int i = 1; i <= n; i++) rows.add(List.of("TC-" + i, "Test " + i, "Works"));
        return new TestCaseExtractor().extract(List.of(new SheetData("S", rows)));
    }

    @Test
    void suitesGoIntoProjects_andTheProjectReportCoversThemAll() throws Exception {
        Path dir = Files.createTempDirectory("testflow");
        SuiteService svc = new SuiteService(mapper, dir.toString(), "u1");
        Project mobile = svc.createProject("u1", "Mobile app");
        assertThrows(IllegalArgumentException.class, () -> svc.createProject("u1", "mobile APP"));
        assertThrows(IllegalArgumentException.class, () -> svc.createProject("u1", "  "));

        Suite a = svc.importParsed("u1", mobile.getId(), "Login.xlsx", tests(3));
        Suite b = svc.importParsed("u1", mobile.getId(), "Cart.xlsx", tests(2));
        Suite c = svc.createSuite("u1", mobile.getId(), "Checkout");
        Suite other = svc.importParsed("u1", "Other.xlsx", tests(4)); // no project given: "General"
        assertEquals(mobile.getId(), a.getProjectId());
        assertEquals(SuiteService.DEFAULT_PROJECT, svc.project(other.getProjectId(), "u1").get().getName());
        assertEquals(3, svc.suitesIn("u1", mobile.getId()).size());

        svc.markOutcome("u1", a.getId(), List.of(1, 2), Status.PASS, "A");
        svc.markOutcome("u1", b.getId(), List.of(1), Status.FAIL, "A");

        // Project report: totals across all three suites
        byte[] xlsx = new ExcelExporter().exportProject("Mobile app", svc.suitesIn("u1", mobile.getId()));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            XSSFSheet chart = wb.getSheet("Chart");
            assertEquals(1, chart.getDrawingPatriarch().getCharts().size());
            assertEquals(2, (int) chart.getRow(5).getCell(1).getNumericCellValue(), "2 passed in the project");
            assertEquals(1, (int) chart.getRow(6).getCell(1).getNumericCellValue(), "1 failed in the project");
            XSSFSheet by = wb.getSheet("By suite");
            assertEquals(4, by.getLastRowNum(), "header, 3 suites, then the whole-project row");
            assertEquals("Whole project", by.getRow(4).getCell(0).getStringCellValue());
            assertEquals(5, (int) by.getRow(4).getCell(1).getNumericCellValue());
            assertEquals(5, wb.getSheet("All test cases").getLastRowNum());
        }

        // Move a suite, rename the project
        svc.moveSuite("u1", other.getId(), mobile.getId());
        assertEquals(4, svc.suitesIn("u1", mobile.getId()).size());
        assertEquals("Mobile", svc.renameProject("u1", mobile.getId(), "Mobile").getName());

        // Another user can't see or use it
        assertTrue(svc.project(mobile.getId(), "u2").isEmpty());
        assertThrows(NoSuchElementException.class, () -> svc.importParsed("u2", mobile.getId(), "X.xlsx", tests(1)));
        assertThrows(NoSuchElementException.class, () -> svc.moveSuite("u2", a.getId(), mobile.getId()));
        assertThrows(NoSuchElementException.class, () -> svc.deleteProject("u2", mobile.getId()));
        assertTrue(svc.projects("u2").isEmpty());

        // Survives a restart
        SuiteService again = new SuiteService(mapper, dir.toString(), "u1");
        assertEquals(4, again.suitesIn("u1", mobile.getId()).size());

        // Deleting the project deletes its suites (and leaves other projects alone)
        Suite elsewhere = again.importParsed("u1", "Keep.xlsx", tests(1));
        assertEquals(4, again.deleteProject("u1", mobile.getId()));
        assertTrue(again.project(mobile.getId(), "u1").isEmpty());
        assertTrue(again.get(a.getId(), "u1").isEmpty());
        assertTrue(again.get(c.getId(), "u1").isEmpty());
        assertTrue(again.get(elsewhere.getId(), "u1").isPresent());
    }

    @Test
    void suitesFromBeforeProjects_goIntoAGeneralProjectPerUser() throws Exception {
        Path dir = Files.createTempDirectory("testflow");
        Files.writeString(dir.resolve("suites.json"),
                "[{\"id\":\"old1\",\"ownerId\":\"u1\",\"name\":\"Old A\",\"testCases\":[]}," +
                " {\"id\":\"old2\",\"ownerId\":\"u1\",\"name\":\"Old B\",\"testCases\":[]}," +
                " {\"id\":\"old3\",\"ownerId\":\"u2\",\"name\":\"Maria's\",\"testCases\":[]}]");
        SuiteService svc = new SuiteService(mapper, dir.toString(), "u1");
        assertEquals(1, svc.projects("u1").size());
        assertEquals("General", svc.projects("u1").get(0).getName());
        assertEquals(2, svc.suitesIn("u1", svc.projects("u1").get(0).getId()).size());
        assertEquals(1, svc.suitesIn("u2", svc.projects("u2").get(0).getId()).size());
        assertNotEquals(svc.projects("u1").get(0).getId(), svc.projects("u2").get(0).getId());
        // and it's saved, so a restart doesn't make another one
        SuiteService again = new SuiteService(mapper, dir.toString(), "u1");
        assertEquals(1, again.projects("u1").size());
    }
}
