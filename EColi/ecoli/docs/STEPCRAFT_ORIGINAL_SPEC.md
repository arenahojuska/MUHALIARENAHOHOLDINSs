I want you to build a project with me called "StepCraft": a no-code test automation tool for manual testers.

Testers build automated tests by FILLING IN FORMS – they never write code. Behind the scenes, Playwright runs the tests, takes a screenshot after every action, and explains in plain English why anything failed.

For now we focus ONLY on Phase 0 (setup), Phase 1 and Phase 2, described in full below. Do not build anything from the "OUT OF SCOPE FOR NOW" list at the end.

==================================================
A. HOW WE WILL WORK
==================================================
1. Build ONE phase at a time, in this order: Phase 0 → Phase 1 → Phase 2. Never start the next phase until I say "go to the next phase".
2. At the start of each phase, give me a short plan: what you will build, which files you will create or change, and anything I need to install or set up.
3. Build in small working pieces. After each piece, make sure the app still starts.
4. At the end of each phase:
   - Go through that phase's "DONE when" checklist and tell me which items pass.
   - Give me simple step-by-step instructions to test it myself (what to click, what I should see).
   - Remind me to commit to Git (e.g. git commit -m "Phase 1 done").
   - Stop and wait for my feedback.
5. When I report a bug: fix it, explain in one or two lines what was wrong, and tell me how to re-test.
6. Save this whole prompt in the project as docs/SPEC.md during Phase 0, and follow it. If anything is unclear or contradicts itself, ask me instead of guessing.
7. Use simple English. I am a QA tester, not a full-time developer.
8. Never break something that already works. Before saying a phase is done, re-run all earlier sample scripts.

My setup: Windows PC, VS Code, project folder C:\Projects\StepCraft. I will install Node.js 20+, Docker Desktop and Git – tell me how to check each one is installed correctly.

==================================================
B. TECH STACK
==================================================
- Frontend: React + TypeScript (Vite), Tailwind CSS
- Backend API: Node.js + TypeScript (Express)
- Test runner: Playwright (latest stable), Chromium only for now (Firefox and WebKit later), running in a separate WORKER process
- Database: PostgreSQL via Prisma (runs in Docker)
- Job queue: Redis + BullMQ – the API puts a run on the queue, the worker picks it up
- Live updates: WebSockets (or Server-Sent Events) – the API pushes run progress and screenshots to the browser as they happen
- File storage: a small storage layer (save, read, delete, get URL) with a "local" driver that saves to /storage on disk. Write it so an "s3" driver can be added later without changing other code.
- All settings in environment variables (.env file; provide .env.example with a comment for each variable). Nothing hard-coded.
- Docker: docker-compose.yml starts web, api, worker, postgres and redis with one command: docker compose up. The worker image is based on the official Playwright Docker image so the browser is included.
- README.md: how to start on Windows with Docker Desktop, how to run without Docker during development, and how to reset the database.

Folder structure:
/apps/web         React frontend
/apps/api         Express API
/apps/worker      Playwright worker
/packages/shared  shared TypeScript types (action definitions, statuses, etc.)
/practice-site    the local practice web page (section L)
/storage          screenshots and uploaded files (git-ignored)
/docs             SPEC.md

==================================================
C. DATA MODEL
==================================================
Project → Automation Script → Steps → Actions

