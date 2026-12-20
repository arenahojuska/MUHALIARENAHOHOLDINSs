# StepCraft – master list of changes (paste into Claude Code)

## Before you start (do these yourself, once)
1. Install **Node.js LTS** from nodejs.org (normal installer). Check in cmd: `node -v`
2. Unzip **stepcraft-frontend-template.zip** so you have `ecoli\frontend\package.json`.
3. Put **template-scripts.png, template-editor.png, template-create.png, template-generation.png** in `ecoli\docs\design\`.
4. Put **this file** in `ecoli\docs\STEPCRAFT_MASTER_CHANGES.md`.
5. Start Claude Code inside the `ecoli` folder and paste the prompt below.
   For every later session paste only: *"Read docs/STEPCRAFT_MASTER_CHANGES.md. Items … are done. Do item …"*

---

```text
Read docs/STEPCRAFT_SPEC.md, docs/STEPCRAFT_PHASE2.md and docs/STEPCRAFT_MASTER_CHANGES.md.
This file is the master list of changes I want. Do the items IN ORDER (1, 1B, 2, 3, 4, 5, 6), ONE ITEM PER SESSION.
For each item: check in the code what is already done, give me a short plan (files, risks, anything
unclear), wait for my "go", build in small working pieces, test in a real browser, go through the item's
"DONE when" list, give me simple steps to test it myself, remind me to commit from inside the ecoli folder
only (git add .  then  git commit -m "<item name> done"), then STOP and wait.

Rules for every item:
- Never break what works: Test management, Test case generation, StepCraft Phase 1 and Phase 2.
  Older saved scripts must still open and run.
- Validation on the browser AND the server; owner checks on every endpoint (another user sees nothing).
- Simple English for me (QA tester, not a full-time developer). Windows cmd commands when I must run something.
- Same backend tech (Java/Spring Boot, JSON files in data/, Playwright for Java, existing run queue and live
  updates, existing AI client). No new database, Redis or Docker. Don't touch the deploy folder.
- Add every decision below to section C of docs/STEPCRAFT_PHASE2.md so later parts follow it.

==================================================
ITEM 1 – FIX: "Groq error 400: Failed to generate JSON" in Test case generation
==================================================
Problem: generating test cases from Leave_Request_BRS_v1.pdf stops with
"Groq error 400: Failed to generate JSON. Please adjust your prompt. See 'failed_generation' for more details."
This is Groq's json_validate_failed error: the model's answer was not valid JSON (often cut off or with a
small syntax slip). It is intermittent, and failed_generation is sometimes empty. The app must handle it
instead of stopping.

