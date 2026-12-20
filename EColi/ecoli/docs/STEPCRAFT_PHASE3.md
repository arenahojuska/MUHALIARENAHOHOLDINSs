StepCraft – PHASE 3 (import any test steps, logic and reuse, reports and evidence, suites and scheduling)

StepCraft Phases 1 and 2 are done and tested inside AJM Holdings. This prompt is for PHASE 3. It is split
into six parts (3A–3F). Build ONE part per session, in order, and stop at the end of each part. I will start
a new chat for each part.

==================================================
0. FIRST TIME ONLY (in the session for Part 3A)
==================================================
- Save this whole prompt as docs/STEPCRAFT_PHASE3.md, next to docs/STEPCRAFT_SPEC.md and
  docs/STEPCRAFT_PHASE2.md.
- Every later session starts with: "Read docs/STEPCRAFT_SPEC.md, docs/STEPCRAFT_PHASE2.md and
  docs/STEPCRAFT_PHASE3.md. Parts … are done. Do Part …". Before you start a part, check in the code which
  parts are really done.

==================================================
A. HOW WE WILL WORK (same as Phase 2)
==================================================
1. At the start of each part: read the docs and only the code you need, then give me a short plan (what
   you'll build, files you'll create or change, anything unclear). Wait for my "go".
2. Build in small working pieces. Test properly in a real browser against the practice site / practice API –
   don't assume something works.
3. Never break what already works: Test management, Test case generation, all of StepCraft Phases 1–2
   (including report import, API testing, run behaviour and the TestFlow blue theme). Older saved scripts
   must still open and run unchanged.
4. Keep it efficient: read only the files you need, run only related tests while working, the full suite
   once at the end. Keep updates short.
5. At the end of each part: go through its "DONE when" list (pass / fail), give me simple steps to test it
   myself, remind me to commit from inside the ecoli folder only:
     git add .   then   git commit -m "StepCraft Phase 3 – Part 3X done"
   Then stop and wait.
6. If anything is unclear or contradicts the docs, ask me. Simple English – I am a QA tester, not a
   full-time developer. Windows commands when I need to run something.
7. Same tech: the existing Java/Spring Boot app, plain HTML/CSS/JS, JSON files in the data folder,
   Playwright for Java, the run queue and live updates. No new database, Redis, Docker or framework. Don't
   touch the deploy folder (no AWS yet). No new libraries unless a part says so – ask me first if you think
   one is truly needed.

==================================================
B. RULES THAT STILL APPLY (and to everything new)
==================================================
- R1–R4 from Phase 2 (locators in every element action with all locator types; every card has all its
  parts; local time with zone name; validation on browser AND server; owner checks on every endpoint).
- Run behaviour: default auto-wait 60,000 ms (project setting), a failed step doesn't stop the next step,
  setup steps can stop the run, Blocked for missing variables.
- TestFlow blue theme from theme.css – no hard-coded colours.
- The AI is the SAME one used for Test case generation (same service, provider, key, settings). No new AI
  provider.
- Locator rules for anything StepCraft generates itself: prefer test id → stable id → name → role + name →
  label → placeholder → text; never a class; never an auto-generated value; short; must match exactly one
  element.

==================================================
C. DECISIONS FOR PHASE 3
==================================================
- Still NO environments and secrets. Base URLs and logins are normal variables/data.
- New variable types (in addition to request_data, expected_data, var):
    {{loop.index}}, {{loop.item}}, {{loop.row.<Column>}}  – inside loops (3B)
    {{param.<Name>}}                                    – inside shared steps (3B)
- Notifications are inside the app only (no email, no Slack, no SMS) in this phase.
- Scheduled runs only happen while the app is running on this computer. Say so clearly on the schedule
  screen ("Runs only while StepCraft is running").
- Default parallel runs: 2 (this PC has 8 GB RAM). Max set in project settings (1–6) with a warning above 3.

==================================================
PART 3A – TURN ANY TEST STEPS INTO A SCRIPT (AI + FIND ELEMENTS ON THE LIVE SITE)
==================================================
Goal: test steps written by anyone (no XPaths) become a StepCraft script. The AI understands the steps, and
StepCraft finds the right elements on the real website.

Build:
1. Inputs ("Import test steps" on the project page):
   - Files: PDF, Word (.docx), Excel (.xlsx) and CSV – reuse the readers Test case generation already uses.
   - Paste text.
   - Test cases already in Test management: pick one or many (searchable). This also adds an "Automate"
     button on a test case in Test management.
   - Max 20 MB / 60 pages. Clear messages for scans with no text, empty files and wrong types.
