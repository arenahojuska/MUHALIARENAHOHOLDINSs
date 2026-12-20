package com.tcm.automation.importer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tcm.automation.importer.ImportDraft.DraftStep;
import com.tcm.automation.importer.ImportDraft.Item;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.model.ObjectBankItem;
import com.tcm.automation.runner.LocatorTester;
import com.tcm.automation.service.ObjectBankService;
import com.tcm.automation.service.ObjectBankStore;
import com.tcm.automation.service.PracticeFiles;
import com.tcm.automation.service.ScriptService;
import com.tcm.automation.service.TestFiles;
import com.tcm.automation.service.ValidationException;
import com.tcm.gen.AiClient;
import com.tcm.gen.AiSettings;
import com.tcm.gen.GroqClient;
import com.tcm.service.SuiteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Part 2E: import a script from a TestFlow Report Steps report. The code reads the report and maps every step
 * (ReportParser, ReportMapper); the AI (the same one Test case generation uses) only suggests names and checks. If the
 * AI is unavailable the import carries on with plain names. Nothing is saved until the tester clicks Create script.
 */
@Service
public class ReportImportService {

    private static final Logger log = LoggerFactory.getLogger(ReportImportService.class);

    public static final String AI_UNAVAILABLE = "Egoli was unavailable – names are simple and no checks were suggested. You can still create the script.";
    private static final Duration KEEP = Duration.ofHours(3);
    private static final int GROUP_BATCH_STEPS = 60;
    private static final Pattern COLUMN = Pattern.compile("[A-Za-z0-9_]+");
    private static final Set<String> CHECK_TYPES = Set.of("url_equals", "title_equals", "is_visible", "text_contains");

    /** The choices on the upload screen. */
    public record Options(boolean oneStep, boolean requestData, boolean objectBank, boolean suggestChecks) {}

    /** One import, from upload to Create script. Kept in memory only: Cancel (or a restart) leaves nothing behind. */
    public static class Job {
        public String id;
        String ownerId;
        public String projectId;
        /** Set when the steps go at the end of this script; null for a new script. */
        public String scriptId;
        public String fileName;
        byte[] bytes;
        public Options options;
        /** RUNNING, READY or FAILED */
        public volatile String status = "RUNNING";
        public volatile String stage = "Starting…";
        public final List<String> done = new java.util.concurrent.CopyOnWriteArrayList<>();
        public volatile String error;
        public volatile boolean aiUnavailable;
        public volatile ImportDraft draft;
        public List<String> notes = new ArrayList<>();
        Instant startedAt = Instant.now();
        Report report;
    }

    /** What the browser gets: never the file itself or the owner. */
    public record View(String id, String projectId, String scriptId, String fileName, String status, String stage, List<String> done, String error,
                       boolean aiUnavailable, String banner, Options options, List<String> notes, String summary, ImportDraft draft) {}

    public record Created(String scriptId, String projectId, String scriptName, List<String> messages) {}

