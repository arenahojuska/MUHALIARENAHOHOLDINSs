# AJM Holdings / StepCraft front end

Every screen of the app (Test management, Test case generation and Automation), in TestFlow blue:
React 19 + Vite + TypeScript + Mantine 9, Tabler icons, dnd-kit (drag and drop), self-hosted fonts
(Poppins for headings, Inter for text, JetBrains Mono for locators).

## Run it (start the Java app on :8080 first)
```
cd frontend
npm install
npm run dev        → http://localhost:5173
```

## What is where
- `src/components/AppLayout.tsx` – navy sidebar (workspace + project sections, project switcher), top bar
  with greeting, search (Ctrl K), notifications, avatar. Collapses to a menu on phones.
- `src/pages/ScriptsPage.tsx` – project scripts: cards with how-created tag, last 10 runs, status, Run.
- `src/pages/ScriptEditorPage.tsx` + `src/editor/` – the editor: steps, action cards (one open at a time), drag and drop, the
  "Add an action" palette, data tables, run options, settings. `model.ts` has the rules, `sentence.ts` the plain-English lines.
- `src/pages/GenerationPage.tsx` – live progress for Test case generation: progress ring, live status,
  counters, 4-stage pipeline, rate-limit countdown, live feed of scenarios and test cases (asked from the server every
  2 seconds while it runs), then the result. The parts are in `src/gen/`.
- `src/pages/TestManagementPage.tsx`, `SuitePage.tsx` + `src/tm/` – projects, suites, the test runner, and the Requirements,
  Process flow, Traceability and Source tabs.
- `src/App.tsx` – the addresses. Each page's code is loaded when it's first opened.
- `src/pages/CreateScriptPage.tsx` – "How do you want to create your first script?" (3 ways).
- `src/theme.ts` + `src/styles.css` – the ONLY places colours, fonts, radius and shadows are defined.
- `src/api/types.ts` – screen data shapes; `src/api/client.ts` – fetch helper.

## Connect to Spring Boot
- Dev: Vite proxies `/api` to http://localhost:8080 (see `vite.config.ts`).
- Build: `npm run build` writes `dist/`. The Maven build runs it with its own Node (frontend-maven-plugin,
  installed into `frontend/node/`), copies `dist/` into the jar as `static/`, and Spring Boot serves it at
  **http://localhost:8080** (any address without a file gets index.html, except /api and /practice; old /app/…
  addresses go to the same page without /app).
- One jar with everything (stop the Java app first – the PC has 7.8 GB RAM):
  `mvn -DskipTests package` → `target\test-case-manager.jar`.
- Java tests only, without building the front end: `mvn test -Dskip.installnodenpm -Dskip.npm`.
- API calls: `src/api/client.ts` (fetch + errors), `automation.ts` and `testManagement.ts` (the endpoints),
  `raw.ts` (the JSON the server really sends) and `map.ts` (raw JSON → the screens' `types.ts`).
  `session.tsx` holds the signed-in user and chosen project.
