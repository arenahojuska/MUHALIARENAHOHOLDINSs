StepCraft – PHASE 2 (data, more actions, all assertions and import from TestFlow Report Steps)

StepCraft Phase 1 is done and tested inside AJM Holdings. This prompt is for PHASE 2. It is split into six
parts (2A–2F) so it can be built over several sessions. Build ONE part per session, in order, and stop at
the end of each part. I will start a new chat for each part.

==================================================
0. FIRST TIME ONLY (in the session for Part 2A)
==================================================
- Save this whole prompt as docs/STEPCRAFT_PHASE2.md, next to docs/STEPCRAFT_SPEC.md. If an older
  docs/STEPCRAFT_PHASE2.md exists, replace it with this version.
- Every later session starts with: "Read docs/STEPCRAFT_SPEC.md and docs/STEPCRAFT_PHASE2.md. Parts … are
  done. Do Part …". Before you start a part, check in the code which parts are really done.

==================================================
A. HOW WE WILL WORK
==================================================
1. At the start of each part: read the two docs and only the code you need for that part, then give me a
   short plan (what you'll build, files you'll create or change, anything unclear). Wait for my "go".
2. Build in small working pieces. Test properly in a real browser against the practice site – don't assume
   something works.
3. Never break what already works: Test management, Test case generation and everything in StepCraft
   Phase 1. Older saved scripts must still open and run unchanged.
4. Keep it efficient: only read the files you need, run only the related tests while working, and the full
   test suite once at the end of the part. Keep updates and the final report short.
5. At the end of each part:
   - Go through that part's "DONE when" list and tell me which items pass.
   - Give me simple steps to test it myself (what to click, what I should see).
   - Remind me to commit from inside the ecoli folder only:
     git add .   then   git commit -m "StepCraft Phase 2 – Part 2X done"
   - Stop and wait. Do not start the next part.
6. If anything is unclear or contradicts the spec, ask me instead of guessing. Use simple English – I am a
   QA tester, not a full-time developer. Windows commands when I need to run something.
7. Same tech as Phase 1: inside the existing Java/Spring Boot app, plain HTML/CSS/JS front end, JSON files
   in the data folder, Playwright for Java, the run queue and live updates we already have. No new database,
   Redis, Docker or framework. Don't touch the deploy folder (no AWS yet). The ONLY new library allowed is
   Apache PDFBox for Part 2E (skip it if the project already has a PDF library – use that one).

==================================================
B. RULES FROM PHASE 1 THAT STILL APPLY (and to everything new)
==================================================
R1. Locators are part of each action: every action that targets an element has its own
    "HOW & WHERE TO FIND" section in its card – the tester picks the locator type and types the value there.
R2. Every locator section offers ALL the locator types we have (Role, Label, Placeholder, Text, Alt text,
    Title, Test ID, ID, Name, Class Name if it exists, CSS, XPath) plus, from Part 2B, "From Object Bank".
    ID, Name, XPath and CSS must always be there. This applies to every new element action in Phase 2
    (tables, frames, drag and drop, dialogs, downloads, imported actions…).
R3. Every action card has the same parts: number, type dropdown (grouped, searchable), category pill,
    move/duplicate/disable/delete icons, description, help text, locator (with Refine and Test locator) when
    it targets an element, the action's fields with required-field red dots, WAIT UP TO (ms, 100–300,000),
    Save as variable on every action that returns a value, NOT + custom failure message on every assertion,
    Continue on failure. Every action gets a screenshot (element boxed green/red), duration, extracted value
    where it has one, and the full "Why it failed" panel when it fails.
R4. Times in local time with the zone name. Validation on the browser AND the server. Owner checks on every
    endpoint (another user sees nothing).

==================================================
C. DECISIONS FOR PHASE 2 (these replace the original spec where they differ)
==================================================
- NO environments. Do not build DEV/SIT/UAT environments, the environment dropdown, {{env.…}} or
  {{secret.…}}. Testers change URLs in the scripts themselves. (Ignore section H2 of the original spec and
  every mention of environments and secrets.)
- Variables are only: {{request_data.Name}}, {{expected_data.Name}} and {{var.Name}}.
- Passwords typed into scripts stay visible (no secrets); show a small hint under password-like Fill fields:
  "Use a test account – this value is saved as plain text."
- "Wait up to" in ms stays on every action and assertion; see RUN BEHAVIOUR below for its default.
- Report import (Part 2E) uses the SAME AI we already use for Test case generation: the same service class,
  provider, model settings, API key configuration, timeouts and error handling. No new AI provider, no new
  key, no new settings screen.

