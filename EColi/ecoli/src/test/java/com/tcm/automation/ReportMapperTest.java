package com.tcm.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.importer.ImportDraft;
import com.tcm.automation.importer.ImportDraft.Item;
import com.tcm.automation.importer.Report;
import com.tcm.automation.importer.ReportMapper;
import com.tcm.automation.importer.ReportParser;
import com.tcm.automation.model.ActionCatalog;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Part 2E: the fixed rules that turn report steps into StepCraft actions (no AI). */
class ReportMapperTest {

    private final ReportParser parser = new ReportParser(new ObjectMapper());
    private static final ReportMapper.Context CTX = new ReportMapper.Context(60_000, Set.of(), Set.of("sample-note.txt"), false);

    private Report read(String file) throws Exception {
        return parser.parse(file, Files.readAllBytes(Path.of("docs", "samples", file)));
    }

    private static List<Item> items(ImportDraft d) {
        List<Item> out = new ArrayList<>();
        d.steps.forEach(s -> out.addAll(s.items));
        return out;
    }

    private static Item step(ImportDraft d, int n) {
        return items(d).stream().filter(i -> i.reportStep != null && i.reportStep == n).findFirst().orElseThrow();
    }

    @Test
    void everyReportStepIsAccountedForExactlyOnce() throws Exception {
        Report r = read("TestFlow_Report_Steps_Sample.json");
        ImportDraft d = ReportMapper.map(r, CTX);
        List<Item> all = items(d);
        assertEquals(43, all.size());
        Set<Integer> seen = new HashSet<>();
        for (Item i : all) {
            assertTrue(seen.add(i.reportStep), "step " + i.reportStep + " appears once");
            assertTrue(Set.of(ImportDraft.ACTION, ImportDraft.SKIPPED, ImportDraft.REVIEW).contains(i.kind));
            if (!ImportDraft.ACTION.equals(i.kind)) assertNotNull(i.reason, "a reason for step " + i.reportStep);
            if (i.action != null) {
                assertNotNull(ActionCatalog.type(i.action.type), "a real StepCraft action: " + i.action.type);
                assertTrue(i.action.description.endsWith("(report step " + i.reportStep + ")"), i.action.description);
                assertEquals(60_000, i.action.waitMs);
                assertFalse(i.action.ownWait);
            }
        }
        assertEquals(43, seen.size());
        ImportDraft.Summary s = d.summary();
        assertEquals(43, s.reportSteps());
        assertEquals(43, s.actions() + s.skipped() + s.review());
        assertTrue(s.text().startsWith("43 report steps → "), s.text());
    }

    @Test
    void xpathsAndValuesAreCopiedExactly() throws Exception {
        Report r = read("TestFlow_Report_Steps_Sample.json");
        ImportDraft d = ReportMapper.map(r, CTX);
        for (Report.Step s : r.steps) {
            Item i = step(d, s.number);
            if (i.action == null || i.action.locator == null || s.xpath == null) continue;
            if (s.xpath.contains(" → ")) {
                assertEquals(s.xpath, i.action.locator.value + " → " + ((Map<?, ?>) i.action.fields.get("target")).get("value"));
            } else {
                assertEquals(s.xpath, i.action.locator.value, "step " + s.number);
                assertEquals("xpath", i.action.locator.type);
            }
        }
        assertEquals("arenaho@example.com", step(d, 3).action.fields.get("text"));
        assertEquals("Annual leave", step(d, 12).action.fields.get("values"));
        assertEquals("label", step(d, 12).action.fields.get("selectBy"));
    }

