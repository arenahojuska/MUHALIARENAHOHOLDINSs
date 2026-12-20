I want you to add a new area called **StepCraft** (shown in the menu as **Automation**) to this app, AJM Holdings.

StepCraft is a no-code test automation tool for manual testers. Testers build automated tests by FILLING IN FORMS – they never write code. Behind the scenes Playwright runs the tests, takes a screenshot after every action, and explains in plain English why anything failed.

This prompt is for **PHASE 1 only** (it includes the small amount of setup Phase 1 needs). Do not build anything from Phase 2 or later, and do not build anything in the "OUT OF SCOPE" list at the end.

I have attached two files:
- `StepCraft_Phase1_Phase2_Prompt.md` – the original specification. It was written for a separate Node.js app; **this prompt replaces its tech stack and some of its details** (see section B and "Decisions" in section C). Where the two disagree, THIS prompt wins.
- `StepCraft-mockup.html` – a clickable mock-up of how StepCraft should look inside AJM Holdings. Open it in a browser. Follow its layout and look (section D).

==================================================
A. HOW WE WILL WORK
==================================================
1. First, read this whole prompt, the attached spec and the mock-up, and look through the existing code. Then give me a short plan: what you will build, in what order, which files you will create or change, and anything I need to install. **Do not write code until I say "go".**
2. Build in small working pieces, in the order of section M. After each piece, make sure the app still starts and the existing tests still pass.
3. **Never break what already works.** Test management (suites, runner, screenshots, Excel/Word downloads, projects) and Test case generation (AI generator, prompts, requirement changes) must keep working exactly as they do now. Run the existing tests before you say a piece is done.
4. At the end of Phase 1:
   - Go through the "DONE when" checklist (section N) and tell me, item by item, which pass.
   - Give me simple step-by-step instructions to test it myself: what to click and what I should see.
   - Remind me to commit to Git: `git add .` then `git commit -m "StepCraft Phase 1 done"`.
   - Stop and wait for my feedback. Do not start Phase 2.
5. When I report a bug: fix it, tell me in one or two lines what was wrong, and how to re-test it.
6. Save this prompt as `docs/STEPCRAFT_SPEC.md` (and the original spec as `docs/STEPCRAFT_ORIGINAL_SPEC.md`) and follow it. If anything is unclear or contradicts itself, **ask me instead of guessing**.
7. Use simple English in your explanations. I am a QA tester, not a full-time developer.
8. I work on Windows with IntelliJ / VS Code. Give Windows commands (Command Prompt) when I need to run something.

==================================================
B. TECH STACK (inside the existing app – no new app)
==================================================
StepCraft is built INSIDE AJM Holdings, using what the app already uses:

- **Back end:** the existing Java 17 + Spring Boot 3 app (package `com.tcm`). Put StepCraft code in a new package `com.tcm.automation` (sub-packages as you see fit, e.g. `model`, `service`, `runner`, `web`).
- **Test runner:** **Playwright for Java** (Maven dependency `com.microsoft.playwright:playwright`, latest stable version). Chromium only in Phase 1.
- **Front end:** the existing plain HTML / CSS / JavaScript in `src/main/resources/static` (`index.html`, `app.js`, `style.css`). No React, no build step, no new framework. You may split StepCraft's JavaScript into its own file (e.g. `static/stepcraft.js`) and its CSS into `static/stepcraft.css` if that keeps things tidy.
- **Storage:** JSON files in the existing data folder (`tcm.data-dir`, normally `data/`), the same way the app stores suites and generations. Suggested layout:
  - `data/automation/scripts/<scriptId>.json` – a script with its steps and actions
  - `data/automation/runs/<runId>.json` – a run with all its action results
  - `data/automation/runs/<runId>/` – that run's screenshots (PNG)
  - Write files safely (write to a temp file, then move it into place), like the existing services do.
  - Put file access behind a small storage class (save, read, delete, list) so it can move to S3 later without changing other code.
