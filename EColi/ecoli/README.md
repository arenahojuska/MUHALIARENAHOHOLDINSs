# AJM Holdings

One app with three areas, chosen at the top of the left menu:

- **Test management**: upload, write, run and report on test cases (below).
- **Test case generation**: upload a BRS (PDF or Word), Excel, screen pictures or an API specification, and Egoli
  (the assistant, on Groq) produces a business process flow, a traceability matrix and test case designs,
  ready to download, and made into a Test management project (see "Test case generation" below).
- **Automation** (StepCraft): build browser tests step by step, run them and see what failed. A script can also start
  from a recorded report.

Upload an Excel sheet of test cases. The app numbers them 1 to N, shows each one's steps and
expected results, and lets you run them step by step and mark them **Passed**, **Failed**, **Blocked** or
**Not applicable**. You can add the actual result and a comment, see the totals in a chart, then
export everything back to Excel.

- **Back end:** Java 17+, Spring Boot 3, Apache POI (reads and writes Excel)
- **Front end:** React and Mantine in `frontend/` (see `frontend/README.md`), built into the same jar and served by the same app
- **Accounts:** five fixed users in `data/users.json` (see "Signing in" below)
- **AI:** Groq (OpenAI-style API) for test case generation; documents are read with Apache POI and PDFBox
- **Storage:** projects are saved to `data/projects.json` and results to `data/suites.json`, a copy of each uploaded .xlsx is kept in
  `data/uploads/` so results can be written back into it, and screenshots are saved in `data/screenshots/`

## Run it

You need **Java 17 or newer** (`java -version`) and **Maven** (`mvn -version`).

```bash
cd test-case-manager
mvn spring-boot:run
```

Then open **http://localhost:8080**. The first run downloads the libraries, which takes a minute.

**Without installing Maven:** open the folder in IntelliJ IDEA (Community Edition is free), wait
for it to load the project, then run `TestCaseManagerApplication`.

**To build a single runnable file:**

```bash
mvn package
java -jar target/test-case-manager.jar
```

## Put it on AWS (Lightsail)

The `deploy` folder sets everything up on a small Lightsail server. The app restarts on its own if it
stops or the server reboots, and runs over **HTTPS** with a free certificate that renews itself.
About 15 minutes the first time.

**1. Build the app on your PC.** In IntelliJ, open the **Maven** panel (right edge), then
**Lifecycle**, and double-click **package** (or run `mvn package`). You get
`target/test-case-manager.jar`.

**2. (Optional) Bring your current suites along.** Stop the app, right-click your `data` folder, and choose
**Send to > Compressed (zipped) folder**. You get `data.zip`.

**3. Create the server.** At **lightsail.aws.amazon.com**, click **Create instance**:
- Region: the one closest to you
- Platform **Linux/Unix**, then **OS Only**, then **Ubuntu 24.04 LTS**
- Plan: **$7/month (1 GB)**. That's plenty for five people.
- Name it `qis` and click **Create instance**.

