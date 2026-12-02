# Experimental web workspace

Build independently from the Android SDK and desktop Compose dependencies:

- `./gradlew -p webApp jsBrowserDevelopmentRun`
- `./gradlew -p webApp jsBrowserDistribution`

Serve the static production distribution (`webApp/build/dist/js/productionExecutable`) with any ordinary HTTPS static host. No paid backend, authentication proxy, model service or database is required. The production distribution is also published on GitHub Pages: the central "GitHub Pages Deploy" workflow builds `./gradlew -p webApp jsBrowserDistribution` and commits the result to this repository's `gh-pages` branch (a `Deploy <sha>` commit by `github-actions[bot]`), which GitHub's `pages-build-deployment` serves. That workflow is not in this repository and its definition could not be read from here. The distribution also carries `LICENSE`, `THIRD_PARTY_NOTICES.md` and `licenses/` at the site root, so a deploy that copies the whole `productionExecutable` directory publishes them; the `gh-pages` content checked on 2026-12-02 predates that and has only `index.html`, `webApp.js`, `webApp.js.map` and `workspace.css`.

The web UI is native HTML for reliable browser file selection and downloads, rather than duplicating reconstruction algorithms or requiring a JVM in the browser. It compiles the same common Kotlin reference framing, EEJ2 encoding, EER1 envelope and model packet reader, and software preview renderer. Add, order and remove references (a removed reference leaves an Undo residue in its slot for 4 s; tap a reference to enlarge, zoom and pan it), choose detail/masking/rigs, export the job, open the real Colab notebook in a separate browser tab, and import its result. Select completed rig variants, rotate (drag, wheel zoom, or the Rotation and Tilt sliders) and toggle texture, wireframe and joints, and download the original GLB. Nothing is ever disabled: a blocked act (Export Colab job with fewer than four references, Export GLB with no result) shakes and focuses the control that satisfies it. References, order, settings and the imported result (up to 64 MiB) are kept in IndexedDB and restored on reload; if IndexedDB is missing or full the page works the same and simply starts empty. The page ships a strict Content-Security-Policy (`default-src 'none'`, own script and style only). The visual system is monochrome (red only for failure) and honours `prefers-reduced-motion`. No local model installation is offered in the browser; Android and desktop retain their existing local execution.

Browser result files are limited to 128 MiB because the browser adapter reads them into memory; JVM stream budgets remain unchanged. The browser validates shared model limits and the original GLB's embedded geometry, indices, colors/UVs, texture and skin data. It does not independently recalculate exporter normals or enforce byte-for-byte reproduction of generated GLB JSON, because numeric behavior differs across platforms; the JVM importer retains exact exporter verification. Browser preview runs on the JS event loop, so large models may be slow. Browser OAuth, CORS-supported runtime proxy transfer, background execution, PWA/offline caching, hosting and actual device/browser tests remain outstanding. Browser file selection and Colab execution are explicit. No credentials or reference data are sent by the web workspace itself.

`./gradlew -p webApp jsBrowserTest` runs the conformance suite (no `disabled`, no ellipses or prose, 48px targets, named controls, one Hero, strict CSP) and behaviour tests in headless Chromium; `webApp/karma.config.d` supplies a no-sandbox launcher (set `CHROME_BIN`) and serves the page's own sources to the tests. CI should compile the static distribution and run browser tests before deployment through the central workflow catalog. Do not copy a local release workflow into this repository.

Checks are provided by the central workflow catalog; do not copy a local workflow into this repository. What exists and what is requested is under [Automated checks](#automated-checks).

## Automated checks

What this repository's Actions history showed on 2026-12-02 (read through the GitHub REST API; the central workflows' own definitions are not readable from here):

| Check | Where it runs | What it covers |
| --- | --- | --- |
| CodeQL (shown as `PR #n` on pull requests and `Push on main`) | GitHub-managed, on every pull request and main push | static analysis of the Kotlin sources, which needs a successful build to analyse |
| Automatic Dependency Submission (Gradle) | GitHub-managed, on every push | feeds the dependency graph and Dependabot alerts |
| `pages-build-deployment` and the central "GitHub Pages Deploy" | after a merge to main | builds and publishes the web distribution |
| Release packaging (`ci-validation`, `android-github-release`, `desktop-package`) | central catalog, main-branch builds | native matrix, Linux model-backed smoke test, installers, release tag |

No run among the 40 most recent shows the unit tests, the browser tests or a web-distribution build executing on a pull request. Whether the central `ci-validation` also runs on pull requests could not be observed.

What a contributor can run locally, which is the whole PR-time test suite until the request below is acted on:

~~~sh
./gradlew :shared:desktopTest :androidApp:testDebugUnitTest :desktopApp:compileKotlin :androidApp:assembleDebug
./gradlew -p headless test
./gradlew -p webApp jsBrowserDistribution jsTest     # jsTest needs CHROME_BIN
python3 -m unittest discover -s scripts -p 'test_*.py'
~~~

Requested from the central catalog (recorded in `.github/workflow-request.yml`, `new_workflow_request`): a `pull_request` job set that runs those four commands, with JDK 21 and the Android SDK platform 37 / build-tools 36 on the first, JDK 17 on the second, a Chrome for the third, and no secrets. The model-backed and native tests stay in the release path because they need the native build and the model downloads.