- **No PostgreSQL, no Redis, no Docker.** Instead:
  - **Run queue:** an in-process queue with a background worker (an `ExecutorService`, like `GenerationService` uses for the AI generator). The API puts a run on the queue and returns at once; the worker picks it up. Default: one run at a time; make it a setting (`tcm.automation.max-parallel-runs=1`). While a run waits, its status is **Queued**.
  - **Live updates:** Server-Sent Events with Spring's `SseEmitter` (e.g. `GET /api/automation/runs/{id}/events`). The browser uses `EventSource`. Same-origin, so the existing session cookie and `AuthInterceptor` keep working. If the connection drops, the page reloads the run with a normal GET and reconnects.
- **Accounts and projects:** use the EXISTING logins (`UserService`, `AuthInterceptor`) and the EXISTING projects (`SuiteService` projects). A script belongs to an AJM Holdings project. Everything is private to its owner, exactly like suites: a user only sees scripts in their own projects. Deleting a project also deletes its scripts and their runs (hook into the existing project delete, the way generations are deleted).
- **Settings** in `application.properties`, each with a comment, nothing hard-coded:
  - `tcm.automation.max-parallel-runs=1`
  - `tcm.automation.default-wait-ms=30000`
  - `tcm.automation.practice-base-url=` (empty means "this app's own address", e.g. `http://localhost:8080/practice`)
  - `tcm.automation.headless=true` (default for new scripts)
  - `tcm.automation.keep-runs=50` (keep the last 50 runs per script; delete older runs and their screenshots)
- **Installing the browser:** Playwright for Java downloads its browsers the first time, or with a command. Tell me exactly how to install Chromium on Windows (for example with the Playwright CLI through Maven) and how to check it worked. If the browser is missing when a run starts, the run must fail with a clear message: "The test browser isn't installed on this computer. Ask your admin to run: …".
- **Do not deploy to AWS in Phase 1.** (The current server is too small for browser runs; that is Phase 4.) Do not change anything in the `deploy/` folder.

==================================================
C. DATA MODEL AND DECISIONS
==================================================
**Model** (Phase 1 parts of the original spec, section C):

- **Project** – the existing AJM Holdings project (`projectId`). No new project type.
- **Automation Script** – id, ownerId, projectId, name, description, status (Active / Inactive), settings (default wait in ms, screenshot mode, headless), created/updated date and who, `sourceTestCase` (optional, for later: which generated test case it came from).
- **Step** – id, order, name, description, type ("Web UI"), enabled on/off, **setup step** on/off, **stop step on failure** on/off (default on), browser settings: browser type, viewport width/height, headless on/off, browser options (section E2).
- **Action** – id, order, action type, description (optional), fields (a map; depends on the action type), locator (for element actions, section E1), **wait up to (ms)**, enabled on/off, **continue on failure** on/off.
- **Run** – id, scriptId, projectId, started by (name), queued/start/end time, status (Queued / Running / Passed / Failed / Cancelled), scope (whole script in Phase 1), totals, list of action results, dry run yes/no.
- **Action Result** – stepId, actionId, step/action number and name, status (Waiting / Running / Passed / Failed / Skipped / Cancelled), start time, duration (ms), extracted value (for Get actions), screenshot file name(s), failure details (section J).

**Decisions** (these replace or add to the original spec – follow them):