    @Test
    void eachReportActionMapsToTheRightStepCraftAction() throws Exception {
        ImportDraft d = ReportMapper.map(read("TestFlow_Report_Steps_Sample.json"), CTX);
        Map<Integer, String> expected = Map.ofEntries(
                Map.entry(1, "open_url"), Map.entry(2, "click"), Map.entry(3, "fill"), Map.entry(4, "press_key"), Map.entry(6, "set_checked"),
                Map.entry(8, "wait_url"), Map.entry(9, "hover"), Map.entry(12, "select_option"), Map.entry(13, "fill"), Map.entry(15, "check"),
                Map.entry(18, "clear"), Map.entry(20, "mouse_wheel"), Map.entry(22, "click"), Map.entry(23, "fill"), Map.entry(24, "right_click"),
                Map.entry(25, "open_new_tab"), Map.entry(26, "scroll_into_view"), Map.entry(27, "double_click"), Map.entry(28, "copy"),
                Map.entry(29, "switch_tab"), Map.entry(31, "fill"), Map.entry(32, "switch_frame"), Map.entry(34, "drag_drop"),
                Map.entry(35, "switch_main_frame"), Map.entry(36, "set_checked"), Map.entry(38, "accept_dialog"), Map.entry(41, "go_back"),
                Map.entry(42, "reload"), Map.entry(43, "press_key"));
        expected.forEach((n, type) -> assertEquals(type, step(d, n).action.type, "report step " + n));
        assertEquals("true", step(d, 6).action.fields.get("checked"));
        assertEquals("false", step(d, 36).action.fields.get("checked"));
        assertEquals(640, step(d, 20).action.fields.get("deltaY"));
        assertTrue(step(d, 22).action.description.contains("switch On"));
        assertEquals("https://leave.example.com/dashboard", step(d, 8).action.fields.get("url"));
        assertEquals("url", step(d, 29).action.fields.get("by"));
        assertEquals("locator", step(d, 32).action.fields.get("by"));
        assertEquals("//iframe[@title='E-signature']", step(d, 32).action.locator.value);
        assertEquals("Enter", step(d, 43).action.fields.get("key"));
        assertEquals("//input[@placeholder='Search requests']", step(d, 43).action.locator.value);
    }

    @Test
    void copyTextWithoutXpathReusesTheStepBefore() throws Exception {
        Item copy = step(ReportMapper.map(read("TestFlow_Report_Steps_Sample.json"), CTX), 28);
        assertEquals(ImportDraft.ACTION, copy.kind);
        assertEquals("//p[contains(.,'15 working days')]", copy.action.locator.value);
        assertTrue(copy.warning.contains("Locator taken from step 27"), copy.warning);
    }

    @Test
    void aNewTabAfterARightClickBecomesOpenNewTab() throws Exception {
        Item tab = step(ReportMapper.map(read("TestFlow_Report_Steps_Sample.json"), CTX), 25);
        assertEquals("open_new_tab", tab.action.type);
        assertEquals("https://leave.example.com/help/leave-policy", tab.action.fields.get("url"));
        assertTrue(tab.warning.contains("Recorded as a right-click → new tab; replayed as Open New Tab"), tab.warning);
    }

    @Test
    void aNewTabAfterANormalClickWaitsBeforeThatClick() throws Exception {
        String json = """
                {"format":"testflow-report-steps","version":1,"session":{"name":"Tabs","stepCount":3},
                 "pages":[{"id":"p1","title":"Home","url":"https://x.example.com/"},{"id":"p2","title":"Help","url":"https://x.example.com/help"}],
                 "steps":[
                  {"number":1,"pageId":"p1","actionType":"open","action":"Open URL","description":"Opened","value":"https://x.example.com/"},
                  {"number":2,"pageId":"p1","actionType":"click","action":"Click","description":"Clicked Help","xpath":"//a[.='Help']"},
                  {"number":3,"pageId":"p2","actionType":"tab","action":"New tab","description":"A new tab opened","value":"https://x.example.com/help"}]}""";
        ImportDraft d = ReportMapper.map(parser.parse("tabs.json", json.getBytes()), CTX);
        List<Item> first = d.steps.get(0).items;
        assertEquals(List.of(1, 3, 2), first.stream().map(i -> i.reportStep).toList(), "Wait for New Tab goes before the click that opens it");
        assertEquals("wait_new_tab", first.get(1).action.type);
        assertEquals(1, d.steps.size(), "the Help group has nothing left, so it isn't a step");
    }

    @Test
    void aDialogGoesBeforeTheActionThatOpensIt() throws Exception {
        ImportDraft d = ReportMapper.map(read("TestFlow_Report_Steps_Sample.json"), CTX);
        List<Integer> order = items(d).stream().map(i -> i.reportStep).toList();
        assertEquals(order.indexOf(37) - 1, order.indexOf(38));
        assertFalse(step(d, 38).action.fields.containsKey("promptText"));
    }