2. Understanding the steps (AI, fixed JSON schema, validated by code):
   - Split into test cases → for each: title, preconditions, steps, expected results, test data.
   - Each step becomes one or more StepCraft actions chosen ONLY from our action catalogue
     (docs/STEPCRAFT_ACTION_COVERAGE.md): e.g. "Enter username admin" → Fill with value "admin";
     "Click Login" → Click; "Select Annual leave" → Select Option; "Verify the dashboard shows" → assertion.
   - Expected results become assertions (Is Visible, Has Text, URL Contains…). Unsure ones are "Suggested"
     and unticked.
   - Values in the document are copied exactly. Missing values become Request Data columns with an empty
     value marked Needs review – never invented.
   - Code checks every action type and field exists before going on.
3. Finding the elements (Playwright, on the real site):
   - The tester gives the start URL and how to get past login: none / run the Setup steps of an existing
     script / a saved login (from 3E, once it exists).
   - Discovery mode opens the site and walks the steps IN ORDER, like a careful tester:
     a. reads the page's accessible elements (role, accessible name, label, placeholder, test id, id, name,
        visible text) – not raw HTML, to keep it small;
     b. the AI picks which element matches the step's words; the CODE builds the locator with the rules in B
        and checks it matches exactly one element;
     c. it performs the action with the test data so the next page appears, and takes a screenshot with the
        element boxed.
   - Confidence per locator: High (unique test id / label / name match), Medium, Low. Low or no match →
     Needs review, with the top 3 candidates to pick from in the review screen.
   - Safety: before an action that looks destructive or final (Delete, Remove, Pay, Submit order, Send,
     Transfer, Confirm purchase…), pause discovery and ask in the UI "Perform this action on <site>?"
     (Yes / Skip – keep finding elements without clicking). A "Find only, don't click anything" mode
     reads just the start page.
   - If a step can't be found (page didn't load, element missing), stop discovery there, keep everything
     found so far, and mark the rest Needs review.
4. Review screen (same style as 2E): test case → step → actions, each with its locator, confidence,
   screenshot, value and warnings; edit with normal cards; Test locator; pick from candidates; Create
   script(s) / Cancel (saves nothing). One script per test case (default) or all in one script.
5. Traceability: each created script is linked to its source test case(s) in Test management. The test case
   shows "Automated in <script>" and the last automated run result (Passed / Failed, date). The script shows
   the test case ID(s).
6. If the AI is unavailable, this import can't work (it needs the AI to understand free text): show a clear
   message with Try again. Nothing is saved.
7. Practice: docs/samples/manual-test-cases.docx and .xlsx with 5 written test cases for the practice site
   (login, leave request, employee search, table sort, file upload) – no locators in them.

Part 3A is DONE when:
1. Importing manual-test-cases.docx against the practice site creates 5 scripts where at least 90% of the
   actions have High/Medium locators, and the scripts run green after reviewing only the Needs review items.
2. The same from .xlsx, from pasted text and from test cases picked in Test management.
3. Destructive actions pause discovery and ask; "Find only" mode clicks nothing.
4. Missing values become Request Data columns marked Needs review – nothing invented (checked by a test).
5. Scripts and test cases are linked both ways, and the test case shows the last automated result.
6. No generated locator uses a class or an auto-generated value (checked by a test).
7. Everything from Phases 1–2 still passes.