Fix in the shared AI client (so StepCraft's AI features get it too):
1. Detect it: HTTP 400 with error.code "json_validate_failed" (or message starting "Failed to generate JSON"
   / "Failed to validate JSON" / "Generated JSON does not match").
2. Try to REPAIR first: if error.failed_generation is not empty, clean it (strip ``` fences and any text
   before the first { or [ and after the last } or ], remove trailing commas, and if it was cut off, drop the
   last incomplete item and close the open brackets). If the result parses and passes our own validation,
   use it and continue. Never invent data while repairing – only cut and close.
3. Otherwise RETRY automatically, up to 3 times, each time safer:
   - temperature 0–0.2; for gpt-oss models set reasoning effort to "low" so reasoning doesn't eat the
     output budget; raise max completion tokens to the model's safe maximum;
   - split the current part in half (fewer requirements per request) and merge the results;
   - add to the instruction: "Return ONLY valid JSON for this schema. No comments, no markdown. Escape
     quotes inside strings. If there is nothing, return an empty list."
   - If we use strict json_schema mode with gpt-oss-20b, switch to json_object mode and validate the
     shape in our own code instead. Make the model name a setting (application.properties) so I can try
     another model without code changes.
4. Rate limits (429 on the free plan): wait for the retry-after time, then continue – don't count it as a failure.
5. Log for debugging (server log only): request id, model, part number, error code, first 2,000 characters
   of failed_generation. Never show raw JSON to the user.
6. Only if all retries fail: keep the work done so far and show a friendly message:
   "The AI returned an incomplete answer for part 1 of 1. Your work so far is kept. Continue generating
   will try this part again in smaller pieces." (Continue generating must really use the smaller pieces.)
7. Tests with the stub AI the generator tests already use:
   truncated failed_generation → repaired and used; empty failed_generation → retried in halves and
   succeeds; 3 failures in a row → friendly message and work kept; 429 → waits and continues.
DONE when: Leave_Request_BRS_v1.pdf generates completely (try 3 times), the 4 tests pass, and all existing
tests pass.

==================================================
ITEM 1B – GENERATED TEST CASES GO STRAIGHT INTO TEST MANAGEMENT
==================================================
When Test case generation finishes, the test cases must automatically become a project in Test management –
no manual export/upload.
1. On the generate form: a switch "When it's done, create a project in Test management" (ON by default) and
   a choice "New project" (default, name = the test design name, e.g. "Leave request") or "Add to an
   existing project" (pick from my projects).
2. When generation completes successfully, the backend creates it automatically in the SAME job (it's the
   5th stage of the progress screen, "Test management project"):
   - one project (or the chosen existing one);
   - one suite (or sub-suite – use Test management's existing structure) per scenario, named after it;
   - every test case with its ID, title, preconditions, steps, expected results, test data and priority
     exactly as generated – never shortened or reworded;
   - traceability kept: each test case keeps the requirement IDs it covers;
   - ALL the data produced is saved WITH the project (a full copy stored in the project's own data, not just
     a link to the test design – it must stay even if the test design is deleted): the requirements list,
     the business process flow, the traceability matrix, the scenarios, the source document(s) and the AI
     summary/notes the generation produced;
   - source shown on the project: "Generated from Leave_Request_BRS_v1.pdf on 19 Dec 2026, 07:26 SAST".
   Use the same services/code that Test management uses for an uploaded Excel, so the result behaves
   exactly like a normal project (run, evidence, reports, delete).
2B. On the project in Test management, add tabs (same look as the rest of the app) so all of it is visible
   at project level:
   - Test cases (as now).
   - Requirements: every requirement (ID, text, source page/section), with how many test cases cover it.
   - Business process flow: the same diagram as in Test case generation, rendered (zoom, pan, fit to
     screen), each step clickable to show its requirements and test cases; download as PNG/SVG/PDF.
   - Traceability matrix: requirements × test cases as an interactive table – search and filter, coverage %
     at the top, uncovered requirements highlighted, each test case showing its latest run status
     (Passed/Failed/Not run) so it doubles as a coverage-and-results view; click a cell to open the test
     case; download as Excel and PDF.
   - Source: the original document(s) to open/download, when and by whom it was generated, the model used.
   When test cases are added/edited/deleted by hand later, the matrix and requirement counts update
   automatically (a test case can be linked to requirements in its edit form). Projects that were NOT
   generated (uploaded Excel) show these tabs only if they have requirements, otherwise a short empty state
   explaining how to add them.
3. No duplicates: if generation is run again or continued, update the same project – add new test cases,
   update changed ones by test case ID, and never delete test cases that testers have already run or
   edited (mark them "Not in latest generation" instead). The requirements, flow and matrix are saved as a
   new VERSION each time (keep the previous versions, show "Version 2 – 19 Dec 2026, 08:10" with a version
   picker and what changed). Tell me what changed in a short summary.
4. When it's done: the progress screen shows "Project created in Test management – 21 test cases in 9 suites"
   with an "Open in Test management" button, and an in-app notification says the same.
5. If generation stopped or failed: nothing is created automatically; show a button "Create the project
   from what's done so far" (marked as partial).
6. If creating the project fails (e.g. a name clash or a save error), the generated test cases are NOT lost:
   show the reason and a "Try again" button; the test design stays available.
7. Owner checks: the project belongs to the user who generated it. Validation on the server.
8. Tests: generation (stub AI) → project created with the right suites, test cases, steps, expected
   results and requirement links, AND the project has the requirements, business process flow and
   traceability matrix (deleting the test design afterwards leaves them on the project); second run → same project updated, no duplicates, run test cases kept;
   failed generation → nothing auto-created, "from what's done" works; project-creation error → test
   design kept and retry works.
DONE when: generating from Leave_Request_BRS_v1.pdf ends with a ready Test management project I can open
and run straight away; on that project I can see the Requirements, the Business process flow diagram and the
Traceability matrix (with run status and Excel/PDF download); a second generation updates it without
duplicates and keeps the previous version of the flow and matrix; and all tests pass.

==================================================
ITEM 2 – QUICK FIX: build scripts by hand again
==================================================
On a script's SCRIPT tab the Data Sources, Test Files and Object Bank cards are on top and I can't find or
use the steps editor / "+ Add action".
- Find the cause (pushed down, hidden or broken – check console and server log) and tell me in simple words.
- Put the steps editor FIRST; Data Sources, Test Files and Object Bank below it as collapsed cards.
- A new empty script shows one step with a big "+ Add action" button.
- Add a real-browser UI test: new script → add step → Open URL, Fill (by Name), Click (by XPath), Is Visible
  → save → reload (still there) → run against the practice site → passes. Keep it in the full suite forever.
(The React upgrade in item 5 replaces this screen later, but I need to work now.)
DONE when: I can build and run a script by hand, and the new test passes.

==================================================
ITEM 3 – RUN BEHAVIOUR: 1-minute base wait, failed steps don't stop the run
==================================================
A. 1-minute base wait (BACKEND default)
- Every action and assertion ALWAYS gets 60,000 ms from the backend: one setting
  stepcraft.wait.base-ms=60000 in application.properties, read in one place (e.g. WaitPolicy). No other
  hard-coded timeouts.
- The card field is "Extra wait (ms)", default 0, help text "Added to the 1-minute default. Leave 0 for
  1 minute.", with a live "Total: 1 min 20 s". Effective wait = 60,000 + extra. Server accepts extra
  0–300,000 only.
- Applies to element actions, assertions (incl. NOT / Is Hidden), waits, getters, Open URL / page loads,
  frames, tabs, dialogs, downloads, and later API requests. NOT to Fixed Wait (an exact pause).
- Continue as soon as the element/condition is ready (Playwright auto-wait) – never sleep the full time.
- "Why it failed": "Waited 1 min 20 s (1 min default + 20 s extra) for … to be visible".
- Migrate existing scripts once: extra = max(0, old "Wait up to" − 60,000) (so 30,000 → 0, 120,000 → 60,000).
  Tell me how many actions changed per script.
- Remove any project-level "default wait" setting – the base is fixed on the backend.
B. A failed step does not stop the next step
- If an action fails, the rest of THAT step is skipped (unless Continue on failure) and the run continues
  with the NEXT step.
- Each step has "Stop the run if this step fails": OFF by default, ON by default for Setup steps (e.g. login).
- An action that needs a {{var.…}} that a failed/skipped action should have saved is "Blocked" (grey) with
  the reason – not a confusing failure.
- Summary per step: Passed / Failed / Soft-failed / Skipped / Blocked. Same rules per permutation.
DONE when: practice-site button appearing after 70 s passes with extra 20,000 and fails without it with
the 1-min message; an element after 20 s passes with extra 0; step 1 failing still runs steps 2 and 3; a
failing Setup step stops that permutation; a missing variable gives Blocked; old scripts migrated; all
samples and tests pass.

==================================================
ITEM 4 – PRODUCT RULES + REMOVE AZURE DEVOPS
==================================================
A. StepCraft is a script builder:
- "Write it myself" (manual) is the main way and the DEFAULT.
- "Upload a report" (TestFlow Report Steps PDF/JSON/HTML → UI script, Part 2E) and "Upload an API file"
  (OpenAPI/Swagger JSON or YAML, Postman → API scripts, Parts 2H–2I) are two EXTRA ways to create a script.
- After creation every script is a normal script (same editor, run, results). Nothing is centred on reports.
- These three choices appear after naming a new project, when a project has no scripts, and in every
  "+ New script" button/menu. No "Import from report" buttons anywhere else.
- Each script remembers how it was created (Manual / From report / From API file) – shown as a tag only.
B. Remove EVERYTHING about Azure DevOps from the whole project (I only used Azure DevOps to show you a look):
- the "Azure DevOps fields for the test case Excel (optional)" section in Test case generation, its
  fields, Azure-specific Excel columns, settings, export code, labels, help text, docs and tests.
- The test case Excel export keeps working without them.
- Search the code and docs for "azure", "devops", "ado" (case-insensitive) and show me the list of every
  place you changed, then the search again showing nothing is left.
DONE when: the search finds nothing; Test case generation and the Excel export still work; all tests pass.

==================================================
ITEM 5 – UPGRADE THE FRONT END TO REACT + MANTINE (use the template in frontend/)
==================================================
The current plain HTML/CSS/JS front end looks basic. Move the WHOLE front end to the starter template in
frontend/ (React 19 + Vite + TypeScript + Mantine 9 + Tabler icons + dnd-kit, self-hosted fonts). It already
contains the approved look: AppLayout (navy sidebar, project switcher, greeting top bar), ScriptsPage,
ScriptEditorPage (+ ActionEditor), CreateScriptPage, StatusBadge/OriginTag, RunBars, CategoryTile/Pill.
docs/design/template-*.png show how it must look.
Rules:
- Colours, fonts, radius and shadows ONLY in frontend/src/theme.ts and frontend/src/styles.css. Reuse the
  template components – don't restyle per page. Keep the hard-coded-colour test (pointing at frontend/).
- Backend, endpoints, data files and behaviour don't change – only the front end moves.
- Do it in stages R0–R5, each its own session and commit. The app must work after every stage.

R0 – Set up: read frontend/README.md and run the template. Maven builds the front end too
(frontend-maven-plugin with its own Node, so `mvn -DskipTests package` still makes ONE jar), copies
frontend/dist into the jar's static folder, and Spring Boot serves index.html for app routes (e.g.
/scripts/123) but never for /api/**. Vite proxies /api to :8080 in dev. .gitignore frontend/node_modules and
frontend/dist. Write frontend/src/api/*.ts calls for the existing endpoints and map the real JSON to
api/types.ts (extend as needed); mock.ts stays only for the template demo.
DONE when: one jar contains the new front end; the old UI still works at its old address meanwhile.

R1 – Use the new StepCraft logo everywhere (frontend/src/components/Logo.tsx: blue tile with a staircase that
ends in a tick, two-tone "StepCraft" wordmark; favicon in frontend/public/favicon.svg) – replace every old
logo/icon, the browser tab icon, the login page and the jar's static favicon.
Shell + Scripts page + Create script (3 ways from item 4) on real data: projects, scripts, how
created, last 10 runs, Run / Run all. Upload a report / Upload an API file open their imports, or show
"Coming soon" (disabled) if not built yet.
DONE when: I can switch projects, see my scripts with correct last-10-runs, run one, and create an empty
script that opens in the editor.

R2 – Script editor (most important). Layout = frontend/src/pages/ScriptEditorPage.tsx and
docs/design/template-editor.png (soft raised cards like Tonic, in TestFlow blue, Poppins headings): header
card (icon, name, ACTIVE, version pill, how created, linked test case, Back, Overview, Dry run, Run); pill
tabs SCRIPT • SETTINGS • RESULTS; the 3 cards Data sources / Object Bank / Test files; steps as a horizontal
stepper (number, WEB UI / API / SETUP pill, name, disabled steps struck through) with "Add step" menu (Web UI
step, API step, Import step, Use a shared step); the selected step with DETAILS • VARIABLES and sections
1 Overview (name, description, stop the run if this step fails), 2 Browser (browser, window size, session),
3 Actions (count) – every action a full card (drag handle, number, type dropdown, category pill, move/
duplicate/disable/delete, collapse, italic plain-English description, HOW & WHERE TO FIND with locator type +
value + live match, the action's fields, EXTRA WAIT with total, SAVE RESULT AS, Continue on failure, Soft for
assertions); and the "Add an action" palette (search + 12 groups: Go to a page, Interact with something,
Check something, Get data, Tables, Handle popups, Wait & more, Data & math, Stop & exit, If/Else, For each,
While – each opens its actions; show groups whose actions don't exist yet as "Coming soon").
Steps + Setup steps, add/rename/delete/reorder steps, add/insert
actions, drag-and-drop with keyboard support, move/duplicate/disable/delete, ONE action expanded at a time.
ActionEditor supports EVERY action type with all parts: grouped searchable type dropdown; HOW & WHERE TO FIND
with all locator types incl. From Object Bank, Test locator, Refine, Save to Object Bank; each action's own
fields with required marks; Extra wait with live total (item 3); Save as variable; NOT + custom message +
Soft on assertions; Continue on failure; "{{" variable suggestions; validation messages. A plain-English
sentence for every action type on its row. Tabs: Flow, Data (Request/Expected Data, CSV import/export),
Variables, Runs, Settings. Dry run, Run, Run this step, Run from here, run options. Unsaved-changes warning.
DONE when: I can build the "Leave request" sample by hand from empty, save, reload, run it green; a test
opens and saves every action type in ActionEditor; drag-and-drop works by mouse and keyboard.

R3 – Run results + live run, Overview, Object Bank, Test files, Data, Settings, and the report-import
review screen (Part 2E, if built) – all with the template components. Results keep: status headline,
status bar with counts, permutation pills, steps with Passed/Failed/Soft-failed/Skipped/Blocked ("ran
anyway"), failed action with Why it failed (total wait), screenshot, locator, data used, Re-run failed, Run
from here, Open in editor.
DONE when: every StepCraft screen is on the new front end and matches the template look.

R4 – Test management and Test case generation moved into the same shell and components (no feature
changes – including the project tabs from item 1B: Requirements, Business process flow, Traceability matrix,
Source; Azure DevOps already gone; the item 1 fix and its messages shown in the new style).
Test case generation progress MUST use frontend/src/pages/GenerationPage.tsx (see
docs/design/template-generation.png) instead of the old bar-and-text screen:
- progress ring with %, a "Live" dot (or "Paused – your work so far is kept"), the current activity as a
  headline (e.g. Writing test cases for "Leave balance is checked"…);
- counters: requirements found, scenarios finished x/y, test cases written, elapsed time;
- the 5 stages as a connected pipeline (Reading documents → Business process flow → Traceability matrix →
  Test case designs → Test management project, from item 1B): done = green check, current = blue with spinner and moving connector, next = grey;
- a Groq free-plan wait shown as an amber countdown ("Pausing 15s for the AI's free-plan limit – it carries
  on by itself"), and the item 1 retries shown as "Retrying part 2 in smaller pieces (attempt 2 of 3)";
- "Being written right now": one card per scenario – finished cases appear one by one with a tick, the
  scenario being written has a shimmer line, queued scenarios are grey;
- Pause / Continue generating, and the friendly error from item 1 in the same card if it really fails;
- Backend: the generation job status endpoint (or the existing live-updates channel) must provide stage,
  percent, current scenario name, counts, scenario list with finished test case titles, wait seconds left,
  retry attempt, paused/failed state. Replace useGeneration() in GenerationPage.tsx with it (poll every 2 s
  if there is no live channel). All animations switch off with "reduce motion".
DONE when: every page of the app uses the new front end, and generating test cases for
Leave_Request_BRS_v1.pdf shows the live progress screen updating by itself until it finishes.

R5 – Delete the old front end and anything only it used; update UI tests to the new screens (same
coverage – list changes); lazy-load routes so the first page loads fast; check WCAG AA contrast, focus
rings, keyboard use, phone width 390 px with no sideways scrolling, no console errors.
DONE when: one jar, one front end, all tests pass, screens match docs/design/template-*.png.

==================================================
ITEM 6 – CONTINUE THE PHASE 2 PARTS STILL OPEN (in the new front end)
==================================================
Continue with the parts in docs/STEPCRAFT_PHASE2.md that are not done yet, in their order (Part 2E report
import if not finished, then the add-on parts 2G every UI action, 2H API actions, 2I API scripts from
JSON/YAML). Build all their screens with the React + Mantine template components, and follow every decision
in this file (manual is default, 1-minute base wait + extra wait, failed steps don't stop the run, no Azure
DevOps, report and API files are extra ways to create a script).
```