- Project: id, name, description, created date
- Automation Script: id, project, name, description, status (Active / Inactive), created/updated date
- Step: id, script, order number, name (e.g. "Login", "Mouse actions"), description, type (Web UI), enabled/disabled, "setup step" flag (a setup step runs first automatically when the tester runs a later step on its own), browser settings (viewport width/height, headless on/off)
- Action: id, step, order number, action type, description (optional), fields (JSON – depends on the action type), enabled/disabled, "continue on failure" flag
- Object Bank Item (per project): id, name, locator (same structure as an action's locator), description
- Test File (per script): id, file name, size, stored path
- Data Source (per script): Request Data table and Expected Data table – column names + rows. Row N of Request Data and row N of Expected Data together form permutation N.
- Environment (per project): name (e.g. DEV, SIT, UAT) + list of variables (name, value, secret yes/no)
- Run: id, script, started by, start time, end time, status (Queued / Running / Passed / Failed / Cancelled), environment, scope (whole script / one step / from an action), list of permutations run
- Action Result: id, run, permutation number, step, action, status (Waiting / Running / Passed / Failed / Soft-failed / Skipped / Cancelled), start time, duration, extracted value, screenshot path(s), failure details (JSON – see section J)

==================================================
D. PAGES (UI)
==================================================
Design: clean, modern, light theme, purple as the main colour (#9404C3), white cards with soft shadows, lots of space. All times shown in the user's local time zone with the zone name (e.g. 14:28 SAST).

1. Dashboard: list of projects (cards), "New project" button, recent runs with status, pass/fail counts.
2. Project page: list of scripts (name, status, last run result, last run time), "New script" button; tabs or cards for Object Bank and Environments (Phase 2).
3. Script page:
   - Header: script name, status badge (Active/Inactive), buttons Back, Run (purple, with a small dropdown – see section I)
   - Tabs: SCRIPT / SETTINGS / RESULTS
   - SCRIPT tab: cards at the top for Data Sources, Object Bank and Test Files (Phase 2 – in Phase 1 show them as "coming soon"); below, the steps shown as a horizontal flow of numbered circles with the step name under each, and an "Add step" button at the end. Clicking a step opens the Step editor.
   - SETTINGS tab: default timeout (ms), screenshot mode ("after each action" or "before and after each action"), headless on/off.
   - RESULTS tab: list of runs (date/time, who, status, duration, pass rate). Clicking a run opens the Run view.
4. Step editor (opens from a step):
   - Header: step type badge (WEB UI), "Step N: <name>", buttons "Run this step" (Phase 2) and "Back to script"
   - Tabs: DETAILS / VARIABLES (VARIABLES tab in Phase 2)
   - DETAILS tab has three collapsible sections:
     1. Overview – step name, description, enabled on/off, setup step on/off
     2. Browser – viewport width/height, headless on/off
     3. Actions – the list of actions with a count badge. Each action is a card showing: drag handle, number, action type dropdown, coloured category tag, description field, the action's fields, and icons for move up, move down, duplicate, disable, delete. "Add an action" at the bottom.
5. Action editor (inside the action card):
   - Action type: a searchable dropdown grouped by category; each category has its own coloured tag (e.g. Pages & URLs = green, Clicks & Mouse = blue, Keyboard & Forms = orange, Read from Page = teal, Verify = purple, Waits = grey).
   - Under the dropdown: a one-line help text explaining what the action does.
   - Then only the fields for that action type. Required fields have a red dot.
   - "Run from here" link (Phase 2).
6. Run view (live and after the run) – see section I and J.

==================================================
E. LOCATORS
==================================================
Every action that targets an element has a Locator section with:
- Locator type (dropdown):
  - Role (Playwright getByRole) → role dropdown (button, link, textbox, checkbox, radio, combobox, heading, row, cell, tab, dialog, etc.) + accessible name + "exact match" on/off
  - Text (getByText) → text + exact on/off
  - Label (getByLabel)
  - Placeholder (getByPlaceholder)
  - Alt text (getByAltText)
  - Title (getByTitle)
  - Test ID (getByTestId)
  - CSS
  - XPath
  - ID (converted to #id)
  - From Object Bank (Phase 2) → pick a saved locator by name
- Locator value (required)
- Optional refinements (collapsed by default):
  - Pick: all / first / last / nth (index)
  - Filter: "has text", "has not text"
  - Inside iFrame (Phase 2): frame locator
- Syntax check when saving (e.g. broken XPath quotes, invalid CSS) with a clear message.
- "Test locator" button: opens the page in a background browser at the current point and shows how many elements match (and a small screenshot with the matches highlighted). If it can't reach the right page, say so clearly.

==================================================
F. PHASE 1 ACTIONS
==================================================
Every element action has "Wait up to" (default from Settings, normally 30 000 ms; min 100 ms; max 300 000 ms).
Every "Get" action has "Save as variable" (variable name) – in Phase 1 the value is stored and shown in the results; using variables in later actions comes in Phase 2.

Pages & URLs
- Open URL – URL (required), wait until (load / domcontentloaded / networkidle / commit)
- Go Back, Go Forward, Reload
- Get Page Title, Get Current URL

Clicks & Mouse
- Click – locator; button (left/right/middle); click count; modifiers (Ctrl/Shift/Alt/Meta); position x/y (optional); force (on/off)
- Double Click, Right Click, Hover, Focus
- Scroll Element into View – locator
- Scroll Page – direction (up/down/to top/to bottom), amount (px). MUST check that the page actually moved; if the scroll position did not change, the action FAILS with "Scroll did not move the page".

Keyboard & Forms
- Fill – locator, text (replaces the existing value)
- Type Slowly – locator, text, delay per key (ms)
- Clear – locator
- Press Key – locator (optional), key or shortcut (e.g. Enter, Tab, Control+A)
- Check, Uncheck – locator
- Select Option – locator, select by (label / value / index), value(s)
- Upload File – locator, file (Phase 1: path inside /practice-site/files; Phase 2: from Test Files)

Read from Page
- Get Text (inner text), Get Input Value, Get Attribute (attribute name), Get CSS Property (property name), Get Element Count

Waits
- Wait for Element – locator, state (visible / hidden / attached / detached)
- Wait for URL – URL or pattern
- Wait (fixed time, ms) – show a warning under it: "Fixed waits slow tests down. Prefer Wait for Element."

==================================================
G. PHASE 1 ASSERTIONS (Verify)
==================================================
All assertions use Playwright web-first assertions: they retry automatically until they pass or the timeout ends.
Every assertion has: NOT toggle (negate), Timeout (ms), Custom failure message (optional).

- Is Visible (toBeVisible)
- Is Hidden (toBeHidden)
- Is Enabled (toBeEnabled)
- Is Disabled (toBeDisabled)
- Is Checked (toBeChecked)
- Is Empty (toBeEmpty)
- Text Equals (toHaveText) – options: exact / ignore case / normalise spaces / regex
- Text Contains (toContainText)
- Value Equals (toHaveValue)
- Count Equals (toHaveCount)
- Has Attribute (toHaveAttribute) – name + optional value
- Title Equals (toHaveTitle) – text or regex
- URL Equals (toHaveURL) – text or regex

==================================================
H. PHASE 2 ADDITIONS
==================================================
H1. Variables
- Syntax: {{request_data.Name}}, {{expected_data.Name}}, {{var.Name}} (saved with "Save as variable"), {{env.Name}} (environment), {{secret.Name}} (secret environment variable)
- Can be used in ANY text field, including locator values and URLs.
- While typing "{{" in a field, show suggestions of available variables.
- VARIABLES tab in the Step editor: every variable USED in the step (and where) and every variable SAVED in the step (by which action).
- Before a run starts, check that every variable used exists. If one is missing, do NOT start; show exactly which step, action, field and variable name is missing.
- Secrets are shown as ******** everywhere: UI, logs, results, error messages.

H2. Environments
- Per project: DEV, SIT, UAT, etc., each with its own variable values.
- Choose the environment in the Run dropdown. The chosen environment is saved on the run.

H3. Data Sources (permutations)
- Request Data and Expected Data tables on the SCRIPT tab: add/rename/delete columns, add/edit/delete/reorder rows, import and export CSV.
- Row N of both tables = permutation N.
- One run executes the whole script once per permutation (in order).
- Results are grouped by permutation (e.g. "Permutation 2 of 3 – Failed") and each permutation shows which data it used.
- In the Run dropdown the tester can choose "All permutations" or tick specific rows.

H4. Object Bank
- Per project: save named locators (name, locator, description), edit, delete.
- "Save to Object Bank" button on any action's locator.
- In an action, choose "From Object Bank" and pick by name.
- Changing an Object Bank item changes it in every action that uses it. Show "Used in N actions" on each item, and do not allow deleting an item that is in use (show where it is used).

H5. Test Files
- Upload files per script (max 20 MB each), list, delete.
- Upload File action chooses from Test Files.

H6. More actions
Clicks & Mouse: Tap, Blur, Drag and Drop (to element or to x/y), Mouse Move / Mouse Down / Mouse Up (x/y), Mouse Wheel (delta x/y)
Keyboard & Forms: Key Down, Key Up, Insert Text, Set Checked (true/false), Clear Uploaded Files, Copy / Paste (clipboard)
Read from Page: Get Text Content, Get All Texts (list), Get Bounding Box, Get Page HTML
Dialogs (alerts, confirms, prompts):
- Accept Dialog (optional prompt text – it must TYPE the text AND submit it), Dismiss Dialog, Get Dialog Text, "Auto-handle dialogs for this step" (accept or dismiss).
- If a dialog opens and nothing handles it, the action fails with "A dialog was open: '<dialog text>'. Add Accept Dialog or Dismiss Dialog."
Frames, Windows & Tabs:
- Switch to iFrame (by locator, name or URL), Switch to Parent Frame, Switch to Main Page
- Wait for New Tab/Popup (after the next action) and switch to it, Switch to Tab (by index, title or URL), Close Tab, Open New Tab
Downloads:
- Wait for Download (after the next action), Save Download (as a run file), Verify Download (file name equals/contains, size greater than, file contains text)
Tables:
- Get Headers, Get Row Count, Get Column Count, Get Row Data, Get Column Data
- Get Cell Data: row by number OR by "row matching text"; column by number OR by header name
- Click Element in Cell: same row/column options + an optional locator inside the cell
- Find Row by Text (returns the row number)
- Verify Sort Order: column, ascending/descending, compare as text/number/date
- RULES: table actions MUST use the row and column fields entered (if the locator points to the whole table, return only the requested cell); header matching ignores sort arrows (▲ ▼ ↑ ↓) and extra spaces, so "Salary ▲" matches "Salary"; header matching must still work after the table is sorted.
More waits: Wait for Load State, Wait for Response (URL pattern + optional status), Wait for Request (URL pattern), Wait for Function (JavaScript condition)

H7. All remaining assertions
Element state: Is Editable (toBeEditable), Is Focused (toBeFocused), Is Attached (toBeAttached), Is In Viewport (toBeInViewport, with ratio), Is Unchecked
Element content: List of Texts Equals (toHaveText with a list, in order), Selected Values Equal (toHaveValues – multi-select)
Element properties: Has Class (toHaveClass), Contains Class (toContainClass), Has CSS Property (toHaveCSS – e.g. color = rgb(30, 107, 53)), Has ID (toHaveId), Has JavaScript Property (toHaveJSProperty)
Accessibility: Has Accessible Name (toHaveAccessibleName), Has Accessible Description (toHaveAccessibleDescription), Has Role (toHaveRole)
Values and variables: Variable Equals / Not Equals / Contains / Matches Regex / Is Empty; Number Greater Than / Less Than / Between / Equals (with tolerance); List Contains / List Length Equals / List Is Sorted
Downloads, dialogs, network: Download File Name Equals/Contains, Dialog Text Equals/Contains, Request Was Made (URL pattern, method, count), Response Status Equals
Advanced:
- Soft assertion toggle on EVERY assertion: on failure, mark the action "Soft-failed" (amber), record it, and CONTINUE the test; at the end the test is Failed and lists all soft failures.
- Wait Until Value (expect.poll): repeat a chosen "Get" action until its value matches, up to a timeout.
- Retry Block Until Passes (expect.toPass): select a group of actions in the step that is repeated until all pass, up to a timeout.

H8. More run options – see section I (Run this step, Run from here, Re-run failed, permutations, environment).

==================================================
I. RUNNING TESTS (Run buttons and live view)
==================================================
Run buttons
- Phase 1: a purple "Run" button on the script page runs the whole script. While running it becomes a red "Stop" button (cancels the run; remaining actions are marked Cancelled).
- Phase 2: next to Run, a small dropdown arrow lets the tester choose: environment, permutations (all or selected rows), and screenshot mode for this run.
- Phase 2: "Run this step" on each step (runs that step only, plus any setup steps first) and "Run from here" on each action (runs from that action to the end of the step, plus setup steps first).
- Phase 2: after a run with failures, a "Re-run failed" button runs only the permutations that failed.

Live run view
- As soon as Run is clicked, open the Run view. It updates live (WebSockets/SSE), no page refresh.
- Each step and its actions are listed in order with a status icon:
  grey circle = Waiting, spinner = Running, green tick = Passed, red cross = Failed, amber warning = Soft-failed, grey dash = Skipped, black square = Cancelled.
- Each action shows its duration and, for Get actions, the extracted value.
- The screenshot thumbnail of each action appears as soon as that action finishes.
- At the top: run summary – total actions, passed, failed, soft-failed, skipped, cancelled, total duration and pass rate (passed ÷ (passed + failed) × 100, rounded to a whole number).
- A "Failures only" filter shows just the failed and soft-failed actions.
- Phase 2: results grouped by permutation, each with its own status and summary.

Run engine rules
- After EVERY action: take a screenshot (page view, not full page), save duration, status and extracted value.
- For actions that target an element: before taking the screenshot, draw a coloured box around that element (green if passed, red if failed), then remove the box from the page. If the element is not on screen, add a note "element not on screen".
- If an action fails: mark it Failed, and mark the remaining actions in that step "Skipped – previous action failed", unless the action has "continue on failure" on. Following steps are also Skipped, except steps marked as setup.
- Never leave a run stuck: every run ends as Passed, Failed or Cancelled, even if the worker crashes (mark it Failed with "The runner stopped unexpectedly").

==================================================
J. SCREENSHOTS AND "WHY IT FAILED"
==================================================
Screenshots
- Every action in the results has a thumbnail. Clicking it opens a large view (lightbox) with "Previous" and "Next" arrows to move through all screenshots of the run in order, like a slideshow. Show the step and action name above the image.

"Why it failed" panel
When an action or assertion fails, it is shown in red and automatically expanded with a "Why it failed" panel containing:
1. A plain-English reason, for example:
   - "Element not found: no element matched getByRole('button', { name: 'Save' }) within 30 seconds."
   - "Element found but not visible: the button exists but is hidden."
   - "Too many matches: the locator matched 3 elements. Use a more specific locator or choose first / last / nth."
   - "Element is disabled: the button could not be clicked because it is disabled."
   - "Text did not match: expected 'Order placed' but found 'Payment declined'."
   - "Timed out: the page did not finish loading within 30 seconds."
   - "A dialog was open: 'Are you sure?'. Add Accept Dialog or Dismiss Dialog."
   Map Playwright's common errors to these messages; anything unknown shows "The action failed:" + Playwright's own first line.
2. Expected vs Actual side by side (for assertions), with the differences highlighted.
3. The locator used and how many elements it matched at the moment of failure.
4. The screenshot at the moment of failure, with the element boxed in red.
5. The screenshot of the last action that passed, to compare "before" and "at failure".
6. Page URL and page title at the moment of failure.
7. Browser console errors and failed network requests (status 4xx/5xx) captured during that action.
8. A suggestion where possible, e.g.:
   - "The element is inside an iFrame – add 'Switch to iFrame' first."
   - "The locator matched several elements – choose first, last or nth."
   - "The element appears after loading – add 'Wait for Element' before this action."
9. "Show technical details" link that reveals the full Playwright error and stack trace.
10. Buttons: "Copy error" (copies a ready-to-paste bug description: step, action, reason, expected, actual, URL) and "Edit this action" (opens the action in the Step editor).

==================================================
K. VALIDATION RULES (enforced before saving)
==================================================
- Required fields have a red dot and cannot be saved empty (e.g. Locator value, URL, Row matching text when "by text" is chosen). Show the message under the field.
- Timeouts: minimum 100 ms, maximum 300 000 ms.
- Locators are syntax-checked on save.
- An action of an unknown or incomplete type cannot be saved.
- "Save as variable" names: letters, numbers and underscores only; must be unique within the script.
- A script with zero enabled actions cannot be run ("Add at least one action").
- Phase 2: variables are checked before every run (section H1).

==================================================
L. PRACTICE SITE AND SAMPLE CONTENT
==================================================
Build a local practice website in /practice-site, served by the app at /practice, so everything can be tested without internet. It must include:
- Phase 1: a login form (username, password, remember-me checkbox, login button, error message), a text input with a value, a dropdown, checkboxes and radio buttons, a hidden element that appears after 2 seconds, a disabled button, a button that becomes enabled after typing, a long page to scroll, a link to a second page, a file upload field.
- Phase 2: alert / confirm / prompt buttons with result text, nested iframes (frame inside a frame), a button that opens a new tab, a file download link, drag and drop, a hover menu, an employee table (20 rows, columns ID / Name / Department / Salary / Status, sortable headers with ▲▼ arrows, pagination 5 per page, a View button and a checkbox in each row), a slow API call that updates the page after 3 seconds.

Sample project "StepCraft Demo" with scripts against the practice site:
- Phase 1: "Login – happy path" (passes), "Forms and verify" (passes, uses many Phase 1 actions and assertions), "Fails on purpose" (fails at a Text Equals assertion and at a missing element, to demonstrate the "Why it failed" panel).
- Phase 2: one script per new area: "Variables and permutations" (3 Request Data rows), "Object Bank", "Alerts", "Frames and tabs", "Tables" (including sorting and Get Cell Data by header name after sorting), "Downloads", "Soft assertions", "Waits and network".

==================================================
M. PHASE 0 – SETUP
==================================================
Build:
1. The folder structure in section B.
2. PostgreSQL + Prisma with the data model in section C as the first migration.
3. Redis + BullMQ: the API can put a test job on the queue and the worker picks it up and logs it.
4. The storage layer with the "local" driver.
5. A WebSocket/SSE connection from API to web with a test message.
6. Dockerfiles and docker-compose.yml (web, api, worker, postgres, redis).
7. .env.example and README.md.
8. The Phase 1 parts of the practice site at /practice.
9. GET /health returns 200 when the database and queue are reachable.
10. Save this whole prompt to docs/SPEC.md.

Phase 0 is DONE when:
- docker compose up starts everything with no errors
- The web app opens and shows a basic StepCraft page
- /health returns 200
- /practice opens the practice site
- A test job goes from the API to the worker and appears in the worker log

==================================================
N. PHASE 1 – FIRST WORKING VERSION
==================================================
Build: sections D (pages 1–6, without the Phase 2 parts), E (without Object Bank and iFrame), F, G, I (Run, Stop, live view, run engine rules), J (all of it), K (without variable checks), L (Phase 1 parts and Phase 1 sample scripts).

Phase 1 is DONE when:
1. I can create a project, a script, a step and 5 actions by filling in forms only, including an "Is Visible" assertion, against the practice site.
2. Clicking Run opens the live view; each action's status and screenshot appear as it finishes.
3. Every action in the results has a screenshot; clicking it opens a large view with Previous/Next; the target element is boxed (green or red).
4. "Fails on purpose" shows red failed actions with a complete "Why it failed" panel (reason, expected vs actual, locator and match count, failure screenshot, last passed screenshot, URL and title, console/network errors, suggestion, technical details, Copy error, Edit this action), and the following actions show as Skipped.
5. A NOT assertion passes when the condition is false (e.g. NOT Is Visible on a hidden element).
6. An action with an empty required field cannot be saved, and an invalid XPath is rejected with a clear message.
7. "Test locator" shows how many elements match.
8. Scroll Page fails with "Scroll did not move the page" when the page is already at the bottom and the tester scrolls down.
9. Stop cancels a running test and the remaining actions show as Cancelled.
10. Steps and actions can be reordered by drag and drop, duplicated, disabled and deleted.
11. Times show in my local time zone with the zone name.
12. All three Phase 1 sample scripts behave as described.
13. Everything still starts with docker compose up.

==================================================
O. PHASE 2 – DATA, MORE ACTIONS AND ALL ASSERTIONS
==================================================
Build: everything in section H, the Phase 2 parts of sections D, E, I and K, and the Phase 2 parts of section L.

Phase 2 is DONE when:
1. A script with 3 Request Data rows runs 3 times, and the results are grouped per permutation with the data each one used.
2. "Run" with selected rows runs only those permutations.
3. A value saved with "Save as variable" is used in a later action and appears in the VARIABLES tab.
4. A missing variable stops the run before it starts, naming the step, action, field and variable.
5. Secrets show as ******** in the UI, results and error messages.
6. Switching environment (DEV → SIT) changes the values used in the run.
7. Changing an Object Bank locator changes it in every action that uses it; an item in use cannot be deleted.
8. Accept Dialog on a prompt types the text AND submits it, and the page shows the typed text.
9. Switch to iFrame → click inside the inner frame → Switch to Parent Frame → Switch to Main Page works on the nested frames.
10. A new tab opens, the test switches to it, clicks a button, closes it and returns.
11. A file downloads and Verify Download checks its name.
12. Table actions: Get Cell Data by row text "Priya Naidoo" and column "Salary" returns the right value; after clicking the Salary header to sort, Get Cell Data by header name still works (the ▲▼ arrow is ignored); Verify Sort Order passes.
13. A soft assertion failure lets the test continue, shows amber, and the test ends as Failed with a list of soft failures.
14. Wait Until Value and Retry Block Until Passes work against the slow API call on the practice site.
15. "Run this step" runs only that step (plus setup steps); "Run from here" starts at the chosen action; "Re-run failed" runs only the failed permutations.
16. All Phase 1 checks still pass, and all Phase 1 and Phase 2 sample scripts behave as described.

==================================================
P. OUT OF SCOPE FOR NOW (do NOT build yet)
==================================================
API testing, network mocking, saved login sessions, device emulation and fake clock, visual screenshot comparison, recorder, control flow (if/else, loops), groupings, Firefox/WebKit and cross-browser runs, video and trace, HTML/CSV/JUnit reports, login and user roles, REST API and webhooks, .spec.ts export, S3 storage, AWS deployment.
Design the code so these can be added later without rewriting what exists.

==================================================
START
==================================================
Confirm you have read and understood this whole prompt, tell me what I need to install and how to check it, then give me your plan for Phase 0. Do not build anything until I confirm the plan.