==================================================
PART 3B – LOGIC AND REUSE (IF/ELSE, LOOPS, SHARED STEPS)
==================================================
Build:
1. If / Else If / Else blocks inside a step (nest up to 3 levels). Conditions:
   - element exists / is visible / is enabled / is checked (with its own short wait, default 5,000 ms so a
     missing optional element doesn't wait 60 s)
   - element text equals / contains / matches regex
   - variable equals / not equals / contains / is empty / matches regex; number >, <, between
   - last API status equals / is class (2xx…); URL contains; page title contains
   - combine with AND / OR; NOT on each condition
2. Loops:
   - Repeat N times
   - For each row of a table on the page (uses the 2D table logic): {{loop.row.<Header>}}, {{loop.index}}
   - For each item of a list variable (e.g. from Get All Texts): {{loop.item}}, {{loop.index}}
   - For each Request Data row inside one run (when the tester wants a loop instead of permutations)
   - While condition is true – MUST have "max repeats" (default 50) so it can never run forever
   - Break and Continue actions
3. Shared steps (reusable blocks), per project:
   - Create from scratch or "Make shared" from selected actions.
   - Parameters (inputs) with names and defaults, used as {{param.Name}}; outputs = variables it saves.
   - "Call Shared Step" action: pick by name (searchable), fill parameters.
   - Editing a shared step changes it everywhere. "Used in N scripts" with the list. Can't delete when used.
   - Shared steps can call shared steps (max depth 3, no calling itself directly or indirectly – check on
     save).
4. Action groups: select actions → "Group" with a name ("Fill address"), collapse/expand. Visual only – no
   effect on running.
5. Editor: blocks are shown indented with a coloured left guide (theme variables), drag to move actions in or
   out of blocks, the VARIABLES tab shows loop.* and param.* where they are valid, and the "{{" suggestions
   only offer what is valid at that point.
6. Results: show which branch ran ("If: condition true → 3 actions"), each loop iteration
   ("Iteration 3 of 5 – Failed"), and shared step calls expanded underneath. Run this step / Run from here
   inside a block start at the beginning of the outermost block that contains the action, and say so.
7. Practice site: a page where an optional cookie banner appears randomly, a list of orders with a
   "Load more" button, and a table where some rows need approving.
8. Samples: "If/else – cookie banner", "Loop – approve rows", "Shared step – login", "While – load more".

Part 3B is DONE when:
1. "If/else – cookie banner" passes whether the banner shows or not (run it 5 times).
2. "Loop – approve rows" approves exactly the rows that need it, with each iteration in the results.
3. A While loop stops at its max repeats with a clear message; Break/Continue work.
4. Changing a shared step changes every script that uses it; a shared step in use can't be deleted; a
   recursive call is refused on save.
5. Old scripts without blocks run exactly as before.
6. Everything from Phases 1–2 and 3A still passes.

==================================================
PART 3C – REPORTS AND EVIDENCE
==================================================
Build:
1. Run report, one click from any run:
   - HTML: one self-contained file (images embedded), TestFlow blue, similar to the TestFlow Report Steps
     report style: summary (status, pass rate, duration, browser, OS, base URL, who ran it, local time with
     zone), a chart per status, permutations, steps, actions with screenshots, values used, "Why it failed",
     API request/response for API actions, links to video and trace. Search and status filters.
   - PDF: the same content via print styles (Chromium print to PDF).
   - Suite report (after 3D): one report for the whole suite with a section per script.
2. Exports for other tools: JUnit XML (one testcase per permutation, failures with messages), CSV (one row per
   action), JSON (full results).
3. Video: per run option Off / On failure only (default) / Always (Playwright recordVideo). Shown in the
   results with a player, jumps to the time of a failed action.
4. Trace: Off / On failure only (default) / Always (Playwright tracing with screenshots, snapshots and
   sources). "Download trace" button with the instruction to open it at trace.playwright.dev (opened in the
   browser – the file isn't uploaded anywhere) or with the Playwright trace viewer.
5. Visual comparison – new assertion "Matches Screenshot" (page, full page or element):
   - first run saves the baseline (per browser and window size); later runs compare pixel by pixel in Java
     (no new library), with a tolerance % (default 0.2%) and masked areas (pick elements to ignore, e.g.
     dates, adverts);
   - on failure: baseline, actual and a diff image highlighting changes, side by side;
   - "Accept as new baseline" button (owner only) with history of baselines.
6. Evidence for Test management: on a run, "Attach evidence to linked test cases" adds the run report and
   screenshots to the linked test case(s) (from 3A), with the run status.
7. Storage: everything in the data folder per run. Project settings: keep the last N runs (default 50) and/or
   max size (default 5 GB) – older videos/traces deleted first, then screenshots, never the summary.
   Show storage used per project.

Part 3C is DONE when:
1. HTML and PDF reports open and show everything listed, including a failed action with its screenshot and
   reason, and an API action with request/response.
2. JUnit XML is valid (checked by a test parsing it), CSV and JSON export work.
3. Video "on failure" is kept only for failed runs and jumps to the failure; trace downloads and opens.
4. Matches Screenshot passes on an unchanged page, fails with a diff image when the practice site changes a
   colour/text, ignores masked areas, and "Accept as new baseline" makes it pass again.
5. Evidence is attached to linked test cases.
6. Cleanup removes old videos/traces first and never breaks the run history.
7. Everything from Phases 1–2, 3A and 3B still passes.

==================================================
PART 3D – SUITES, PARALLEL RUNS, SCHEDULES, RETRIES AND FLAKY TESTS
==================================================
Build:
1. Suites, per project: name, ordered list of scripts (drag to reorder, add/remove), per-script options
   (which permutations, skip), suite options (browser(s) – from 3E, screenshot/video/trace mode, retries,
   parallel on/off). Run suite → suite results page with every script's status, totals, duration and the
   suite report (3C).
2. Parallel runs: scripts in a suite (and runs from different users) run at the same time up to the project
   limit (section C), each in its own browser context. The run queue shows Running / Waiting. Scripts marked
   "Must run alone" are never run in parallel with others.
3. Schedules for scripts and suites: daily at a time, weekdays only, chosen days, every N hours, or once at a
   date/time; local time with zone name; shows the next 5 run times; pause/resume; "If a run was missed
   because the app was off: run it when the app starts" (on/off, default off); schedule history.
4. Retries: 0–3 automatic retries of a failed script (suite and schedule setting, default 0). A script that
   fails then passes on retry is marked "Flaky" (amber), and both attempts are kept in the results.
5. Flaky tests: per script, pass rate and flaky count over the last 20 runs; a "Flaky tests" list (worst
   first); "Quarantine" a script – it still runs but doesn't make the suite fail, and is clearly labelled.
6. Dashboard (project page): last runs, pass rate trend (last 30 days), suites with status, top flaky
   scripts, next scheduled runs, running/waiting queue.
7. In-app notifications (bell icon): scheduled run finished / failed, suite finished, became flaky. Mark as
   read. Owner checks.

Part 3D is DONE when:
1. A suite of 6 sample scripts runs with 2 in parallel, with correct totals and a suite report.
2. A schedule runs a suite at the set time (test with "once in 2 minutes"), shows in history and notifies.
3. A script that fails once then passes on retry is marked Flaky; quarantine stops it failing the suite.
4. The flaky list and the dashboard show correct numbers (checked against stored runs by a test).
5. "Must run alone" scripts never overlap with others.
6. Everything from Phases 1–2 and 3A–3C still passes.

==================================================
PART 3E – SAVED LOGINS AND OTHER BROWSERS
==================================================
Build:
1. Saved logins (per project): "Save login" runs a chosen login script (or the Setup steps of a script) and
   stores the browser state (cookies and local storage) under a name, e.g. "Admin user".
   - A script, suite or schedule can "Start logged in as <saved login>" – it skips the login steps.
   - If the site shows the login page anyway (session expired), StepCraft re-runs the login script once,
     saves the new state and continues; if that fails, the run fails with a clear message.
   - Saved logins are stored in the data folder with owner checks, shown with "last refreshed", and can be
     refreshed or deleted. Warn: "This contains a real session – don't share the data folder". Make sure the
     data folder is in .gitignore.
2. Other browsers: Chromium (default), Firefox and WebKit (Safari's engine), chosen per run, suite or
   schedule; "Run on all 3" runs once per browser with results side by side. Install the extra browsers on
   first use with a clear progress message (Playwright for Java downloads them). Visual baselines (3C) are
   kept per browser. Note in the UI that WebKit on Windows is close to, but not exactly, Safari on a Mac.
3. Practice site and samples: "Saved login – admin", and a sample suite run on all 3 browsers.

Part 3E is DONE when:
1. A script starts logged in from a saved login without running login steps.
2. An expired session (practice site: a "log everyone out" button) is refreshed automatically once.
3. The sample suite passes on Chromium, Firefox and WebKit, with results per browser.
4. Saved logins are never committed to git (checked), and another user can't see or use mine.
5. Everything from Phases 1–2 and 3A–3D still passes.

==================================================
PART 3F – FINAL CHECK
==================================================
1. Run every Phase 1, 2 and 3 sample script and suite; all behave as described.
2. Full test suite passes.
3. Phone width (390 px) with no sideways scrolling on every new screen; TestFlow blue everywhere
   (hard-coded-colour test passes); owner checks on every new endpoint (another user sees nothing).
4. Performance: a 100-script suite queues and runs with the parallel limit without the app slowing down;
   the dashboard loads in under 2 seconds with 1,000 stored runs.
5. Update docs/STEPCRAFT_ACTION_COVERAGE.md with the new actions and blocks.
6. A short Phase 3 summary: what was built, what couldn't be done and why, and what I should test by hand.

Part 3F is DONE when all six points above pass.

==================================================
OUT OF SCOPE FOR PHASE 3 (do NOT build)
==================================================
Environments and secrets; AWS, S3 and any cloud hosting; CI/CD integrations, a REST API for StepCraft and
webhooks; email / Slack / SMS notifications; device emulation (phones, touch gestures, geolocation, timezone,
fake clock); network mocking; mobile apps; performance/load testing; .spec.ts or code export; GraphQL,
SOAP/WSDL, gRPC, WebSockets; a new or second AI provider.
Design the code so these can be added later without rewriting what exists.

==================================================
START (Part 3A)
==================================================
Save this prompt as docs/STEPCRAFT_PHASE3.md, then read docs/STEPCRAFT_SPEC.md, docs/STEPCRAFT_PHASE2.md
and the code you need for Part 3A, and give me your plan for Part 3A. Do not write code until I say "go".
