# Headless automation

- [x] Headless decoder uses shared framing (PR #32)
- [x] Viewpoint ordering from DA3 azimuths (`ViewOrdering.kt`, tests in `ViewOrderingTest.kt`)
- [x] Mesh-detail fallback 64 -> 48 -> 32 on repair/intersection failure (`ReconstructionOptions`)
- [x] Skip duplicate viewpoints (< 10 degrees), never below four views
- [x] Window offset tolerance 10% -> 20% of shared depth (`WINDOW_OFFSET_TOLERANCE`)
- [x] CLI simplification: `HeadlessArgs.kt` (directory input, defaults, auto output folder, empty-dir cleanup); legacy and `--job` forms unchanged
- [x] Detail fallback retries only detail-dependent failures (`DetailFallback.kt`)
- [ ] Ordering is unstable for ambiguous (blank back) views; averaging two estimates was tried and reverted (alignment succeeded 1/4 vs 3/4 shuffles)
- [ ] Dependabot alerts: API returns 403 from this session; nothing changed
- [ ] Reconstruction quality: nine-image result is fragmentary; inputs (near-duplicate fronts 6/8 with different poses, mixed scales) are the likely limit

## Review

Nine images, no hand-ordering or tuning: order 1,8,5,4,2,7,3,6 (9 skipped as duplicate of 5), 64 -> 48 cells
fallback, unrigged and humanoid GLBs exported. Geometry is fragmentary (scattered torso/head patches).

CLI: `run --args="<images-dir> --models <dir>"` completed the nine-image set with no other arguments. Failed runs leave no output folder; identical rerun accepted.

Large renders only (6-9) via CLI: identical to the earlier four-view run (64 -> 48 -> 32 cells, fragmentary); resolution was not the limit.

## Dependabot (build classpath)

GitHub's alert API is not readable from the agent session (403). The Gradle build classpath (AGP 8.7.3) was resolved
and checked against OSV instead: 60 advisories (3 critical, 22 high, 32 moderate, 2 low) across 14 artifacts, all
transitive build-tool dependencies (netty, bouncycastle, guava, protobuf, jose4j, jdom2, commons-compress).
`buildscript` constraints in the root `build.gradle.kts` raise them to fixed releases. Remaining: kotlin-gradle-plugin
2.1.21 (fixed only in 2.4.20-Beta1; not upgraded). Revisit the constraints when AGP is upgraded.
Verified: `:androidApp:assembleDebug` and `:shared:desktopTest` (98 tests) pass; headless tests pass.

Proof the constraints reach the plugin class loader (not just `buildEnvironment`): `scripts/plugin-classpath-probe.init.gradle.kts`
prints the jar the loaded Android Gradle Plugin resolves each class from. Without the constraints: netty-codec-http2-4.1.93,
bcprov-1.77, guava-32.0.1, protobuf-3.22.3, commons-compress-1.21, jdom2-2.0.6. With them: 4.1.137, 1.85, 33.7.2, 3.25.5, 1.26.0, 2.0.6.1, commons-lang3 3.18.0.

## Launcher icon

Android showed the full-bleed square as a small image on a white circle (legacy icon adaptation). Added an adaptive icon
(`mipmap-anydpi-v26/ic_launcher.xml`, artwork as the background layer) so the launcher mask is filled edge to edge.
minSdk is 28, so every supported device uses it; the legacy PNGs remain as fallbacks. Desktop icons unchanged.

## Issue #31: central "GitHub Pages Deploy" build failing

Reproduced locally with `./gradlew -p webApp jsBrowserDistribution`. Two causes, both fixed:
1. `webApp/settings.gradle.kts` used `FAIL_ON_PROJECT_REPOS`, which rejects the Node.js/Yarn download repositories Kotlin/JS adds to the project
   ("repository 'Distributions at https://nodejs.org/dist' was added by unknown code"). Now `PREFER_SETTINGS` with the same two ivy repositories declared in settings.
2. `ViewOrdering.kt` (commonMain, compiled for JS) used JVM-only `Math.round`/`Math.toDegrees` since PR #32. Now `kotlin.math`.
Regression test: `scripts/test_common_main_portable.py` rejects JVM-only APIs in commonMain. Not verified here: the central workflow itself (log unreadable from this session).