1. **Wait up to (ms) on every action.** Every action card has a "WAIT UP TO" box on the right: a number in milliseconds plus an "ms" label and the hint "Max 5 min (300,000 ms)". Default = the script's default wait (30,000). Minimum 100, maximum 300,000. For assertions this same box is the assertion's timeout (there is no separate Timeout field). For "Open URL" it is the navigation timeout.
2. **Every element action has its own locator** ("HOW & WHERE TO FIND") on the action card – see E1.
3. **Browser type:** Chromium, Google Chrome and Microsoft Edge (Playwright channels "chrome" and "msedge"). Show Firefox and Safari (WebKit) in the list but disabled, labelled "(later)". Opera is NOT supported by Playwright – do not list it. If the chosen browser (e.g. Chrome or Edge) isn't installed on the machine, fail the run with a clear message.
4. **Browser options** (see E2): only for Chromium/Chrome/Edge.
5. **Dry run:** a "Dry run" switch next to Run. A dry run does NOT open a browser. It checks the whole script – required fields, locator syntax, wait limits, at least one enabled action, the browser is installed – and shows the result as a run with status Passed (everything valid) or Failed (a list of every problem, each naming the step, action and field). It is saved in the run list marked "Dry run".
6. **Sessions** (shown in the reference screenshots) are OUT OF SCOPE for Phase 1. Do not show the field.
7. **Times:** always the user's local time with the zone name, e.g. "07 Nov 2026, 14:28 SAST" (use the browser's `Intl.DateTimeFormat` with `timeZoneName: "short"`).
8. **Variables:** "Save as variable" stores the value and shows it in the results. Using `{{...}}` variables in later actions is Phase 2 – in Phase 1, text containing `{{` is treated as plain text, and the field shows a small note "Variables come in Phase 2".

==================================================
D. PAGES AND LOOK
==================================================
**Look:** follow the attached mock-up `StepCraft-mockup.html` (screens 1–4).
- Inside the Automation area use the **soft "raised" style** from the mock-up: light grey background (`#ECECF0`), cards and pill buttons that look raised (two soft shadows: grey bottom-right, white top-left), inputs that look pressed in, rounded corners, purple accents (`#9404C3`, deep `#5E0A7D`, darkest `#3B0050`), Poppins font with the existing IBM Plex Sans as fallback. Bundle the font files locally like IBM Plex (no internet needed); if that's not possible, use IBM Plex Sans.
- **Scope the new style to the Automation area only** (e.g. everything under a `.stepcraft` class). Test management and Test case generation must look exactly as they do now.
- Light theme only. It must work at phone width (390 px) without sideways scrolling.

**Menu:** add a third button to the existing area switch at the top of the left menu: **Automation** (small "StepCraft" pill), subtitle "No-code automated tests", next to Test management and Test case generation. In this area the left tree shows projects and, under each, their scripts with a coloured dot (green = last run passed, red = failed, grey = not run). The URL hash remembers where you are (like the other areas), so a page refresh returns to the same screen.

**Pages** (original spec section D, Phase 1 parts):

1. **Automation home** – cards for your projects with script counts; "Recent runs" (script, project, status, pass rate, time); pass/fail counts. If you have no scripts yet, show a button **"Add the StepCraft Demo samples"** (section L).
2. **Project page** (mock-up screen 1) – the project's scripts in a table: name and description, status (Active/Inactive), steps/actions count, last run time, last result. Buttons: **New script**. Object Bank and Environments cards are shown as "Coming in Phase 2" (disabled, not clickable).
3. **Script page** (mock-up screen 2):
   - Header card: `</>` icon, script name in capitals, Active/Inactive badge, buttons **Back**, **Overview** (scrolls to / shows the script summary: description, steps, settings), **Dry run** switch, purple **Run** button. While a run is going, Run becomes a red **Stop** button.
   - Tabs: **SCRIPT / SETTINGS / RESULTS** (raised tab bar, the selected tab looks pressed in, with a small purple dot).
   - SCRIPT tab: three cards at the top – Data Sources, Object Bank, Test Files – showing "Coming in Phase 2". Below them, the steps as a horizontal flow of numbered circles with the step name and action count under each (setup steps have a dashed circle), and an **Add step** circle at the end. Clicking a step opens the Step editor. Steps can be dragged to reorder.
   - SETTINGS tab: default wait (ms, 100–300,000), screenshot mode ("After each action" / "Before and after each action"), headless on/off, script name, description, Active/Inactive.
   - RESULTS tab: list of runs – date and time (local + zone), who, status (with icon), duration, pass rate, "Dry run" tag. Clicking a run opens the Run view.
   - Script actions in a ⋮ menu: Rename, Duplicate script, Delete script (with a confirm dialog that names the script; no recycle bin).