    private final ObjectMapper mapper;
    private final AiSettings settings;
    private volatile AiClient ai;
    private final ScriptService scripts;
    private final TestFiles testFiles;
    private final ObjectBankService bank;
    private final ObjectBankStore bankStore;
    private final PracticeFiles practiceFiles;
    private final LocatorTester locatorTester;
    private final SuiteService suites;
    private final ReportParser parser;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final ExecutorService worker = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "report-import");
        t.setDaemon(true);
        return t;
    });

    @Autowired
    public ReportImportService(ObjectMapper mapper, AiSettings settings, ScriptService scripts, TestFiles testFiles, ObjectBankService bank,
                               ObjectBankStore bankStore, PracticeFiles practiceFiles, LocatorTester locatorTester, SuiteService suites) {
        this.mapper = mapper;
        this.settings = settings;
        this.ai = new GroqClient(settings::apiKey, mapper); // the same AI client and key as Test case generation
        this.scripts = scripts;
        this.testFiles = testFiles;
        this.bank = bank;
        this.bankStore = bankStore;
        this.practiceFiles = practiceFiles;
        this.locatorTester = locatorTester;
        this.suites = suites;
        this.parser = new ReportParser(mapper);
    }

    /** For tests: a stand-in AI. */
    public void useAi(AiClient stand) {
        this.ai = stand;
    }

    // ------------------------------------------------------------------ start, follow, cancel

    public View start(String ownerId, String projectId, String scriptId, String fileName, byte[] bytes, Options options) {
        suites.project(projectId, ownerId).orElseThrow(() -> new NoSuchElementException("Project not found"));
        if (scriptId != null && !scriptId.isBlank()) {
            AutomationScript s = scripts.owned(scriptId, ownerId);
            if (!s.projectId.equals(projectId)) throw new NoSuchElementException("Script not found");
        } else {
            scriptId = null;
        }
        String name = fileName == null || fileName.isBlank() ? "report" : fileName.replaceAll("^.*[\\\\/]", "").trim();
        String lower = name.toLowerCase(Locale.ROOT);
        if (!(lower.endsWith(".pdf") || lower.endsWith(".json") || lower.endsWith(".html") || lower.endsWith(".htm"))) {
            throw new ValidationException(name + " isn't a report file. Upload the TestFlow Report Steps report as a .pdf, .json or .html file.");
        }
        if (bytes == null || bytes.length == 0) throw new ValidationException(name + " is empty. Choose the report's PDF, JSON or HTML file.");
        if (bytes.length > ReportParser.MAX_BYTES) {
            throw new ValidationException(String.format(Locale.ROOT, "%s is %.1f MB. Reports can be 20 MB at most.", name, bytes.length / 1048576.0));
        }
        forgetOld();
        Job j = new Job();
        j.id = "im" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        j.ownerId = ownerId;
        j.projectId = projectId;
        j.scriptId = scriptId;
        j.fileName = name;
        j.bytes = bytes;
        j.options = options == null ? new Options(false, false, false, false) : options;
        jobs.put(j.id, j);
        worker.submit(() -> work(j));
        return view(j);
    }

    public View get(String ownerId, String id) {
        return view(owned(ownerId, id));
    }

    /** Cancel: the import is forgotten and nothing is saved. */
    public void cancel(String ownerId, String id) {
        owned(ownerId, id);
        jobs.remove(id);
    }

    private Job owned(String ownerId, String id) {
        Job j = id == null ? null : jobs.get(id);
        if (j == null || !j.ownerId.equals(ownerId)) throw new NoSuchElementException("This import isn't there any more. Upload the report again.");
        return j;
    }

    private void forgetOld() {
        Instant old = Instant.now().minus(KEEP);
        jobs.values().removeIf(j -> j.startedAt.isBefore(old));
    }

    private View view(Job j) {
        ImportDraft d = j.draft;
        return new View(j.id, j.projectId, j.scriptId, j.fileName, j.status, j.stage, List.copyOf(j.done), j.error, j.aiUnavailable,
                j.aiUnavailable ? AI_UNAVAILABLE : null, j.options, List.copyOf(j.notes), d == null ? null : d.summary().text(), d);
    }

    // ------------------------------------------------------------------ the work

    void work(Job j) {
        try {
            String type = j.fileName.toLowerCase(Locale.ROOT).endsWith(".pdf") ? "PDF" : j.fileName.toLowerCase(Locale.ROOT).endsWith(".json") ? "JSON" : "HTML";
            stage(j, "Reading " + type + "…");
            Report r = parser.parse(j.fileName, j.bytes);
            j.report = r;
            j.notes.addAll(r.notes);
            Set<String> files = new HashSet<>();
            if (j.scriptId != null) testFiles.list(j.ownerId, j.scriptId).forEach(f -> files.add(f.name()));
            ImportDraft d = ReportMapper.map(r, new ReportMapper.Context(scripts.baseWaitMs(), files,
                    new HashSet<>(practiceFiles.names()), j.options.oneStep()));
            stage(j, "Asking Egoli…");
            try {
                suggest(j, r, d);
            } catch (RuntimeException e) {
                log.info("Report import {}: the AI wasn't used ({})", j.id, e.getMessage());
                j.aiUnavailable = true;
                d.steps.forEach(s -> s.items.removeIf(i -> ImportDraft.SUGGESTED.equals(i.kind)));
            }
            stage(j, "Checking locators…");
            j.draft = d;
            j.done.add("Checking locators…");
            j.stage = "Ready";
            j.status = "READY";
        } catch (ValidationException e) {
            fail(j, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Report import {} failed", j.id, e);
            fail(j, "Something went wrong while reading the report: " + e.getMessage());
        }
    }

    private static void stage(Job j, String s) {
        if (j.stage != null && !j.stage.startsWith("Starting")) j.done.add(j.stage);
        j.stage = s;
    }

    private static void fail(Job j, String message) {
        j.error = message;
        j.status = "FAILED";
        j.stage = "Stopped";
        j.bytes = null;
    }

    // ------------------------------------------------------------------ the AI's suggestions

    private void suggest(Job j, Report r, ImportDraft d) {
        String system = prompt();
        List<List<Report.Group>> batches = new ArrayList<>();
        List<Report.Group> batch = new ArrayList<>();
        int n = 0;
        for (Report.Group g : r.groups) {
            if (!batch.isEmpty() && n + g.steps.size() > GROUP_BATCH_STEPS) {
                batches.add(batch);
                batch = new ArrayList<>();
                n = 0;
            }
            batch.add(g);
            n += g.steps.size();
        }
        if (!batch.isEmpty()) batches.add(batch);
        for (int b = 0; b < batches.size(); b++) {
            if (batches.size() > 1) j.stage = "Asking Egoli… (part " + (b + 1) + " of " + batches.size() + ")";
            JsonNode answer = ask(system, request(r, batches.get(b), j.options.suggestChecks()), j);
            apply(answer, r, d, j, b == 0);
        }
        uniqueNames(d);
    }

    private String request(Report r, List<Report.Group> groups, boolean checks) {
        ObjectNode root = mapper.createObjectNode();
        root.put("session", r.sessionName == null ? "" : r.sessionName);
        root.put("includeChecks", checks);
        ArrayNode gs = root.putArray("groups");
        for (Report.Group g : groups) {
            ObjectNode o = gs.addObject();
            o.put("group", g.index);
            o.put("title", g.title);
            o.put("url", g.url);
            ArrayNode steps = o.putArray("steps");
            for (Report.Step s : g.steps) {
                ObjectNode st = steps.addObject();
                st.put("n", s.number);
                st.put("label", s.label);
                st.put("description", ReportParser.normaliseDescription(s.description));
                if (s.xpath != null) st.put("xpath", s.xpath);
                // typed values are not sent: the AI only names things
            }
        }
        return root.toString();
    }

    /**
     * Asks for JSON the shared way (SafeJson): a broken answer is repaired, or asked again up to 3 times, each time
     * safer. If that still fails the import goes on with plain names.
     */
    private JsonNode ask(String system, String user, Job j) {
        String before = j.stage;
        java.util.function.Consumer<String> waiting = msg -> j.stage = before + " · " + msg;
        try {
            return com.tcm.gen.SafeJson.withRetries(ai,
                    new com.tcm.gen.SafeJson.Request(settings.textModel(), system, user, List.of(), 4000, settings.retryMaxTokens(), "report import " + j.id),
                    com.tcm.gen.SafeJson.ANY, waiting, n -> j.stage = before + " · Retrying (attempt " + n + " of " + com.tcm.gen.SafeJson.RETRIES + ")");
        } catch (AiClient.JsonFailedException e) {
            throw new AiClient.AiException("Egoli's answer couldn't be read.");
        } finally {
            j.stage = before;
        }
    }

    /** Uses only what fits the report: names for steps that exist, checks whose XPath, URL or text is in the report. */
    private void apply(JsonNode n, Report r, ImportDraft d, Job j, boolean first) {
        String name = text(n.path("scriptName"), 120);
        if (first && name != null && j.scriptId == null) d.scriptName = name;
        if (!j.options.oneStep()) {
            for (JsonNode s : n.path("steps")) {
                int g = s.path("group").asInt(-1);
                String sn = text(s.path("name"), 120);
                if (sn == null) continue;
                for (DraftStep ds : d.steps) if (ds.group == g) ds.name = sn;
            }
        }
        Map<Integer, Item> byStep = new HashMap<>();
        for (DraftStep ds : d.steps) for (Item i : ds.items) if (i.reportStep != null && i.action != null) byStep.put(i.reportStep, i);
        for (JsonNode o : n.path("objects")) {
            Item i = byStep.get(o.path("reportStep").asInt(-1));
            String on = text(o.path("name"), 60);
            if (i != null && on != null && i.objectName != null) {
                String xp = i.action.locator == null ? null : i.action.locator.value;
                for (DraftStep ds : d.steps) for (Item x : ds.items) {
                    if (x.action != null && x.action.locator != null && java.util.Objects.equals(x.action.locator.value, xp)) x.objectName = on;
                }
            }
        }
        for (JsonNode c : n.path("columns")) {
            Item i = byStep.get(c.path("reportStep").asInt(-1));
            String cn = text(c.path("name"), 40);
            if (i == null || cn == null || i.column == null) continue;
            cn = cn.replaceAll("[^A-Za-z0-9_]+", "_").replaceAll("^_+|_+$", "");
            if (!cn.isEmpty() && COLUMN.matcher(cn).matches()) i.column = cn;
        }
        for (JsonNode p : n.path("customDropdowns")) {
            Item open = byStep.get(p.path("open").asInt(-1)), option = byStep.get(p.path("option").asInt(-1));
            if (open == null || option == null || !"click".equals(open.action.type) || !"click".equals(option.action.type)) continue;
            String w = "Custom dropdown – kept as two clicks: open the list, then pick the option";
            for (Item i : List.of(open, option)) i.warning = i.warning == null ? w : i.warning + " · " + w;
        }
        if (j.options.suggestChecks()) checks(n.path("checks"), r, d, byStep);
    }

    private void checks(JsonNode list, Report r, ImportDraft d, Map<Integer, Item> byStep) {
        Set<String> urls = new HashSet<>(), titles = new HashSet<>(), xpaths = new HashSet<>();
        StringBuilder text = new StringBuilder();
        for (Report.Group g : r.groups) {
            if (g.url != null) urls.add(g.url);
            if (g.title != null) titles.add(g.title);
            text.append(g.title).append('\n');
        }
        for (Report.Step s : r.steps) {
            if (s.value != null && s.value.matches("^https?://.*")) urls.add(s.value);
            if (s.xpath != null && !s.xpath.contains(" → ")) xpaths.add(s.xpath);
            text.append(ReportParser.normaliseDescription(s.description)).append('\n').append(s.value).append('\n').append(s.note).append('\n');
        }
        int added = 0;
        for (JsonNode c : list) {
            if (added >= 20) break;
            String type = c.path("type").asText("");
            String xp = c.path("xpath").isTextual() ? c.path("xpath").asText() : null;
            String expected = c.path("expected").isTextual() ? c.path("expected").asText() : null;
            String reason = text(c.path("reason"), 200);
            Item after = byStep.get(c.path("afterReportStep").asInt(-1));
            if (!CHECK_TYPES.contains(type) || after == null || reason == null) continue;
            Action a = new Action();
            a.id = "ac" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            a.type = type;
            a.waitMs = after.action.waitMs;
            a.fields = new LinkedHashMap<>();
            switch (type) {
                case "url_equals", "title_equals" -> {
                    if (expected == null || !(type.equals("url_equals") ? urls : titles).contains(expected)) continue;
                    a.fields.put("expected", expected);
                    a.fields.put("mode", "text");
                }
                case "is_visible" -> {
                    if (xp == null || !xpaths.contains(xp)) continue;
                }
                default -> { // text_contains
                    if (xp == null || !xpaths.contains(xp) || expected == null || expected.isBlank() || !text.toString().contains(expected)) continue;
                    a.fields.put("expected", expected);
                }
            }
            if (xp != null && !type.endsWith("_equals")) {
                AutomationScript.Locator l = new AutomationScript.Locator();
                l.type = "xpath";
                l.value = xp;
                l.pick = "all";
                l.hasText = "";
                l.hasNotText = "";
                a.locator = l;
            }
            a.fields.put("not", false);
            a.fields.put("soft", false);
            a.description = "Suggested check: " + reason;
            Item it = new Item();
            it.id = a.id;
            it.kind = ImportDraft.SUGGESTED;
            it.include = false;
            it.reason = reason;
            it.action = a;
            for (DraftStep ds : d.steps) {
                int at = ds.items.indexOf(after);
                if (at >= 0) {
                    ds.items.add(at + 1, it);
                    added++;
                    break;
                }
            }
        }
    }

    /** Object Bank names and Request Data columns must be unique (the same XPath keeps one name). */
    private static void uniqueNames(ImportDraft d) {
        Map<String, String> nameOfXpath = new HashMap<>();
        Set<String> names = new HashSet<>(), columns = new HashSet<>();
        for (DraftStep ds : d.steps) for (Item i : ds.items) {
            if (i.objectName != null && i.action != null && i.action.locator != null) {
                String xp = i.action.locator.value;
                String given = nameOfXpath.get(xp);
                if (given != null) {
                    i.objectName = given;
                } else {
                    String base = i.objectName, nm = base;
                    for (int k = 2; names.contains(nm.toLowerCase(Locale.ROOT)); k++) nm = base + " " + k;
                    names.add(nm.toLowerCase(Locale.ROOT));
                    nameOfXpath.put(xp, nm);
                    i.objectName = nm;
                }
            }
            if (i.column != null) {
                String base = i.column, c = base;
                for (int k = 2; columns.contains(c.toLowerCase(Locale.ROOT)); k++) c = base + "_" + k;
                columns.add(c.toLowerCase(Locale.ROOT));
                i.column = c;
            }
        }
    }

    private static String text(JsonNode n, int max) {
        if (n == null || !n.isTextual()) return null;
        String t = n.asText().trim().replaceAll("\\s+", " ");
        if (t.isEmpty()) return null;
        return t.length() > max ? t.substring(0, max).trim() : t;
    }

    private String prompt() {
        try {
            return new String(new ClassPathResource("prompts/report-import.txt").getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("The report import instructions (prompts/report-import.txt) are missing", e);
        }
    }

    // ------------------------------------------------------------------ Create script

    /**
     * Saves what the tester kept on the review screen: a new script, or the steps added to the end of the script.
     * Everything is checked first, so a problem saves nothing.
     */
    public Created create(String ownerId, String by, String id, ImportDraft edited) {
        Job j = owned(ownerId, id);
        if (!"READY".equals(j.status) || j.draft == null) throw new ValidationException("The report is still being read. Wait for the review screen.");
        ImportDraft d = edited == null ? j.draft : edited;
        List<String> messages = new ArrayList<>();
        AutomationScript existing = j.scriptId == null ? null : scripts.owned(j.scriptId, ownerId);
        int[] size = window(j.draft.window);
        List<Step> steps = new ArrayList<>();
        Map<Action, Item> itemOf = new LinkedHashMap<>();
        for (DraftStep ds : d.steps) {
            Step st = new Step();
            st.name = ds.name;
            st.browser.headless = existing != null ? existing.settings.headless : st.browser.headless;
            if (size != null) {
                st.browser.width = size[0];
                st.browser.height = size[1];
            }
            for (Item i : ds.items) {
                if (!i.include || i.action == null) continue;
                Action a = mapper.convertValue(i.action, Action.class);
                st.actions.add(a);
                itemOf.put(a, i);
            }
            if (!st.actions.isEmpty()) steps.add(st);
        }
        if (steps.isEmpty()) throw new ValidationException("Nothing is ticked, so there is nothing to create. Tick at least one action.");
        String name = d.scriptName == null || d.scriptName.isBlank() ? j.draft.scriptName : d.scriptName;

        AutomationScript.DataTables data = null;
        if (j.options.requestData()) data = requestData(existing, itemOf, messages);

        // check everything before anything is saved
        scripts.importSteps(ownerId, by, j.projectId, j.scriptId, name, steps, data, j.fileName, Instant.now(), true);
        if (j.options.objectBank()) objectBank(ownerId, by, j.projectId, itemOf, messages);
        AutomationScript s = scripts.importSteps(ownerId, by, j.projectId, j.scriptId, name, steps, data, j.fileName, Instant.now(), false);
        try {
            testFiles.upload(ownerId, by, s.id, freeName(ownerId, s.id, j.fileName), j.bytes, false);
        } catch (RuntimeException e) {
            messages.add("The report couldn't be kept in Test Files: " + e.getMessage());
        }
        jobs.remove(id);
        return new Created(s.id, s.projectId, s.name, messages);
    }

    /** Each kept Fill/Select value becomes a Request Data column; the action uses {{request_data.column}}. */
    private AutomationScript.DataTables requestData(AutomationScript existing, Map<Action, Item> itemOf, List<String> messages) {
        AutomationScript.DataTables data = existing == null ? new AutomationScript.DataTables() : mapper.convertValue(existing.data, AutomationScript.DataTables.class);
        if (data.request == null) data.request = new AutomationScript.DataTable();
        if (data.expected == null) data.expected = new AutomationScript.DataTable();
        AutomationScript.DataTable t = data.request;
        for (Map.Entry<Action, Item> e : itemOf.entrySet()) {
            Action a = e.getKey();
            Item i = e.getValue();
            if (i.column == null || i.columnValue == null) continue;
            String key = "fill".equals(a.type) ? "text" : "select_option".equals(a.type) ? "values" : null;
            if (key == null || !i.columnValue.equals(String.valueOf(a.fields.get(key)))) continue; // changed on the review screen: leave it as typed
            String col = i.column;
            String already = t.columns.stream().filter(c -> c.equalsIgnoreCase(col)).findFirst().orElse(null);
            if (already != null) {
                messages.add(already + " already exists – kept your values");
            } else {
                t.columns.add(col);
                if (t.rows.isEmpty()) t.rows.add(new ArrayList<>());
                for (List<String> row : t.rows) {
                    while (row.size() < t.columns.size() - 1) row.add("");
                    row.add(i.columnValue);
                }
            }
            a.fields.put(key, "{{request_data." + (already != null ? already : col) + "}}");
        }
        return data;
    }

    /** Each kept XPath becomes an Object Bank item (or reuses one with the same locator); the action uses From Object Bank. */
    private void objectBank(String ownerId, String by, String projectId, Map<Action, Item> itemOf, List<String> messages) {
        List<ObjectBankItem> items = new ArrayList<>(bankStore.items(projectId));
        Map<String, String> idOfXpath = new HashMap<>();
        for (ObjectBankItem b : items) {
            if (b.locator != null && "xpath".equals(b.locator.type) && b.locator.inFrame == null && b.locator.value != null && plain(b.locator)) {
                idOfXpath.putIfAbsent(b.locator.value, b.id);
            }
        }
        Set<String> names = new HashSet<>();
        items.forEach(b -> names.add(b.name.toLowerCase(Locale.ROOT)));
        int created = 0, reused = 0;
        Set<String> reusedIds = new HashSet<>();
        for (Map.Entry<Action, Item> e : itemOf.entrySet()) {
            Action a = e.getKey();
            if (a.locator == null || !"xpath".equals(a.locator.type) || a.locator.value == null || !plain(a.locator)) continue;
            com.tcm.automation.model.ActionCatalog.ActionType type = com.tcm.automation.model.ActionCatalog.type(a.type);
            if (type == null || !"required".equals(type.locator())) continue; // iFrames and optional elements keep their XPath
            String xp = a.locator.value;
            String bankId = idOfXpath.get(xp);
            if (bankId == null) {
                if (items.size() + created >= ObjectBankService.MAX_ITEMS) {
                    messages.add("The Object Bank is full, so some locators were kept in their actions.");
                    break;
                }
                String base = e.getValue().objectName == null ? "Element" : e.getValue().objectName, nm = base;
                for (int k = 2; names.contains(nm.toLowerCase(Locale.ROOT)); k++) nm = base + " " + k;
                AutomationScript.Locator l = new AutomationScript.Locator();
                l.type = "xpath";
                l.value = xp;
                l.pick = "all";
                l.hasText = "";
                l.hasNotText = "";
                bankId = bank.create(ownerId, by, projectId, new ObjectBankService.Change(nm, "Imported from a report", l)).id();
                names.add(nm.toLowerCase(Locale.ROOT));
                idOfXpath.put(xp, bankId);
                created++;
            } else if (reusedIds.add(bankId)) {
                reused++;
            }
            AutomationScript.Locator ref = new AutomationScript.Locator();
            ref.type = "object_bank";
            ref.bankId = bankId;
            ref.pick = "all";
            a.locator = ref;
        }
        if (created + reused > 0) messages.add("Object Bank: " + created + " new item" + (created == 1 ? "" : "s") + (reused > 0 ? ", " + reused + " reused" : "") + ".");
    }

    private static boolean plain(AutomationScript.Locator l) {
        return (l.pick == null || "all".equals(l.pick)) && (l.hasText == null || l.hasText.isBlank()) && (l.hasNotText == null || l.hasNotText.isBlank())
                && (l.inFrame == null || l.inFrame.isBlank());
    }

    private String freeName(String ownerId, String scriptId, String name) {
        Set<String> taken = new HashSet<>();
        testFiles.list(ownerId, scriptId).forEach(f -> taken.add(f.name()));
        if (!taken.contains(name)) return name;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        for (int k = 2; ; k++) if (!taken.contains(base + "-" + k + ext)) return base + "-" + k + ext;
    }

    /** "1536x864" → {1536, 864} when it is a window StepCraft allows. */
    private static int[] window(String w) {
        if (w == null) return null;
        String[] p = w.toLowerCase(Locale.ROOT).split("x");
        try {
            int a = Integer.parseInt(p[0].trim()), b = Integer.parseInt(p[1].trim());
            return a >= 200 && a <= 7680 && b >= 200 && b <= 4320 ? new int[]{a, b} : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ Test locator on the review screen

    public LocatorTester.Result testLocator(String ownerId, String id, Step step, int actionIndex, String field) {
        Job j = owned(ownerId, id);
        AutomationScript snap;
        if (j.scriptId != null) {
            snap = scripts.snapshot(j.scriptId, ownerId);
        } else {
            snap = new AutomationScript();
            snap.ownerId = ownerId;
            snap.projectId = j.projectId;
            snap.name = "Import";
        }
        bankStore.resolve(snap);
        if (step != null) bankStore.resolve(j.projectId, step);
        return locatorTester.test(snap, step, actionIndex, field);
    }
}