RUN BEHAVIOUR (applies to the WHOLE project: every script, every action type, now and in later parts,
including API actions)
1. AUTO-WAIT UP TO 1 MINUTE
   - The default "Wait up to" is 60,000 ms for every action and assertion: element actions, waits, getters
     that need an element, navigation (Open URL / page loads), frames, tabs, dialogs, downloads, and later
     API requests.
   - Actions wait automatically (Playwright auto-wait) until the element is ready or the condition is true,
     and only fail after the wait time. When it's ready earlier, continue immediately – never sleep the full
     time.
   - Project setting "Default wait up to" (ms, 100–300,000, default 60,000) on the project page. New actions
     take it. An action's own value overrides it. The card shows the effective value ("60,000 ms – project
     default").
   - Existing scripts: actions that still have the OLD default (30,000 ms, or the script's own old default)
     get the new default. Actions where a tester typed their own value keep it.
   - Not affected: Fixed Wait (it waits exactly what it says).
   - "Why it failed" says how long it waited: "Waited 60 s for //button[.='Save'] to be visible".
   - Negative checks (NOT, Is Hidden) also use auto-retry and pass as soon as the condition is true.
2. A FAILED STEP DOES NOT STOP THE NEXT STEP
   - If an action fails inside a step, the rest of that step is skipped (unless the action has Continue on
     failure), and the run CONTINUES WITH THE NEXT STEP.
   - Each step has a switch "Stop the run if this step fails". Default OFF for normal steps, ON for setup
     steps (e.g. login). If a step with the switch ON fails, the rest of that permutation is skipped with the
     reason "Stopped: step <name> failed". Existing scripts: normal steps that had the old default (ON) are
     turned OFF; setup steps keep their setting.
   - Blocked steps: before an action runs, if it uses a {{var.…}} that should have been saved by an action that
     failed or was skipped, mark the action (and the rest of its step) "Blocked" (grey) with the reason
     "Needs {{var.employeeId}}, which Step N · Action M (<action>) should have saved, but it failed." The run
     then goes on with the next step. A Blocked action makes its permutation Failed.

REPORT IMPORT (Part 2E) – who does what
- The CODE parses the report and maps every step to a StepCraft action. The AI only suggests: Object Bank
  names, Request Data column names, step names, whether a list is a custom dropdown, and extra checks.
- If the AI is down or times out, the import does NOT stop: it carries on with plain names (e.g. "Element 12",
  "field_3", step name = page title), skips suggested checks, and the review screen shows an amber banner:
  "The AI was unavailable – names are simple and no checks were suggested. You can still create the script."
- Because of this, the AI's answer schema (prompts/report-import.txt) is names-only: scriptName, step names per
  page group, Object Bank names, Request Data columns, custom-dropdown pairs and suggested checks. A broken answer
  is asked for once more; still broken counts as "AI unavailable". Typed values (passwords!) are never sent.
  Suggested checks are only kept if their XPath, URL, title or text is in the report.
- Formats: JSON "testflow-report-steps" version 1 only (anything else: clear message). HTML: the
  <script type="application/json" id="tf-report-data"> block (missing: clear message). PDF: PDFBox text.
  Going back to a page after Switch tab starts a new page group (the sample has 6). PDF times "180211" (and times
  whose ":" the PDF drew with a private font character) become 18:02:11. "Info" rows are treated like Note.
- Exactness: PDF descriptions are normalised (ˮ → ”) for display only. XPaths and values are never changed; one
  that isn't exactly in the PDF text, or that has a lost character, is "Needs review – … differs from the report".
- New tab not opened by a normal Click: Open New Tab with the recorded URL and the warning
  "Recorded as a right-click → new tab; replayed as Open New Tab".
- Copy text with no XPath: if the step just before is on the same page and its value/description has the copied
  text, its XPath is reused with the warning "Locator taken from step N"; otherwise Needs review.
- Browser dialog: “msg” → OK: “typed” = prompt answered (typed text = between the quotes after "OK:"),
  “msg” → OK = accepted, “msg” → Cancel = dismissed. Placed before the action that opens it.
- Request Data: a new column gets the recorded value in EVERY existing row; a column with the same name is kept
  as it is ("leaveType already exists – kept your values").
- Needs review items keep their proposed action (if any) but start unticked; suggested checks start unticked.
- Object Bank: only element actions (not iFrame locators) use From Object Bank; the same XPath reuses one item.
- Test locator on the review screen runs the ticked actions from the first step up to that action.
- docs/samples/orangehrm-recording.pdf: the tester's real email was replaced with tester@example.com (text
  redrawn in place, document info cleared; the screenshots in it were checked and don't show it).

THE ASSISTANT IS CALLED "EGOLI" (applies to the WHOLE app: Test management, Test case generation, StepCraft)
- Text a user can see never says "the AI" (or "AI" as the name of the helper). It says "Egoli": e.g.
  "Tell Egoli what to add, change or remove", "Your instructions for Egoli (optional)", "Asking Egoli…",
  "Egoli may suggest a few checks", "Egoli didn't return any test cases".
- Every new screen and message uses "Egoli" too: the generation progress screen, error messages, the
  retries of master-list item 1, the project creation of item 1B, and every later part.
- Allowed to say AI: code comments, server log lines, and the prompts sent to the model.
- EgoliWordingTest fails if a page (HTML/JS) or a server message (Java string, not a log line) says "the AI".
- The master list of changes is docs/STEPCRAFT_MASTER_CHANGES.md; its decisions are added here item by item.

MASTER LIST ITEM 1 – EGOLI'S BROKEN JSON (Groq "json_validate_failed")
- Groq's 400 json_validate_failed (or "Failed to generate/validate JSON") becomes JsonFailedException with
  Groq's failed_generation text. The server log gets request id, model, part and the first 2000 characters;
  the tester only sees "Egoli returned an answer that wasn't complete." – never Groq's text or raw JSON.
- First the cut-off answer is repaired (JsonRepair): only whole, finished list items are kept; nothing is
  invented; a repair that keeps no items at all counts as a failure.
- Then up to 3 retries per part, each "safer": temperature 0, the longer answer limit
  (tcm.ai.retry-max-tokens=16000) and the strict reminder "Return ONLY valid JSON for this schema…".
  The progress line says "Retrying part P in smaller pieces (attempt n of 3)".
- A part that has more than one item (document lines, requirements of a scenario) is split in half on a retry,
  each half again if needed, and the answers merged (no duplicates – the normal dedupe runs after).
- If a part still fails: the run stops as FAILED with "Egoli returned an incomplete answer for part X of Y.
  Your work so far is kept. Continue generating will try this part again in smaller pieces." Finished stages
  are kept; Continue generating starts that part one level smaller (Generation.splitLevels, at most eighths).
  Try again (start over) clears the split levels.
- Report import (Part 2E) uses the same retries; if they all fail it carries on with plain names as before.
- Free-plan pauses say "Pausing 15s for Egoli's free-plan limit – it carries on by itself".
- Setup errors keep the technical hint for the admin: "Egoli isn't set up yet: No Groq API key is set on the
  server (groq.api-key in keys.properties)."
- Model names live in application.properties (tcm.ai.text-model, tcm.ai.vision-model); groq.text-model in
  keys.properties still overrides them.
- Tests: JsonRepairTest, GroqClientJsonTest (a stand-in Groq server) and the Item 1 tests in GeneratorTest.

MASTER LIST ITEM 3 – 1-MINUTE BASE WAIT (server side; the new editor comes in R2)
- One setting, stepcraft.wait.base-ms=60000, read only by WaitPolicy (AutomationSettings.waits()).
  Effective wait = base + the action's extraWaitMs (0–300,000, checked on the server and in the browser).
  Fixed Wait (wait_time) is the only exception: its waitMs is an exact pause.
- The server always sets waitMs = base + extra when a script is saved, loaded and run; a waitMs sent by a
  client is ignored (so old clients can't shorten a wait). The runner still reads waitMs.
- Script version 3. Loading an older script migrates it once: extra = max(0, old wait − 60,000) – 30,000 → 0,
  120,000 → 60,000. Each migrated script is logged with how many actions got longer and how many keep an
  Extra wait. Version 1 files also get the version 2 rule (normal steps stop "Stop the run if this step
  fails"; setup steps keep it).
- The project "Default wait up to" is removed (endpoint /projects/{id}/settings, the project page box and
  the script settings line). Old data/automation/projects/*.json files are left alone and not read.
- "Why it failed": "Waited 1 min 20 s (1 min default + 20 s extra) for … to be visible"; with no extra
  "Waited 1 min (the default) for …". Hints say "raise its Extra wait".
- Only screen change now (needed, because the old field no longer did anything): the action card's
  "Wait up to" became "EXTRA WAIT (MS)" with "Added to the 1-minute default. Leave 0 for 1 minute." and a
  live "Total: 1 min 20 s"; Fixed Wait shows "PAUSE FOR". The project page box is gone.
- 3B (a failed step doesn't stop the next, Stop the run switch on for Setup steps, Blocked) was already
  built in "Run behaviour"; checked against the DONE list by OneMinuteBaseWaitTest, RunBehaviourUiTest and
  RunEngineIntegrationTest.
- Tests run with a 5-second base (src/test/resources/config/application.properties) so on-purpose failures
  are quick; OneMinuteBaseWaitTest uses the real 60,000 ms on practice page late.html (buttons after 20 s and
  70 s): 70 s fails without extra with the 1-minute message, 20 s passes with extra 0, 70 s passes with
  extra 20,000, and the failed first step doesn't stop steps 2 and 3.

MASTER LIST ITEM 1B – GENERATED TEST CASES GO INTO TEST MANAGEMENT (server side; the form switch and the
project tabs come in R4)
- The generate request takes createProject (default on), projectMode new|existing, targetProjectId and
  projectName; checked on the server (GenerationService.checkTarget; an existing project must be the user's).
- When a generation is DONE, stage 5 "Test management project" runs in the same job (ProjectDesignService):
  a new project named after the test design (a clash gets " (2)", " (3)"…), or the chosen existing one.
  One suite per scenario that has test cases, named "TS_01 Upload a valid file" (layout "Generated by Test
  case generation"). Every test case exactly as generated (title, preconditions, test data, priority, steps
  with expected results) plus fields Generated ID ("TC 7"), Requirements ("REQ-001, REQ-002"), Category,
  Notes, Execution Type and Test design. Saving is not a tester's edit (TestCase.edited stays false).
- A full copy of the requirements, flow, scenarios, questions, matrix, summary, model and the original
  documents is kept in data/project-designs/<projectId>/ (design.json + sources/v<N>/). Deleting the test
  design leaves it; deleting the project removes it.
- The source line: "Generated from Leave_Request_BRS_v1.pdf on 19 Dec 2026, 07:26 SAST" (server time zone).
- Running again (Start over, Continue generating, or a prompt that changes the test cases) updates the SAME
  project (Generation.tmProjectId). Test cases are matched by Generated ID within that test design's suites:
  new → added; changed and not edited by a tester → updated in place (results kept); edited by a tester →
  kept as they are, marked "Changed in the latest generation – kept your edits"; gone and run or edited →
  kept, marked "Not in latest generation"; gone and never run or edited → removed. Every update adds a
  version (old versions kept) with a short "what changed" line, also shown as Generation.tmChanges.
- Two different test designs added to one existing project never touch each other's test cases.
- Done: the stage ends with "Project created in Test management – 21 test cases in 9 suites"
  (Generation.tmMessage). There is no in-app notification system yet; it comes with the React screens (R4).
- Stopped or failed: nothing is made. POST /api/generations/{id}/project makes it "from what's done so far"
  (marked partial). The same endpoint is Try again after a failure.
- If making the project fails, the generation is still DONE with its test cases; the reason is in
  Generation.tmError and the stage says "…wasn't made: <reason> Your test cases are kept – click Try again."
- Read endpoints for R4 (owner checked): GET /api/projects/{id}/design (404 when not generated),
  /design/versions/{n}, /design/versions/{n}/sources/{name}, /design/matrix (worked out from the project's
  test cases now, so hand edits of the Requirements field count straight away, with each test case's latest
  run status and the coverage %).
- The old "Save to project" button (one suite) still works as before.
- Tests: the Item 1B tests in GeneratorTest (stand-in AI).

MASTER LIST ITEM 2 – STOPGAP ONLY (R2 replaces this editor)
- Cause: nothing was broken. On the SCRIPT tab the Steps card was the LAST card, under Data Sources, Test
  Files and Object Bank, and a new script has no steps – so "+ Add action" (inside a step) was two hidden
  clicks away: find "Add step" at the bottom, then open the step.
- Fix (no redesign): the Steps card is now first; a script with no steps shows one big "+ Add action" that
  makes Step 1, opens it and puts an empty action card ready to fill in. Data Sources stays collapsed when
  it has no rows.
- HandBuiltScriptUiTest (keep in the full suite): new script → "+ Add action" → Open URL, Fill (by Name) ×2,
  Click (by XPath), Is Visible → Save → reload (still there) → Run → Passed on the practice site.

MASTER LIST ITEM 5 – R0 (React front end set up)
- The new front end is served at /app (Vite base /app/, React Router basename /app); the old pages stay at /
  until R1–R5 replace them. Any /app address without a file returns /app/index.html (WebConfig); a missing
  file under /app (it has a dot) is a 404; /api/** is never touched. Unknown addresses are now a 404
  everywhere (they used to be a 500).
- `mvn -DskipTests package` builds ONE jar: frontend-maven-plugin installs its own Node (v22.12.0, into
  frontend/node/, git-ignored), runs `npm ci` and `npm run build`, and the build copies frontend/dist into the
  jar as static/app. Java tests only: `mvn test -Dskip.installnodenpm -Dskip.npm`.
- API layer: frontend/src/api/client.ts (fetch, the server's {"error"} message as ApiError), automation.ts and
  testManagement.ts (the existing endpoints, incl. the 1B ones), raw.ts (the real JSON), map.ts (raw → the
  screens' types.ts). mock.ts is only for the template screens until R1–R5 wire them up.
- Tests on this 7.8 GB PC: the test JVM is capped (-Xmx768m) and keeps at most 2 Spring test apps in memory
  (src/test/resources/spring.properties).

MASTER LIST ITEM 5 – R1 (shell, sign-in, Scripts page, Create script on real data; new logo)
- No endpoint changed. The Scripts page reads GET /projects/{id}/scripts and GET /scripts/{id}/runs for each script.
- "Last 10 runs" counts real runs only; dry runs don't count. Oldest is on the left. A queued or running script is
  checked every 2 seconds until it ends.
- Run all starts every script that is active, has an action and isn't already running, and says how many it left out.
- The chosen project is remembered per user in the browser. Opening a script chooses that script's project.
- The new front end has its own sign-in page, including choosing your own password the first time.
- The script page shows real scripts and runs them, but can't edit until R2: every editing control is behind CAN_EDIT in
  ScriptEditorPage.tsx, and "Add action" / "Edit this step" open the current editor. The template's version pill and
  "linked test case" are left out because StepCraft keeps neither.
- Screens that haven't moved (Test management, generation, Overview, Object Bank, Data, Test files, Settings) show a short
  page with a button to the working screen (api/classic.ts). The generation demo screen is hidden until R4, so no made-up
  progress can be mistaken for real work. mock.ts is gone.
- Upload a report uploads to the existing import and opens its review in the current app. API file and suites: coming soon.
- The bell lists the 10 latest runs. Ctrl K searches scripts by name in every project.
- Logo: LogoMark in the new front end; #i-logo and favicon.svg in the old one, with its colours in theme.css.

MASTER LIST ITEM 5 – R2 (script editor)
- No endpoint changed. A changed step is kept whole in the browser until Save sends it (PUT /scripts/{id}/steps/{stepId}).
  Adding, deleting, copying and moving a whole step is saved straight away, as in the old editor.
- Run saves first. If something has to be fixed, the run doesn't start: a list says what, and each line opens that action.
- Mistakes are checked in the browser (frontend/src/editor/model.ts) and again by the server; server messages land on the field.
- Deleting an action can be undone. Leaving with unsaved changes asks: stay, leave, or save and leave. Ctrl + S saves.
- Steps are numbered 1, 2, 3 with setup steps included, so the number matches the results and messages. Setup steps have a
  SETUP pill. Steps move by dragging, or with "Move earlier" / "Move later" in the step's menu for the keyboard.
- Left out because StepCraft doesn't keep them: version pill, linked test case, browser "session". The Data and Variables tabs
  of the spec are the DATA tab of the script and the VARIABLES tab of the step.
- Coming soon in the menus: API step, Import step, shared steps; Data & math, Stop & exit, If/Else, For each, While.
- VS Code ran the Maven npm steps by itself in the background and once emptied node_modules. They are marked "m2e ignore" in
  pom.xml: mvn still runs them, the editor doesn't.

MASTER LIST ITEM 5 – R3 (the other StepCraft screens)
- Run results, Overview, Object Bank, Data, Test files, Settings and the report import are in the new front end. The run page
  follows the run live; a data row that failed is opened first.
- The import review fills in an action's usual choices (like the left mouse button), so an imported action isn't refused for
  something the report can't say.

MASTER LIST ITEM 4 – ONLY TEST CASES, NO WORK-TRACKER FIELDS
- The optional work-tracker fields, their Excel columns, code, labels, help and tests are gone. The test case Excel has: ID,
  Title, Test Step, Step Action, Step Expected, Execution Type, Notes.
- Excel files with one row per step still upload, whatever tool made them.
- Test designs saved by older versions still open; what they hold of the old fields is ignored.

MASTER LIST ITEM 5 – R4 (Test management and Test case generation)
- New endpoints: GET /api/generations/{id}/progress (asked every 2 seconds while it runs), GET
  /api/projects/{id}/design/matrix/{xlsx|pdf}, POST /api/projects/{id}/design/flow.pdf. Adding and editing a test case accept
  "requirements". Nothing else changed for the server.
- The progress screen only shows what the job really knows. Queued and half-written scenarios show no "1/3", because how many
  test cases a scenario gets isn't known until it's written.
- The stages are worked out from what is finished, not from the percentage.
- A finished, paused or stopped generation is announced on any page. The app only asks the server while one is running.
- The matrix and the test case counts always come from the test cases as they are now; an older version of the requirements or
  flow can be looked at with the version picker.
- A project that wasn't generated shows the new tabs with a short text on how to fill them.
- An Excel file goes into the chosen project. Dropping it anywhere on the page works too.
- Deleting a project also deletes its automation scripts and test designs (it always did); the question now says so.
- Table layout (sorting, columns, widths) is kept per user in the browser.
- Undoing a change by prompt now updates the project made from that test design, as the change itself does (it used to leave
  the undone test cases in the project).

MASTER LIST ITEM 5 – R5 (one front end)
- The React front end is served at / and the old HTML pages are gone. Links to /app/… go to the same page without /app. This
  replaces the R0 note about /app, and HandBuiltScriptUiTest (item 2) is now leaveRequest_builtByHand… in EditorUiTest.
- static/ holds only the practice site (with its own small theme.css) and Mermaid. Colours of the app: frontend/src/styles.css
  and theme.ts.
- A report only CREATES scripts (item 4A), so "Steps from a report" is gone from the editor's Add step menu. The server can
  still add a report's steps to a script, so a review started earlier can be finished.
- Pages load their code when first opened, and scripts are sent compressed. Files in /assets get a new name in every build, so
  browsers keep them; index.html is always checked, so a new version shows straight away.
- The browser tests check every screen they visit for WCAG AA contrast, names on buttons and fields, keyboard focus and
  browser errors (Looks.java), and the 390 px width.

==================================================
PART 2A – VARIABLES AND DATA TABLES
==================================================
Build:
1. Variables (original spec H1, without env/secret):
   - {{request_data.Name}}, {{expected_data.Name}}, {{var.Name}} can be used in ANY text field, including
     locator values and URLs. Values saved with "Save as variable" in earlier actions are available to later
     actions in the same run (and the same permutation).
   - While typing "{{" in a field, show suggestions of the variables available at that point.
   - Step editor gets a VARIABLES tab: every variable USED in the step (which action and field) and every
     variable SAVED in the step (by which action).
   - Before a run starts, check that every variable used exists (data column or an earlier Save as variable).
     If one is missing, do NOT start; show exactly which step, action, field and variable name is missing.
     Dry run does the same check.
   - In the results, show the real value used for each field (e.g. Fill: "21" from {{request_data.leaveDays}}).
2. Data tables / permutations (original spec H3):
   - On the SCRIPT tab, the Data Sources card becomes real: a Request Data table and an Expected Data table.
     Add / rename / delete columns; add / edit / delete / reorder rows; import and export CSV (with a clear
     message if the CSV is wrong).
   - Row N of both tables = permutation N. A script with no data rows runs once, as now.
   - One run executes the whole script once per permutation, in order.
   - Results are grouped by permutation ("Permutation 2 of 3 – Failed"), each with its own status, summary and
     the data it used.
   - Run dropdown (small arrow next to Run): "All permutations" or tick specific rows; screenshot mode for
     this run.
   - After a run with failures, a "Re-run failed" button runs only the permutations that failed.
3. Practice site + sample: script "Variables and permutations" (3 Request Data rows, uses {{var}} too).

Part 2A is DONE when:
1. A script with 3 Request Data rows runs 3 times, and the results are grouped per permutation with the data
   each one used.
2. Running with selected rows runs only those permutations.
3. "Re-run failed" runs only the failed permutations.
4. A value saved with "Save as variable" is used in a later action and appears in the VARIABLES tab.
5. A missing variable stops the run before it starts, naming the step, action, field and variable.
6. CSV import/export works, and a broken CSV gives a clear message.
7. All Phase 1 checks and samples still pass.

==================================================
PART 2B – OBJECT BANK AND TEST FILES
==================================================
Build:
1. Object Bank (original spec H4), per project:
   - Save named locators (name, locator, description); edit; delete. Use the same locator editor as actions
     (all types, Refine, Test locator).
   - "Save to Object Bank" button on every action's locator (it becomes active now).
   - In any element action, choose "From Object Bank" and pick by name (searchable).
   - Changing an Object Bank item changes it in every action that uses it. Show "Used in N actions" on each
     item, with the list of where. An item in use can't be deleted (show where it is used).
   - The Object Bank card on the project and script pages becomes real.
2. Test Files (original spec H5), per script:
   - Upload files (max 20 MB each), list, delete. Stored with the owner checks we already use.
   - Upload File action chooses from Test Files (and still from the practice files).
3. Sample: script "Object Bank" against the practice site.

Part 2B is DONE when:
1. Changing an Object Bank locator changes it in every action that uses it.
2. An item in use can't be deleted, and the message says where it is used.
3. Save to Object Bank works from an action's locator, and From Object Bank works in every element action.
4. A file uploaded to Test Files can be used by Upload File, and files over 20 MB are refused clearly.
5. Everything from Phase 1 and Part 2A still passes.

==================================================
PART 2C – DIALOGS, FRAMES, TABS AND DOWNLOADS
==================================================
Build (original spec H6, these groups), each with its own category and colour:
1. Alerts & Dialogs: Accept Dialog (optional prompt text – it must TYPE the text AND submit it),
   Dismiss Dialog, Get Dialog Text, "Auto-handle dialogs for this step" (accept or dismiss).
   If a dialog opens and nothing handles it, the action fails with
   "A dialog was open: '<dialog text>'. Add Accept Dialog or Dismiss Dialog."
   (Keep the Phase 1 "Disable Browser Dialogs" option working.)
2. Frames, Windows & Tabs: Switch to iFrame (by locator, name or URL), Switch to Parent Frame,
   Switch to Main Page, Wait for New Tab/Popup (after the next action) and switch to it, Switch to Tab
   (by index, title or URL), Close Tab, Open New Tab. Locators get "Inside iFrame" in Refine.
   "Why it failed" suggests "The element is inside an iFrame – add 'Switch to iFrame' first" when that's
   the likely cause.
3. Downloads: Wait for Download (after the next action), Save Download (as a run file the tester can open
   from the results), Verify Download (file name equals / contains, size greater than, file contains text).
4. Practice site (original spec L, Phase 2): alert / confirm / prompt buttons with result text, nested
   iframes (frame inside a frame), a button that opens a new tab, a file download link.
5. Samples: "Alerts", "Frames and tabs", "Downloads".

Part 2C is DONE when:
1. Accept Dialog on a prompt types the text AND submits it, and the page shows the typed text.
2. Switch to iFrame → click inside the inner frame → Switch to Parent Frame → Switch to Main Page works on the
   nested frames.
3. A new tab opens, the test switches to it, clicks a button, closes it and returns.
4. A file downloads and Verify Download checks its name.
5. An unhandled dialog fails with the clear message.
6. Everything from Phase 1, 2A and 2B still passes.

==================================================
PART 2D – TABLES, MORE ACTIONS AND ALL ASSERTIONS
==================================================
Build (original spec H6 and H7):
1. More actions: Tap, Blur, Drag and Drop (to an element or to x/y), Mouse Move / Mouse Down / Mouse Up
   (x/y), Mouse Wheel (delta x/y), Key Down, Key Up, Insert Text, Set Checked (true/false),
   Clear Uploaded Files, Copy / Paste (clipboard), Get Text Content, Get All Texts (list), Get Bounding Box,
   Get Page HTML; more waits: Wait for Load State, Wait for Response (URL pattern + optional status),
   Wait for Request (URL pattern), Wait for Function (JavaScript condition).
2. Tables: Get Headers, Get Row Count, Get Column Count, Get Row Data, Get Column Data, Get Cell Data
   (row by number OR by "row matching text"; column by number OR by header name), Click Element in Cell
   (same row/column options + an optional locator inside the cell), Find Row by Text (returns the row
   number), Verify Sort Order (column, ascending/descending, compare as text/number/date).
   RULES: table actions MUST use the row and column entered (if the locator points to the whole table,
   return only the requested cell); header matching ignores sort arrows (▲ ▼ ↑ ↓) and extra spaces, so
   "Salary ▲" matches "Salary"; header matching must still work after the table is sorted.
3. All remaining assertions (original spec H7): Is Editable, Is Focused, Is Attached, Is In Viewport (ratio),
   Is Unchecked; List of Texts Equals; Selected Values Equal; Has Class, Contains Class, Has CSS Property,
   Has ID, Has JavaScript Property; Has Accessible Name, Has Accessible Description, Has Role; Variable
   Equals / Not Equals / Contains / Matches Regex / Is Empty; Number Greater Than / Less Than / Between /
   Equals (with tolerance); List Contains / List Length Equals / List Is Sorted; Download File Name
   Equals/Contains, Dialog Text Equals/Contains, Request Was Made (URL pattern, method, count),
   Response Status Equals.
4. Advanced:
   - Soft assertion switch on EVERY assertion: on failure mark the action "Soft-failed" (amber), record it and
     CONTINUE; at the end the test is Failed and lists all soft failures. Add Soft-failed to the run summary.
   - Wait Until Value (repeat a chosen "Get" action until its value matches, up to the wait time).
   - Retry Block Until Passes (select a group of actions in the step that is repeated until all pass, up to
     the wait time).
5. Practice site (original spec L, Phase 2): drag and drop, a hover menu, an employee table (20 rows,
   columns ID / Name / Department / Salary / Status, sortable headers with ▲▼ arrows, pagination 5 per page,
   a View button and a checkbox in each row, including "Priya Naidoo"), a slow API call that updates the page
   after 3 seconds.
6. Samples: "Tables" (including sorting and Get Cell Data by header name after sorting), "Soft assertions",
   "Waits and network".

Part 2D is DONE when:
1. Get Cell Data by row text "Priya Naidoo" and column "Salary" returns the right value; after clicking the
   Salary header to sort, Get Cell Data by header name still works (the ▲▼ arrow is ignored); Verify Sort
   Order passes.
2. A soft assertion failure lets the test continue, shows amber, and the test ends as Failed with a list of
   soft failures.
3. Wait Until Value and Retry Block Until Passes work against the slow API call on the practice site.
4. Drag and drop works on the practice site.
5. Every new element action offers all locator types (R2) and has all the card parts (R3).
6. Everything from Phase 1, 2A, 2B and 2C still passes.

==================================================
PART 2E – IMPORT A SCRIPT FROM A TESTFLOW REPORT STEPS PDF (AI)
==================================================
What this is: I record a flow by hand in Chrome with my extension "TestFlow Report Steps". It produces a
report of every action I did, which I save as a PDF ("Print / Save as PDF"). In StepCraft I upload that PDF,
the AI reads it, and StepCraft builds the script for me. I review it and save it.

What the report PDF contains (a sample is in docs/samples/TestFlow_Report_Steps_Sample.pdf – read it first):
- A header with the session name, then a summary: Steps, Pages visited, Duration, Started, Browser, Window.
- Steps grouped by page: each group starts with the page title and its URL.
- Each step: number, action label, a plain-English description, then optional rows "XPath", "Value" and
  "Note", then the time (hh:mm:ss). Screenshots are images – ignore them (only the text matters).
- Action labels: Open URL, Page changed, Click, Double click, Right click, Hover, Type, Clear field,
  Press key, Select option, Tick checkbox, Untick checkbox, Choose radio, Switch, Pick date, Move slider,
  Upload file, Scroll, Drag and drop, Enter iframe, Leave iframe, New tab, Switch tab, Tab closed,
  Browser dialog, Back, Forward, Reload, Copy text, Paste, Note, Interact.
- Drag and drop shows "<source XPath> → <target XPath>". Steps inside an iframe have the note
  "Inside iframe <XPath>". Values are plain text, including passwords.

Build:
1. "Import from report" button:
   - on the project page: creates a NEW script;
   - on a script page: adds the imported steps to the END of that script.
2. Upload: .pdf (max 20 MB, max 60 pages). Also accept the same report exported as .json or .html – read
   those directly (they are exact, so no AI is needed to understand their structure, only for the mapping).
   Show live progress while it works ("Reading PDF… Asking the AI… Checking locators…").
3. Read the PDF text on the server with PDFBox. Join lines that a long XPath or value was wrapped onto. If
   the PDF has no readable text (a scan or a photo), stop with: "This PDF has no readable text. Save the
   report again with 'Print / Save as PDF', or upload the report's JSON."
4. Use the EXISTING test-case-generation AI (decision in section C). Keep the AI instructions in a resource
   file (e.g. prompts/report-import.txt) so I can tune them. For big reports, send one page group at a time.
   The AI must return ONLY JSON in a fixed schema:
   { "scriptName", "steps": [ { "name", "pageUrl", "actions": [ { "reportStep", "action", "locatorType",
   "locator", "value", "description", "warning" } ] } ] }
   Validate it on the server. If the JSON is broken, retry once, then show a clear error.
5. STRICT RULES for the import (check them in code after the AI answers – never trust the AI alone):
   - Every report step must end up as exactly one of: an action, a skipped item (with the reason), or a
     "Needs review" item (amber, with the original report text). Nothing may disappear silently.
   - XPaths and values are copied EXACTLY as written in the report – the code checks each one appears in the
     extracted text; if not, mark the action "Needs review – the locator/value differs from the report".
   - Locator type is always XPath (the report only has XPath). Never invent locators, values, steps or URLs.
   - Keep the order of the report.
6. Mapping (report action → StepCraft action; use the real StepCraft action names; if one doesn't exist,
   mark "Needs review"):
   - Open URL → Navigate to URL.  Page changed → Wait for URL / Wait for Load State (not a new Navigate).
   - Click → Click.  Double click → Double Click.  Right click → Right Click.  Hover → Hover.
   - Type → Fill.  Clear field → Clear.  Press key → Press Key.  Paste → Fill (with the pasted text).
     Copy text → Copy (clipboard).
   - Select option → Select Option (by label). A custom dropdown (Click on a combobox, then Click on an
     option) stays as two Click actions.
   - Tick checkbox / Untick checkbox → Set Checked true / false.  Choose radio → Check.
     Switch → Click (description says On/Off).  Pick date / Move slider → Fill with the value.
   - Upload file → Upload File from Test Files. If that file isn't in the script's Test Files, mark
     "Needs review – upload <file name> to Test Files".
   - Scroll (page) → Mouse Wheel with the recorded pixels. Scroll into view of an element → Scroll Into View.
   - Drag and drop → Drag and Drop (source and target XPaths).
   - Enter iframe → Switch to iFrame (by the iframe XPath). Leave iframe → Switch to Parent Frame (or
     Switch to Main Page when leaving the top frame).
   - New tab → Wait for New Tab/Popup, placed BEFORE the action that opened it (because Wait for New Tab
     works "after the next action"). Switch tab → Switch to Tab (by URL). Tab closed → Close Tab.
   - Browser dialog → Accept Dialog (with the prompt text if there was one) or Dismiss Dialog, placed where
     Part 2C's dialog actions need it to be (before the action that opens the dialog).
   - Back / Forward / Reload → Go Back / Go Forward / Reload.
   - Note → added to the description of the next action (not an action of its own).
   - Interact, or anything unknown → "Needs review".
7. Options on the upload screen (all optional):
   - Steps: one StepCraft step per page group (default, named after the page title), or everything in one step.
   - "Turn typed values into Request Data" (uses Part 2A): each Fill/Select value becomes a Request Data column
     (named from the field, e.g. email, password, leaveType), row 1 = the recorded values, and the action uses
     {{request_data.<column>}}.
   - "Save locators to the Object Bank" (uses Part 2B): each unique XPath becomes a named Object Bank item
     (name from the element, e.g. "Sign in button"), and the actions use From Object Bank. Reuse an existing
     item if the same locator is already there.
   - "Suggest checks": the AI may propose assertions (e.g. Verify URL after a page change, Is Visible for a
     message that appeared). They are shown as "Suggested", UNTICKED by default, each with a one-line reason.
8. Review screen BEFORE anything is saved:
   - Summary: "43 report steps → 38 actions · 2 skipped · 3 need review".
   - Actions grouped by step, each showing its report step number, action, XPath, value and any warning.
   - Edit any action with the normal action card (all R2/R3 parts), untick to leave it out, reorder.
   - "Test locator" works here like everywhere else.
   - "Create script" saves; "Cancel" saves nothing.
9. After saving:
   - The script shows "Imported from <file name> on <date, local time>".
   - Each action's description ends with "(report step N)".
   - The uploaded report is kept in the script's Test Files.
10. Errors: AI unavailable or timed out, wrong file type, too big, too many pages – each with a clear message,
    nothing saved, and a "Try again" button. Owner checks on every import endpoint.
11. Samples: put the provided docs/samples/TestFlow_Report_Steps_Sample.pdf in the parser tests. I will also
    record one flow on the practice site with TestFlow Report Steps and save it as
    docs/samples/practice-site-report.pdf – use it for the end-to-end check.

Part 2E is DONE when:
1. Uploading TestFlow_Report_Steps_Sample.pdf shows a review screen where every report step is accounted for
   (action, skipped with reason, or needs review), and every XPath and value matches the report exactly.
2. Importing practice-site-report.pdf creates a script that runs green without edits (apart from items
   marked Needs review).
3. "Turn typed values into Request Data" and "Save locators to the Object Bank" both work.
4. The JSON export of the same report gives the same result as the PDF.
5. A scanned PDF, a wrong file type, a file over 20 MB and the AI being unavailable each give a clear message
   and save nothing. Cancel saves nothing.
6. It uses the same AI service as Test case generation (no new provider or key).
7. Another user can't see my imports.
8. Everything from Phase 1, 2A, 2B, 2C and 2D still passes.

==================================================
PART 2F – RUN OPTIONS AND FINAL CHECK
==================================================
Build (original spec I, Phase 2 parts):
1. "Run this step" on each step: runs that step only, plus any setup steps first.
2. "Run from here" on each action: runs from that action to the end of the step, plus setup steps first.
3. Make sure the Run dropdown (permutations, screenshot mode) and "Re-run failed" work with these.
4. Final check of ALL of Phase 2 and Phase 1: every sample script behaves as described (including an imported
   script from Part 2E); all tests pass; phone width (390 px) with no sideways scrolling on every StepCraft
   screen (including the import review screen); another user sees nothing.

Part 2F is DONE when:
1. "Run this step" runs only that step (plus setup steps).
2. "Run from here" starts at the chosen action.
3. All Phase 1 checks still pass, and all Phase 1 and Phase 2 sample scripts behave as described.
4. A short summary of Phase 2: what was built, what couldn't be done and why, and anything I should test by hand.

==================================================
OUT OF SCOPE (do NOT build)
==================================================
Environments and secrets; saved login sessions; API testing; network mocking; device emulation and fake
clock; visual screenshot comparison; a recorder inside StepCraft (recording is done by the TestFlow Report
Steps extension – StepCraft only imports its reports); a new or second AI provider; if/else and loops;
groupings; Firefox/WebKit and cross-browser runs; video and trace; HTML/CSV/JUnit reports; REST API and
webhooks; .spec.ts export; S3 storage; AWS.
Design the code so these can be added later without rewriting what exists.

==================================================
START (Part 2A)
==================================================
Save this prompt as docs/STEPCRAFT_PHASE2.md, then read docs/STEPCRAFT_SPEC.md and the code you need for
Part 2A, and give me your plan for Part 2A. Do not write code until I say "go".