    @Test
    void aPromptAnswerIsTypedAndInfoRowsAreNotes() throws Exception {
        Report r = parser.parse("prompt-dialog.json", Files.readAllBytes(Path.of("src", "test", "resources", "import", "prompt-dialog.json")));
        ImportDraft d = ReportMapper.map(r, CTX);
        Item prompt = step(d, 3);
        assertEquals("accept_dialog", prompt.action.type);
        assertEquals("Thandi “TJ” Mokoena", prompt.action.fields.get("promptText"), "the text between the quotes after OK:");
        List<Integer> order = items(d).stream().map(i -> i.reportStep).toList();
        assertEquals(List.of(1, 3, 2, 4), order, "the dialog goes before the click that opens it");
        assertEquals(ImportDraft.SKIPPED, step(d, 4).kind);
    }

    @Test
    void anUploadThatIsntInTestFilesNeedsReview() throws Exception {
        Report r = read("TestFlow_Report_Steps_Sample.json");
        Item up = step(ReportMapper.map(r, CTX), 21);
        assertEquals(ImportDraft.REVIEW, up.kind);
        assertFalse(up.include);
        assertTrue(up.reason.contains("upload leave-approval.pdf to Test Files"), up.reason);
        assertEquals("test:leave-approval.pdf", up.action.fields.get("file"));

        Item ok = step(ReportMapper.map(r, new ReportMapper.Context(60_000, Set.of("leave-approval.pdf"), Set.of(), false)), 21);
        assertEquals(ImportDraft.ACTION, ok.kind);
        assertTrue(ok.include);
    }

    @Test
    void stepsFollowThePageGroupsOrAllGoInOne() throws Exception {
        Report r = read("TestFlow_Report_Steps_Sample.json");
        ImportDraft d = ReportMapper.map(r, CTX);
        assertEquals(List.of("Sign in", "Dashboard", "New leave request", "Leave policy (new tab)", "New leave request", "My requests"),
                d.steps.stream().map(s -> s.name).toList());
        ImportDraft one = ReportMapper.map(r, new ReportMapper.Context(60_000, Set.of(), Set.of(), true));
        assertEquals(1, one.steps.size());
        assertEquals("Leave request flow", one.steps.get(0).name);
        assertEquals(43, one.steps.get(0).items.size());
    }

    @Test
    void plainNamesWorkWithoutTheAi() throws Exception {
        ImportDraft d = ReportMapper.map(read("TestFlow_Report_Steps_Sample.json"), CTX);
        assertEquals("Element 1", step(d, 2).objectName);
        assertEquals("Element 1", step(d, 3).objectName, "the same XPath keeps its name");
        assertEquals("field_1", step(d, 3).column);
        assertEquals("arenaho@example.com", step(d, 3).columnValue);
        assertNull(step(d, 31).column, "a Paste isn't typed data");
    }

    @Test
    void thePdfGivesTheSameScriptAsTheJson() throws Exception {
        ImportDraft json = ReportMapper.map(read("TestFlow_Report_Steps_Sample.json"), CTX);
        ImportDraft pdf = ReportMapper.map(read("TestFlow_Report_Steps_Sample.pdf"), CTX);
        List<Item> a = items(json), b = items(pdf);
        assertEquals(a.size(), b.size());
        ObjectMapper m = new ObjectMapper();
        for (int i = 0; i < a.size(); i++) {
            Item x = a.get(i), y = b.get(i);
            assertEquals(x.reportStep, y.reportStep);
            assertEquals(x.kind, y.kind, "report step " + x.reportStep + ": " + y.reason);
            if (x.action == null) continue;
            assertEquals(x.action.type, y.action.type);
            assertEquals(m.valueToTree(x.action.locator), m.valueToTree(y.action.locator), "report step " + x.reportStep);
            assertEquals(m.valueToTree(x.action.fields), m.valueToTree(y.action.fields), "report step " + x.reportStep);
            assertEquals(x.action.description, y.action.description, "report step " + x.reportStep);
        }
        assertEquals(json.summary(), pdf.summary());
    }

    @Test
    void aValueThatDiffersFromThePdfTextNeedsReview() {
        Report r = parser.pdfText("""
                TestFlow Report Steps
                Lost characters
                Steps Pages visited
                1 1
                Browser Window
                Chrome 143 · Windows 11 1280 × 800
                Home
                https://x.example.com/
                1 Type Typed a time
                XPath
                //input[@name='at']
                Value
                1030
                101010
                Generated by TestFlow Report Steps · test
                """);
        Item it = step(ReportMapper.map(r, CTX), 1);
        assertEquals(ImportDraft.REVIEW, it.kind);
        assertTrue(it.reason.contains("the value differs from the report"), it.reason);
        assertFalse(it.include);
    }
}