4. **Step editor** (mock-up screen 3):
   - Header card like the script page, with the step name, a "WEB UI" badge, and buttons Back (to script). ("Run this step" is Phase 2 – don't show it.)
   - Section **1 OVERVIEW**: name, description, enabled on/off, **setup step** on/off (hint: "Runs first when a later step is run on its own"), **stop step on failure** on/off (hint: "Stop remaining steps if this one fails").
   - Section **2 BROWSER**: browser type (decision 3), window size width × height (px), headless on/off, and the browser option switches (E2).
   - Section **3 ACTIONS** with a count badge: the action cards (section D5) and **Add an action** at the bottom.
   - Each section has a numbered purple circle on its left edge and a round collapse button on the right. A round purple "back to top" button floats bottom-right.
   - A step can be duplicated, disabled and deleted (⋮ menu or icons) and reordered by drag and drop on the script page.
5. **Action card** (mock-up screen 3):
   - Top row: drag handle, numbered purple circle, **action type dropdown** (wide pill; grouped by category; type to search), coloured **category pill**, then icons: move up, move down, duplicate, disable, delete.
   - Category colours: Pages & URLs = green, Clicks & Mouse = blue, Keyboard & Forms = orange, Read from Page = teal, Verify = purple, Waits = grey.
   - Under the top row: "Step description (optional)" in small italic text, and a one-line help text explaining what the action does.
   - Then the action's fields: on the left the main field(s) – for element actions **HOW & WHERE TO FIND** (locator type pill + locator value on one line, see E1); for Open URL **PAGE URL** with the hint "The web address to navigate to". On the right **WAIT UP TO** (decision 1).
   - Below: the other fields for that action type (text, key, options, NOT switch for assertions, "Save as variable", etc.).
   - Bottom row: **Continue on failure** checkbox.
   - Required fields have a red dot and can't be saved empty; the message appears under the field.
   - Changes save when the tester clicks **Save** (one Save button per step editor, sticky at the bottom, disabled when nothing changed; warn "You have unsaved changes" if they leave the page).
   - Drag and drop to reorder actions; duplicate; disable (greyed out and skipped at run time, marked "Disabled"); delete (no recycle bin).
6. **Run view** (mock-up screen 4) – see sections I and J.

==================================================
E. LOCATORS AND BROWSER OPTIONS
==================================================
**LOCATOR RULE (applies everywhere, now and in every later phase).** Whenever the tester interacts with an element – click it, type in it, choose from it, tick it, hover over it, read from it, wait for it, check it with an assertion, or anything else that targets an element – they must be able to find it by every locator type: Role, Label, Placeholder, Text, Alt text, Title, Test ID, ID, Name, CSS, XPath (and From Object Bank once Phase 2 enables it). These options are part of each action: they appear inside the action's own card, in its "HOW & WHERE TO FIND" section, so the tester picks the type and types the value right there, with no separate screen or extra step. No action may have fewer locator types than another. This includes every new element action added later (e.g. in Phase 2: tables, frames, drag and drop, dialogs).

**E1. Locator ("HOW & WHERE TO FIND")** – on every action that targets an element:
- Locator type (pill dropdown), in this order, with a thin divider between Test ID and ID: Role, Label, Placeholder, Text, Alt text, Title, Test ID | ID, Name, CSS, XPath, From Object Bank (Phase 2).
  - **Role** (`getByRole`) → also a role dropdown (button, link, textbox, checkbox, radio, combobox, heading, row, cell, tab, dialog, img, listitem, menuitem, option) + accessible name + "Exact match" switch
  - **Label** (`getByLabel`), **Placeholder** (`getByPlaceholder`)
  - **Text** (`getByText`) + exact switch
  - **Alt text** (`getByAltText`), **Title** (`getByTitle`), **Test ID** (`getByTestId`)
  - **ID** (turned into `#id`), **Name** (the `name` attribute: the tester types only the name, and it's built into an escaped `[name="..."]` selector, shown in results as `Name "username"`), **CSS**, **XPath**
  - "From Object Bank" – listed but disabled, "(Phase 2)"
- Locator value (required). ID and Name can't start with # or contain spaces, e.g. "For ID, type only the id, without #." This is checked on save and by Test locator; Name is also checked by Run and Dry run. ID isn't checked by Run and Dry run, so older saved scripts keep running unchanged.
- **Refine** (collapsed by default): pick all / first / last / nth (with an index box); filter "has text" / "has not text". ("Inside iFrame" is Phase 2 – don't show it.)
- **Syntax check on save:** invalid CSS (check it with the browser's own parser) and invalid XPath (unbalanced quotes or brackets, etc. – check in the browser and again on the server) are rejected with a clear message, e.g. "This XPath isn't valid: a quote is missing. Check the ' and \" marks."
- **Test locator** button: runs this step's earlier actions in a background browser (headless, no screenshots saved, setup steps first), then counts how many elements match this locator and shows "1 element matches" (or "0 elements match" / "3 elements match – choose first, last or nth") with a small screenshot where the matches are boxed. If an earlier action fails, say clearly: "Couldn't get to this point: action 2 (Click) failed – Element not found …". Time limit 60 seconds.

**E2. Browser options** (switches on the Step editor, Chromium/Chrome/Edge only; when another browser is chosen they're disabled with the hint "Only for Chrome, Edge and Chromium"):
- Disable Password Manager, Disable Notifications, Disable Browser Dialogs (dismiss any alert/confirm/prompt automatically and note it in the action result), Disable Infobars, Disable Geolocation (deny location permission), Block Ads (block requests to a small built-in list of well-known ad and tracking domains, using Playwright's request routing). Use Chromium command-line switches or Playwright context settings, whichever works. If an option can't be applied, tell me rather than faking it.

==================================================
F. PHASE 1 ACTIONS
==================================================
Exactly the Phase 1 list in the original spec, section F (Pages & URLs, Clicks & Mouse, Keyboard & Forms, Read from Page, Waits), with these notes:
- Every element action has **Wait up to (ms)** (decision 1).
- Every "Get" action has **Save as variable** (letters, numbers and underscores only; unique within the script). The value is shown in the results.
- **Scroll Page** MUST check the page really moved. If the scroll position did not change, the action FAILS with "Scroll did not move the page".
- **Wait (fixed time)** shows the warning: "Fixed waits slow tests down. Prefer Wait for Element."
- **Upload File** in Phase 1 picks from the files in `practice/files` (a dropdown of the files there).
- **Open URL**: if the URL starts with `/practice`, use `tcm.automation.practice-base-url` (or this app's own address) in front of it, so sample scripts work on any machine.

==================================================
G. PHASE 1 ASSERTIONS (Verify)
==================================================
Exactly the Phase 1 list in the original spec, section G: Is Visible, Is Hidden, Is Enabled, Is Disabled, Is Checked, Is Empty, Text Equals (exact / ignore case / normalise spaces / regex), Text Contains, Value Equals, Count Equals, Has Attribute (name + optional value), Title Equals (text or regex), URL Equals (text or regex).
- Use Playwright's web-first assertions (`PlaywrightAssertions.assertThat(...)`) so they retry until they pass or the wait ends.
- Every assertion has: **NOT** switch, **Custom failure message** (optional). The timeout is the action's Wait up to (decision 1).

==================================================
I. RUNNING TESTS
==================================================
**Buttons:** the purple **Run** runs the whole script. While running it becomes a red **Stop** (cancels the run; remaining actions are marked Cancelled). The **Dry run** switch makes Run do a dry run (decision 5). Before starting, check the script has at least one enabled action ("Add at least one action") and every action is valid; if not, don't start and show what's wrong.

**Live run view:** as soon as Run is clicked, open the Run view. It updates live (SSE) with no page refresh.
- Each step and its actions are listed in order with a status icon: grey circle = Waiting, spinner = Running, green tick = Passed, red cross = Failed, grey dash = Skipped, black square = Cancelled.
- Each action shows its category pill, name, a short summary of its locator/value, its duration and, for Get actions, the extracted value.
- The screenshot thumbnail of each action appears as soon as that action finishes.
- At the top: run summary – total actions, passed, failed, skipped, cancelled, total duration and pass rate = passed ÷ (passed + failed) × 100, rounded to a whole number (show "–" when nothing passed or failed).
- A **Failures only** filter shows just the failed actions.
- Run header: run number, script, who started it, start time (local + zone), browser, headless or not; buttons Back to script, Run again.

**Run engine rules:**
- Setup steps run first, then the other enabled steps in order. Disabled steps and actions are skipped and shown as "Disabled".
- After EVERY action: take a screenshot (the visible page, not full page), save the duration, status and extracted value. In "Before and after" mode, also take one just before the action.
- For actions that target an element: before the screenshot, draw a coloured box around the element (green if passed, red if failed) – e.g. add a temporary absolutely-positioned div over the element's bounding box – take the screenshot, then remove the box. If the element is not on screen, add the note "element not on screen".
- If an action fails: mark it Failed, and mark the remaining actions in that step "Skipped – previous action failed", unless the action has "continue on failure" on. If the step has "stop step on failure" on (the default), the following steps are also Skipped, except setup steps; if it's off, the next steps still run.
- Capture during each action: browser console errors, and failed network requests (status 4xx/5xx and requests that failed to load). Store them with that action's result.
- Never leave a run stuck: every run ends as Passed, Failed or Cancelled. If the worker crashes, mark it Failed with "The runner stopped unexpectedly". When the app starts, any run still marked Queued or Running is marked Failed with that message.
- Always close the browser at the end of a run, even after an error.
- A run can't be started for a script that's already running (show "This script is already running").
- Deleting a script while it runs: stop the run first, then delete.

==================================================
J. SCREENSHOTS AND "WHY IT FAILED"
==================================================
Exactly as the original spec, section J:
- **Screenshots:** every action in the results has a thumbnail. Clicking it opens a large view (lightbox) with **Previous** and **Next** buttons (and the ← → keys, Esc to close) that move through all screenshots of the run in order. Show the step and action name and "N of M" above the image. Screenshots are served through an owner-checked endpoint (like the existing test-case screenshots), never as public files.
- **"Why it failed" panel** – a failed action is shown in red and automatically expanded with:
  1. A plain-English reason. Map Playwright's common errors to these messages:
     - "Element not found: no element matched getByRole('button', { name: 'Save' }) within 30 seconds."
     - "Element found but not visible: the button exists but is hidden."
     - "Too many matches: the locator matched 3 elements. Use a more specific locator or choose first / last / nth."
     - "Element is disabled: the button could not be clicked because it is disabled."
     - "Text did not match: expected 'Order placed' but found 'Payment declined'."
     - "Timed out: the page did not finish loading within 30 seconds."
     - "A dialog was open: 'Are you sure?'. Add Accept Dialog or Dismiss Dialog." (In Phase 1 the suggestion can say "Turn on 'Disable Browser Dialogs' in the Browser section, or wait for Phase 2's dialog actions.")
     - "Scroll did not move the page."
     - Anything unknown: "The action failed: " + Playwright's own first line.
  2. **Expected vs Actual** side by side for assertions, with the differences highlighted.
  3. The **locator** used and how many elements it matched at the moment of failure.
  4. The **screenshot at failure**, with the element boxed in red.
  5. The **screenshot of the last action that passed**, to compare "before" and "at failure".
  6. **Page URL and page title** at the moment of failure.
  7. **Browser console errors** and **failed network requests** (4xx/5xx) captured during that action.
  8. A **suggestion** where possible, e.g. "The locator matched several elements – choose first, last or nth.", "The element appears after loading – add 'Wait for Element' before this action, or raise Wait up to.", "A similar element was found: a button called 'Save request'. Turn off Exact match or change the name." (look for elements with a similar role/name/text when nothing matched).
  9. **Show technical details** – reveals the full Playwright error and stack trace.
  10. Buttons: **Copy error** (copies a ready-to-paste bug description: script, step, action, reason, expected, actual, URL, time) and **Edit this action** (opens the Step editor scrolled to that action, highlighted).

==================================================
K. VALIDATION RULES (before saving)
==================================================
- Required fields have a red dot and can't be saved empty (locator value, URL, text for Fill, key for Press Key, etc.). Show the message under the field.
- Wait up to: minimum 100 ms, maximum 300,000 ms.
- Locators are syntax-checked on save (E1).
- An action of an unknown or incomplete type can't be saved.
- "Save as variable" names: letters, numbers and underscores only; unique within the script.
- A script with zero enabled actions can't be run: "Add at least one action".
- Validate on the server too (never trust the browser alone), and return clear messages the page can show next to the right field.

==================================================
L. PRACTICE SITE AND SAMPLE SCRIPTS
==================================================
- Build a local practice website served by this app at **`/practice`** (static files in `src/main/resources/static/practice/`, no sign-in needed, so Playwright can open it). It must work without internet.
- Phase 1 pages, as in the original spec section L: a login form (username, password, remember-me checkbox, login button, error message), a text input with a value, a dropdown, checkboxes and radio buttons, a hidden element that appears after 2 seconds, a disabled button, a button that becomes enabled after typing, a long page to scroll, a link to a second page, a file upload field. Add `practice/files/` with 2–3 small sample files for Upload File.
- Give elements sensible labels, roles, placeholders and `data-testid`s so every locator type can be tried.
- **"Add the StepCraft Demo samples"** button (Automation home and empty project page): creates a project "StepCraft Demo" (or uses it if it exists) with three scripts against the practice site:
  - "Login – happy path" (passes)
  - "Forms and verify" (passes; uses many Phase 1 actions and assertions, including a NOT assertion on a hidden element)
  - "Fails on purpose" (fails at a Text Equals assertion and, with continue on failure, at a missing element – to show the "Why it failed" panel)

==================================================
M. BUILD ORDER (small pieces – the app must start after each)
==================================================
1. **Setup:** Playwright dependency; tell me how to install Chromium on Windows and check it; settings in `application.properties`; storage class; `docs/STEPCRAFT_SPEC.md`; `GET /api/automation/health` that returns OK plus whether the browser is installed.
2. **Practice site** at `/practice`.
3. **Model + storage + API** for scripts, steps and actions (create, read, update, delete, reorder, duplicate) with server-side validation, owner checks, and project-delete clean-up. Unit tests.
4. **UI: menu + Automation home + project page + script page** (SCRIPT / SETTINGS / RESULTS tabs, steps flow) in the new style.
5. **UI: Step editor + action cards** with all Phase 1 action types, locators, Wait up to, validation messages, drag and drop.
6. **Run engine:** queue, worker, Playwright, all Phase 1 actions and assertions, screenshots with boxes, console/network capture, Stop, crash safety, keep-runs clean-up. Unit tests for error-message mapping and the run rules; integration tests against the practice site that are skipped automatically if Chromium isn't installed.
7. **Run view:** live updates, summary, thumbnails, lightbox, Failures only, "Why it failed" panel, Copy error, Edit this action.
8. **Test locator, Dry run, browser options.**
9. **Samples** + final check of everything in section N + the existing app's tests.

==================================================
N. PHASE 1 IS DONE WHEN
==================================================
1. The app starts as before (IntelliJ or `java -jar`), Test management and Test case generation still work, and all existing tests pass.
2. The menu has a third area, Automation, in the new raised style; the other two areas look exactly as before.
3. `/practice` opens the practice site, and `/api/automation/health` reports the browser is installed.
4. I can create a script, a step and 5 actions by filling in forms only – including an "Is Visible" assertion – against the practice site.
5. Every element action has a locator (HOW & WHERE TO FIND) and every action has Wait up to (ms) with a 100–300,000 limit.
6. Clicking Run opens the live view; each action's status and screenshot appear as it finishes.
7. Every action in the results has a screenshot; clicking it opens the large view with Previous/Next; the target element is boxed (green or red).
8. "Fails on purpose" shows red failed actions with a complete "Why it failed" panel (reason, expected vs actual, locator and match count, failure screenshot, last passed screenshot, URL and title, console/network errors, suggestion, technical details, Copy error, Edit this action), and the following actions show as Skipped.
9. A NOT assertion passes when the condition is false (e.g. NOT Is Visible on a hidden element).
10. An action with an empty required field can't be saved, and an invalid XPath is rejected with a clear message.
11. "Test locator" shows how many elements match.
12. Scroll Page fails with "Scroll did not move the page" when the page is already at the bottom and the tester scrolls down.
13. Stop cancels a running test and the remaining actions show as Cancelled.
14. Steps and actions can be reordered by drag and drop, duplicated, disabled and deleted.
15. Times show in my local time zone with the zone name.
16. Dry run checks the script without opening a browser and lists every problem with step, action and field.
17. Browser type (Chromium / Chrome / Edge) and the browser options work, or you have told me which ones can't.
18. All three sample scripts behave as described.
19. Another user can't see or open my scripts, runs or screenshots (owner checks on every endpoint).
20. It works at phone width (390 px) with no sideways scrolling.

==================================================
P. OUT OF SCOPE FOR NOW (do NOT build yet)
==================================================
Everything in Phase 2 of the original spec (variables in fields, environments, data sources and permutations, Object Bank, Test Files, dialogs actions, frames and tabs, downloads, tables, more actions and assertions, soft assertions, Run this step, Run from here, Re-run failed), sessions / saved logins, API testing, network mocking, device emulation and fake clock, visual comparison, recorder, if/else and loops, Firefox/WebKit runs, cross-browser runs, video and trace, HTML/CSV/JUnit reports, REST API and webhooks, `.spec.ts` export, S3 storage, AWS deployment, and turning generated test cases into scripts.
Design the code so these can be added later without rewriting what exists.

==================================================
START
==================================================
Confirm you have read this prompt, the attached spec and the mock-up, and looked at the existing code. Tell me what I need to install and how to check it, then give me your plan for Phase 1 (section M order, files you will create or change). Do not write any code until I say "go".


==================================================
DECISIONS AGREED AFTER THE PLAN (these add to the prompt above)
==================================================
- Browser between steps: steps share the same open browser and page while their browser settings match. If a
  step's settings differ, the run closes that browser, opens a new one, and shows a note in the results that the
  login/session was lost. The step's own headless setting decides; the script's setting is only the default for
  new steps.
- Prompt wins over the mock-up: nothing from Phase 2 is shown (Session, environments, permutations, Run dropdown,
  soft assertions, Run from here, Re-run failed, Object Bank saving, VARIABLES tab). Top bar stays as it is.
- Action names are the spec's (for example "Click", not "Click Element").
- Continue on failure: the step still counts as failed, but that failure doesn't skip later steps. A failure
  without this option follows the "stop step on failure" setting.
- Save as variable is optional on Get actions. The value always shows in the results.
- Dialogs: with "Disable Browser Dialogs" off, a dialog is closed so the run can't hang, and the action fails with
  the "A dialog was open" message.
- CSS checks: the full check is in the browser when saving. The server and Dry run do a basic check (brackets and
  quotes). XPath gets a proper check in both places.
- Playwright for Java 1.64.0 (the newest) uses chromium v1248. Installed with:
  mvn exec:java -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="install chromium"
- Laptop only. The deploy folder is not touched.
- If java -jar can't start Playwright, or Stop can't work within a few seconds, stop and say so.