**4. Give it a fixed address and open HTTPS.** Open the instance, then the **Networking** tab:
- **Attach a static IP** (free while it's attached). Do this *before* step 6, because the web address is
  based on the IP.
- Under **IPv4 Firewall**, click **Add rule** and choose **HTTPS** (port 443). Leave SSH (22) and HTTP
  (80) open. HTTP is needed to get the certificate, and it redirects to HTTPS.

**5. Upload the files.** On the instance page, click **Connect using SSH**. A terminal opens in your
browser. Use its **⋮ menu (top right) > Upload file** for each of these:
- `test-case-manager.jar` (from `target`)
- `setup.sh`, `update.sh`, `backup.sh`, `qis.service` and `Caddyfile` (from `deploy`)
- `data.zip`, if you made one

**6. Run the setup** in that terminal:

```bash
sudo bash setup.sh
```

At the end it prints your address, something like **`https://13-245-10-7.sslip.io`**. That's a free
web address made from your static IP, with real HTTPS. If you have your own domain, first point it at the
static IP (an A record), then run `sudo bash setup.sh qis.yourdomain.com` instead.

**7. Sign in** at that address. Share it with the other four testers.

**Installing a new version:** build the jar again (step 1), upload it in the browser terminal, then run
`sudo bash update.sh`. Your data stays. The previous version is kept so you can go back.

**Backups:** run `sudo bash backup.sh`, then use **⋮ > Download file** to save the zip it names to your PC.
Do this regularly, and **always before your AWS Free plan ends**. Lightsail **Snapshots**
(on the instance page) back up the whole server too, at $0.05 per GB per month.

**Useful commands on the server:**

| What | Command |
|---|---|
| Watch the app log | `sudo journalctl -u qis -f` |
| Restart the app | `sudo systemctl restart qis` |
| Is it running? | `sudo systemctl status qis` |
| Where the data is | `/opt/qis/data` |

**Costs:** the $7/month plan is charged hourly while the instance exists, *even when it's stopped*.
Delete the instance (and release the static IP) when you no longer need it.

## Signing in

Only these five accounts can sign in. There's no sign-up page.

| Name | Email |
|---|---|
| Arenaho Muhali | arenaho.muhali@testflow.local |
| John Smith | john.smith@testflow.local |
| Maria Doe | maria.doe@testflow.local |
| Thabo Nkosi | thabo.nkosi@testflow.local |
| Priya Naidoo | priya.naidoo@testflow.local |

- **First sign-in:** everyone starts with the temporary password **`Welcome@TestFlow1`** and must choose their
  own password straight away (at least 8 characters, with a letter and a number). You can change the
  temporary password in `application.properties` (`tcm.initial-password`) *before the first start*.
- **Your own suites:** each person only sees the suites they uploaded, with their own results. Nobody
  else can open, change or download them.
- **Tested by** is filled in automatically with the signed-in person's name.
- **Account menu** (your name, top right): your profile (name, job title, and your numbers), change
  password, and sign out.
- After 5 wrong passwords, an account is locked for 5 minutes. A session ends after 12 hours without
  use, when you sign out, or when the app restarts.
- Passwords are stored only as salted PBKDF2 hashes in `data/users.json`, never as text.

**Changing a name or email:** stop the app, edit `data/users.json`, and start the app again.

**Forgotten password:** stop the app, set that person's `"passwordHash"` to `null` in
`data/users.json`, and start the app. They can then sign in with the temporary password and choose a new one.

**Suites from before accounts existed** are given to the first account (Arenaho Muhali) the first time the
new version starts.

## File formats it understands

You can upload an **Excel file** (.xlsx, .xlsm, .xls) or an **HTML report** (.html, .htm), such as a test case
report exported from another tool. For HTML, every table on the page is read like a sheet, so the same
column names below apply. Line breaks in a cell (`<br>`, lists) are kept, so "Step 1 ...<br>Step 2 ..." gives
separate steps, and cells holding only a dash (—) count as empty. An expected result written as
"Step 2: ... Step 5: ..." is put on those steps. An HTML upload downloads (Download Excel) as a new workbook
with a **Test Cases** sheet that you can upload again.

### Excel and HTML columns

Columns are found by their header name, so order, extra columns and small wording differences
don't matter (`Test_Steps`, `Test Steps` and `Steps` all work). The header row doesn't have to be the
first row, and every visible sheet in the workbook is read.

**Layout A: one row per test case.** All the steps are in one cell, either on separate lines or
numbered on one line ("1. Open site 2. Log in"). If the expected result cell is numbered the same way,
each step gets its own expected result. Otherwise it's shown as the test case's expected result.

| TC_id | Test_Case_Description | Test_Steps | Expected_Results |
|---|---|---|---|
| TC_001 | Add one item to cart | 1. Open product. 2. Click Add to Cart. | Cart shows 1 item |

**Layout B: one row per step.** The ID and title are only on a test case's first row, and the rows
below it are its steps.

| ID | Title | Test Step | Step Action | Step Expected |
|---|---|---|---|---|
| 158137 | Upload documents | | | |
| | | 1 | Navigate to Policy Manager | Landing page is displayed |
| | | 2 | Click "Upload" | Sub-menu is displayed |

Recognised columns (any one name per row is enough):

| Meaning | Header names |
|---|---|
| ID | ID, TC ID, Test Case ID, TC No |
| Title | Title, Test Case Name, Test Case, Summary, Test Case Description, Description |
| Steps (one cell) | Test Steps, Steps, Procedure |
| Step action (one per row) | Step Action, Action, Step Description, Step |
| Step number | Test Step, Step No, Step Number |
| Expected | Expected Result(s), Expected, Expected Outcome, Step Expected |
| Also read | Preconditions, Test Data (or Sample Data), Priority (or Criticality, Severity), Test Scenario, Status, Actual Result, Comments |

Any other columns are kept and shown under "More details from the spreadsheet". If the sheet already
has a Status column with Pass, Fail, Blocked or N/A, those results are imported too.

## Using it

The layout follows a Test Plans style:

- **Projects.** Every test suite belongs to a project. Choose the project in the sidebar; its page lists its suites, and a
  suite's page lists its sub-suites (scenarios).
  - When you upload an Excel file (or start an empty suite), the app asks where it goes: **Add to an existing
    project** (the project you're looking at is picked) or **Create a new project**.
  - Click a project to see its page: run progress for **all its suites together**, a **Suites** tab (one row per
    suite with its progress, run %, pass rate and counts; click a row to open it) and a **Chart** tab (a donut
    for the whole project, the outcome summary, and a bar per suite).
  - **Download Excel** on a project page gives a project report: a Chart sheet for the whole project, a
    "By suite" sheet with a whole-project total, and "All test cases" with each one's suite.
  - The project's ⋮ menu renames or deletes it. Deleting a project deletes all its suites. A suite's ⋮ menu has
    **Move to another project**. Each person has their own projects.
  - Suites uploaded before projects existed are put in a project called **General**, which you can rename.

- **Left: Test Suites.** Each uploaded Excel file is a suite. If a file has several scenarios (or
  several sheets), they appear as sub-suites under it. Click one to see only those test cases.
  Use the upload button there (or drag a file onto the page) to add another suite.
- **Run panel** (top of every suite): % run, one tile per outcome (click a tile to filter the list to
  it, click again to clear), and a strip with one segment per test case coloured by its outcome
  (click a segment to open that test in the runner).
- **Table.** Click a column header to sort (click again for descending, a third time for the sheet's
  order). Drag a header's right edge to resize a column, and double-click the edge to reset it. Each
  header's ⋮ menu can sort, hide the column, show hidden columns, or reset widths. Your sort, widths
  and hidden columns are remembered in your browser. The runner steps through tests in the order shown.
- **On a phone**, the suite list slides in from the ☰ button at the top left.
- **Execute tab.** This is the list of test points with Outcome, Order, Test Case Id, Assigned To,
  and Last run (who ran it and when).
  - The **⋮** menu on a row (or right-click) offers **Run**, **Mark outcome** (Passed, Failed, Blocked,
    Not applicable) and **Reset test to active**.
  - Tick several rows, then use **Mark outcome** to set them all at once, or **Run selected** to run
    them in order.
  - Click a title to open it in the test runner.
  - The **Outcome summary** table under the list shows how many tests are in each outcome, plus the
    run percentage and pass rate.
- **Test runner.**
  - Mark each step ✓ passed or ✗ failed.
  - **Screenshots per step.** After you mark a step, it asks for its screenshot. Press **Ctrl+V** to paste one
    from the clipboard (for example after **Win+Shift+S** or **PrtScn**), drop an image file onto the step, or
    click **Add screenshot** to browse. The step outlined in blue is where a pasted screenshot goes. Click a
    step to choose it, and marking a step chooses it too. A step can have several screenshots. Click a
    thumbnail to see it full size (← → to move between them), and use × or **Delete** to remove one.
    A test case without steps has one **Evidence** area instead. PNG, JPG and GIF up to 10 MB each. A failed step asks what went wrong. Any failed step sets the
    test to Failed, and all steps passed sets it to Passed. You can still pick the outcome yourself.
  - Fill in the actual result and a comment. Everything saves automatically.
  - Keyboard: **P** passed, **F** failed, **B** blocked, **J** next test, **K** previous, **Esc** close.
- **Edit a test case.** Click **Edit** in the test runner, or **⋮ → Edit test case** on a row. You can change
  the title, test case ID, priority, scenario, preconditions, test data and overall expected result, and the
  steps: change their text, **Add step**, remove a step (🗑), or move it with ↑ ↓. Steps you keep keep their
  result and screenshots; removing a step that has screenshots asks first and deletes them when you save.
  **Save changes** (or Ctrl+Enter) saves; Esc or Cancel asks before throwing changes away.
  The edits show in the table, the runner, the Word documents and **Download Excel**: the downloaded workbook
  has the edited text written back into your own sheet. With one row per step, the steps go back into their
  rows, extra steps get new rows inserted under them, and rows of removed steps are emptied. With all steps
  in one cell, the cell is rewritten as "1. … 2. …".
- **Write your own test cases.** **New test case** (above the table, or in the suite's ⋮ menu) opens an empty
  form: title, ID, priority, scenario, preconditions, test data and steps. **Add test case** saves it as the
  next number; **Save and add another** saves and opens a fresh form. Inside a sub-suite, the scenario is filled
  in for you. To start without a spreadsheet, click **+** next to "Test suites" (or **Start an empty suite** on
  the first page), name the suite, and write its test cases.
- **Delete a test case:** **⋮ → Delete test case** on its row. It asks first, then deletes the test case with its
  results and screenshots; the ones after it move up a number so they stay 1 to N.
- **In Download Excel:** test cases you add are written at the end of your sheet, and the rows of deleted ones
  are emptied. A suite you started in the app downloads with a **Test Cases** sheet (one row per step, with the
  outcomes) that you can upload again as it is. When you upload a downloaded file again, its Results sheet is
  skipped, so nothing is imported twice.
- **Chart tab.** A donut of outcomes with the total in the middle and the count on each slice. The
  outcome table sits next to it.
- **Download Excel** (next to Upload Excel) gives you back **your own spreadsheet with the results
  filled in**:
  - Each test case's row gets its **Outcome**, Actual Result, Comment, Executed By and Executed At.
    If your sheet already has a Status, Actual Result or Comments column, that one is filled in.
    Otherwise new columns are added at the end.
  - In a one-row-per-step sheet, each step row also gets that step's
    outcome and comment.
  - A new **Chart** sheet has the outcome table (count and % per outcome, run %, pass rate) and an
    Excel doughnut chart.
  - A **Results** sheet lists every test case on one tidy row.
  - Suites uploaded before this version have no stored copy of the original file, so they download
    as a new workbook with the Chart and Results sheets. Upload the file again to get the full version.
- **Word test evidence documents.** Each one is named `N. Title.docx` and has the heading, a details
  table (suite, test case ID, scenario, priority, preconditions, test data, and outcome / tested by /
  date), then every step with its expected result and a box under it with **the screenshots you added in
  the app**, scaled to fit the page. Steps without one keep an empty box you can still paste into in Word.
  A test case without steps gets one Evidence box.
  - One test: **⋮ → Download Word document** on its row, or **Download Word** in the test runner.
  - Several: tick test points and click **Word docs (n)** to get a zip. With nothing ticked, the
    button says **Word docs (all)** and zips every test point in the suite or sub-suite you're viewing.
- **Delete suites in bulk.** Tick suites in the Test Suites panel (or **Select all**) and click
  **Delete (n)**. This removes their results and the stored copy of their Excel file.
- The **⋮** next to the suite title also has **Rename suite**, **Reset all tests to active** and
  **Delete suite**.

Outcomes: Passed, Failed, Blocked, Not applicable, and Active (not run yet).

## Test case generation

Pick **Test case generation** in the left menu, choose a project, give the test design a name and add documents:
PDF, Word (.docx), Excel, pictures (PNG, JPG, GIF, BMP), text, Markdown, CSV, HTML, or API files (JSON, YAML, XML).
Up to 12 files and 25 MB in total. **Your instructions for Egoli** are optional: paste requirements, or say what to
focus on (for example "only the upload journey" or "write test data as file names"). They go with every stage.

It runs in the background in five stages: read pictures (and scanned PDFs) with the vision model, find the
requirements, draw the business process flow, group the testing into test scenarios, then write the test cases
scenario by scenario. You can leave the page; come back to the list to open it.

**Pause and Continue generating.** So nothing times out, a run pauses itself after a few minutes (4 by default,
`tcm.generation.minutes-per-run`) and keeps everything done so far. Click **Continue generating** to carry on from
where it stopped; nothing is asked twice. You can also **Pause** it yourself, and if it stops on an error, or the app
restarts, **Continue generating** picks up from the last finished step. **Start over** runs everything again.

Egoli follows the AJM Holdings test design rules:

1. Only what is in the document: no made-up processes, screens, fields, statuses, messages, systems or rules.
2. No guessing: if the document doesn't say what should happen, it becomes a question for the BA.
3. One clear expected result per step, never "either...or".
4. Different test data for the same steps goes in one test case, one data value per step.
5. Small checks of the same scenario (blocked, message shown, nothing saved) are kept together in one test case.
6. No duplicates, even under another label (Integration, Boundary, Negative); the one kept gets one priority.
   The app also drops test cases with identical steps, keeping the higher priority.
7. Contradictions aren't resolved: they become a question naming both sections.
8. No vague words (appropriate, correct, valid, typical, gracefully, successfully, user-friendly, accordingly)
   on their own; the app warns about any test case that still uses them.
9. Manual or Automation: each test case is marked as an automation candidate (exact, repeatable, regression, API,
   calculation, validation or data-driven checks) or Manual (needs judgement, one-off, hardware or third parties, or
   an open question), with the reason. Click the badge on a test case to change it.

Questions for the business analyst are shown on the **Questions** tab, in the **Notes** column of the test case
Excel (for questions about a test case), and on a **Questions for BA** sheet (for gaps with no test case).

Results: **Process flow** (diagram and steps), **Traceability matrix**, **Test cases**, **Requirements**, **Questions**.

Downloads:

| Download | What it is |
|---|---|
| Test cases (Excel) | `ID, Title, Test Step, Step Action, Step Expected, Execution Type, Notes`: a row per test case, then a row per step; Execution Type is Manual or Automation; plus the Questions for BA sheet |
| Traceability matrix (Excel) | Traceability Matrix, Test Scenarios, Test Cases, Questions for BA and Summary sheets |
| Business process flow (Word) | Summary, actors, the diagram, process steps, requirements and questions |
| Flow diagram (PNG or SVG) | The diagram on its own |
| Everything (zip) | All of the above |

**Change the test cases** (after they're written), in two ways:

- **Your prompt**: tell Egoli what to add, change or remove, for all test cases or one scenario, e.g. "Add a test for
  an expired policy" or "Split TC 4 into one test per user role". Quick suggestions are offered.
- **Requirements changed**: add the new version of the BRS as a file (PDF, Word, Excel, pictures, text) or paste just
  the changes. Egoli compares it with the current requirements and marks each one **New**, **Changed** or **Not
  applicable**, then updates only the test cases they affect: new test cases for new requirements, changed ones for
  changed requirements, and test cases that only checked a dropped requirement are removed. Not-applicable
  requirements stay in the matrix (struck through) but don't count towards coverage.

Nothing changes unless it all works, every change is listed under "Changes so far" (who, when, what was added,
changed and removed), and **Undo last change** puts back the test cases and requirements as they were. The
project made from the test design follows every change, and the undo too; test cases you already ran or edited are kept.

When it's done, the test cases become a project in Test management by themselves (a new one, or the one you chose), ready
to run, with the Requirements, Process flow, Traceability and Source tabs (preconditions, test data, priority, scenario,
requirements and notes are kept). Download Excel on that suite gives the Excel
file with your results.

### Setting up the Groq API key

All keys live in one file, `keys.properties`, in the project folder next to `pom.xml`. Nobody enters a key in the
app, and the file is left out of git and out of the built jar.

1. Create a free key at https://console.groq.com/keys (it starts with `gsk_`).
2. Paste it after `groq.api-key=` in `keys.properties` and save. The app picks it up straight away, with no restart.

**On the server**, the file is `/opt/qis/keys.properties`. `setup.sh` installs it if you upload it with the other
files. To add or change it later, edit it with `sudo nano /opt/qis/keys.properties`. `update.sh` doesn't touch it.
`backup.sh` doesn't include it, so keep your own copy of the key somewhere safe.

The key never goes to the browser. If the file has no key, the app uses `tcm.groq.api-key` or the `GROQ_API_KEY`
environment variable. Without any key, a generation stops with an error saying the key is missing.

Models: `openai/gpt-oss-120b` for text and `qwen/qwen3.8-27b` for pictures. To use others, set `groq.text-model` or
`groq.vision-model` in `keys.properties`. On Groq's free plan a long BRS can take several minutes, because the app
waits when Groq asks it to slow down.

The documents are sent to Groq to be read. Don't upload anything your company doesn't allow to leave its systems.

## Project layout

```
src/main/java/com/tcm/
  TestCaseManagerApplication.java   starts the app
  model/          Project, Suite, TestCase, Step, Status, Screenshot, User
  excel/
    WorkbookReader.java     Excel file -> rows of text (Apache POI)
    TestCaseExtractor.java  rows -> test cases (both layouts, header detection)
    StepSplitter.java       "1. ... 2. ..." -> separate steps
    ExcelExporter.java      results -> .xlsx (written into the original, plus Chart and Results sheets)
    ExcelParser.java        reader + extractor together
    HtmlTableReader.java    HTML report tables -> rows of text (for .html uploads)
  word/WordExporter.java      test case -> Word evidence document (.docx), and zips of them
  service/SuiteService.java   keeps suites (each with its owner), saves to data/suites.json
  service/UserService.java    the five accounts, password hashing, lockout (data/users.json)
  service/SessionService.java signed-in sessions
  service/KeyFile.java        reads keys.properties (all the keys the app uses)
  web/AuthController.java     sign in / out, profile, change password
  web/AuthInterceptor.java    blocks /api calls without a signed-in session
  web/ProjectController.java  projects API and project report
  web/SuiteController.java    REST API
  web/ApiErrors.java          error messages as JSON
  web/GenerationController.java  test case generation API (upload, progress, downloads, save to project)
  gen/                        test case generation
    Generation.java           one run: requirements, flow, scenarios, test cases, questions
    GenerationService.java    the pipeline and the prompts (with the test design rules); data/generations/
    DocumentReader.java       PDF, Word, Excel, pictures, text, API files -> text and pictures
    GroqClient.java           calls Groq, waits and retries when rate limited
    AiSettings.java           the Groq key and models (from keys.properties)
    DesignExporter.java       test case Excel, traceability Excel, flow Word document, zip
frontend/                     the front end: React, Mantine and TypeScript (frontend/README.md); built into the jar
src/main/resources/static/
  practice/                   the practice site that the automation samples run on
  vendor/                     Mermaid 10.9.1 (draws the flow diagram; MIT licence)
src/test/                     tests using the two sample files
samples/                      the two sample spreadsheets
deploy/                       AWS Lightsail setup: setup.sh, update.sh, backup.sh, qis.service, Caddyfile
```

## API

Every `/api` address except sign-in needs a signed-in session, and works only on your own suites.

| Method | Path | What it does |
|---|---|---|
| POST | `/api/auth/login` | Sign in: `{"email":"...","password":"..."}` (sets the session cookie) |
| POST | `/api/auth/logout` | Sign out |
| GET / PATCH | `/api/auth/me` | Your profile / update `{"name":"...","jobTitle":"..."}` |
| GET | `/api/auth/stats` | Your numbers (suites, test points, run by you, pass rate) |
| POST | `/api/auth/password` | Change password: `{"currentPassword":"...","newPassword":"..."}` |
| GET | `/api/projects` | Your projects, with totals across their suites |
| POST | `/api/projects` | New project: `{"name":"..."}` |
| PATCH / DELETE | `/api/projects/{id}` | Rename `{"name":"..."}` / delete (with all its suites) |
| GET | `/api/projects/{id}/export` | Project report (.xlsx): chart, totals per suite, all test cases |
| GET | `/api/projects/{id}/design`, `/design/versions/{n}`, `/design/matrix` | Requirements, process flow and live traceability matrix of a generated project |
| GET | `/api/projects/{id}/design/matrix/{format}` | The matrix as `xlsx` or `pdf` |
| POST | `/api/projects/{id}/design/flow.pdf` | The flow diagram as a PDF (multipart `file`, the PNG drawn in the browser) |
| GET | `/api/suites` | List suites with counts |
| POST | `/api/suites` | Upload an Excel file or HTML report (multipart field `file`, plus `projectId`) |
| GET | `/api/suites/{id}` | A suite with all its test cases |
| PATCH | `/api/suites/{id}` | Rename `{"name": "..."}` and/or move `{"projectId": "..."}` |
| DELETE | `/api/suites/{id}` | Delete a suite |
| PUT | `/api/suites/{id}/testcases/{number}` | Update one test: `{"status":"PASS","actualResult":"...","comment":"...","executedBy":"...","steps":[{"index":0,"outcome":"FAIL","comment":"..."}]}` (send only what changes) |
| POST | `/api/suites/{id}/outcome` | Same outcome on several tests: `{"numbers":[1,2,3],"status":"NOT_APPLICABLE","executedBy":"..."}` |
| POST | `/api/suites/{id}/reset` | Reset all tests to active |
| POST | `/api/suites/delete` | Delete several suites: `{"ids":["ab12cd34","ef56gh78"]}` |
| POST | `/api/suites/create` | New empty suite: `{"name":"...","projectId":"..."}` |
| POST | `/api/suites/{id}/testcases` | Add a test case (same body as editing, plus optional `"sheet"`); it gets the next number |
| DELETE | `/api/suites/{id}/testcases/{number}` | Delete a test case; the ones after it are renumbered |
| PUT | `/api/suites/{id}/testcases/{number}/details` | Edit a test case: `{"title":"...","externalId":"...","priority":"...","scenario":"...","preconditions":"...","testData":"...","expectedResult":"...","steps":[{"from":0,"action":"...","expected":"..."},{"from":null,"action":"new step"}]}` (`from` = the step's old position, 0-based, or null for a new step). Optional `"requirements":["REQ-001"]` links it to requirements; leave it out to keep the links |
| POST | `/api/suites/{id}/testcases/{number}/screenshots?step=2` | Add a screenshot (multipart field `file`) to step 2; leave out `step` for a test without steps |
| GET | `/api/suites/{id}/screenshots/{shotId}` | The screenshot image |
| DELETE | `/api/suites/{id}/testcases/{number}/screenshots/{shotId}` | Delete a screenshot |
| GET | `/api/suites/{id}/testcases/{number}/word` | Word evidence document for one test case |
| GET | `/api/suites/{id}/word-zip?numbers=1,4,7` | Zip of Word documents (leave out `numbers` for all) |
| GET | `/api/suites/{id}/export` | Download the uploaded workbook with results filled in, plus Chart and Results sheets |
| GET | `/api/generations?projectId=...` | Your test designs in a project |
| POST | `/api/generations` | Start one (multipart: `projectId`, `name`, optional `notes` and `files`) |
| GET / DELETE | `/api/generations/{id}` | A test design with all its results / delete it |
| GET | `/api/generations/{id}/progress` | Live progress: stage, percent, scenarios with finished titles, wait and retry |
| POST | `/api/generations/{id}/retry` | Start over from the same documents |
| POST | `/api/generations/{id}/continue` | Continue generating from where it paused or stopped |
| POST | `/api/generations/{id}/pause` | Pause after the step it's on |
| POST | `/api/generations/{id}/prompt` | Your own prompt for the test cases: `{"prompt":"...","scenarioId":"TS_02"}` (scenario optional) |
| POST | `/api/generations/{id}/requirements` | Updated requirements (multipart: `files` and/or `text`): new, changed and not-applicable requirements, then the test cases |
| POST | `/api/generations/{id}/undo` | Undo the last prompt or requirements change |
| PUT | `/api/generations/{id}/cases/{number}/execution` | Mark a test case `{"execution":"Manual"}` or `"Automation"` |
| POST | `/api/generations/{id}/save` | Save the test cases to a project as a suite: `{"projectId":"...","name":"..."}` (both optional) |
| POST | `/api/generations/{id}/flow-image` | The diagram as drawn in the browser (multipart `file`, PNG), for the Word document |
| GET | `/api/generations/{id}/download/{what}` | `testcases`, `traceability`, `flow`, `diagram` or `all` |
| GET | `/api/generations/formats` | The file types it reads |

## Settings

In `src/main/resources/application.properties`:

- `server.port`: change it if 8080 is taken
- `tcm.data-dir`: where results are saved
- `spring.servlet.multipart.max-file-size`: the upload limit (25 MB by default)
- `tcm.keys-file`: where the keys file is (default `keys.properties`)
- `tcm.groq.api-key`: a Groq key to use when `keys.properties` has none
- `tcm.generation.minutes-per-run`: how long a generation runs before it pauses itself (default 4; 0 = never)
- `tcm.secure-cookie`: `true` when the app is reached over HTTPS (the AWS setup sets this for you)
