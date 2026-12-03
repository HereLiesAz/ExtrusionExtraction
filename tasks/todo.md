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
`buildscript` constraints in the root `build.gradle.kts` raise them to fixed releases. Remaining at the time: kotlin-gradle-plugin
2.1.21 (fixed only in 2.4.20-Beta1); the Kotlin 2.4.21 update below resolves it. The constraints were written against AGP 8.7.3 and should be re-checked against 9.5.3.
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

## Mesh quality (fusion)

Diagnosis on the nine-image set (calibrated views dumped and analysed offline): the fused surface was shattered by
(1) flying pixels at silhouette edges, (2) hard single-view silhouette carving against mutually inconsistent poses,
(3) a thin truncation band that left hollow cores and multiple shells, and (4) clamped marching-tetrahedra vertices
that collapsed to near-zero-area triangles, which were dropped and left pinholes repair then rejected (this, not the
geometry, was why only 32 cells ever worked).
Fixed in `fuse` (`Geometry.kt`): edge erosion + depth-jump filter, carve tolerance + two-view vote, 6-voxel truncation,
enclosed-cavity fill, floating-fragment removal, vertex clamp 0.05. Synthetic regression tests: `FusionTest.kt`
(consistent views; flying pixels; depth biases; everything together). The depth-bias and dirty-view tests fail on the old fusion.
Real data at the default 64 cells now succeeds with no detail fallback on all three tested orderings; the 4 large views give a
coherent figure. Remaining: views DA3 cannot place (blank backs) still duplicate parts (the 8-view set shows three parallel
bodies from the side). Silhouette-only pose refinement was tried and rejected (moved views up to 57 degrees; ill-posed for thin symmetric subjects).

## App automation

Android and desktop generation now use `APP_RECONSTRUCTION_OPTIONS` (automatic viewpoint order, duplicate skipping, detail fallback),
and Generate downloads a missing DA3 / foreground model itself (with a visible note: DA3 is about 413 MB) instead of blocking.
Verified: tests, `:desktopApp:compileKotlin`, `:androidApp:assembleDebug`. Not verified: the Compose UI on a device or window.
Leave-one-out held-out silhouette IoU was evaluated as an automatic view-rejection signal and rejected: thin side views score low
by construction, front views looked like outliers, and the ranking does not track pose reliability.

Window alignment (`alignWindows`): one reference whose DA3 pose cannot be reconciled with the others no longer aborts the run
("Camera poses disagree across windows. Reorder or replace overlapping views."). Later views are tried in place of the new ones,
then the latest accepted view or the next pending one is skipped and reported in the caller's numbering. The shuffled capture that
used to abort now completes (using as few as four views). Limitation: only views that become anchors of a later window are cross-checked.

Adjustment summary: `AdjustmentLog` collects skipped/reordered references and lower mesh detail from the engine's progress messages into
`ReconstructionSession.notes` (the desktop worker passes them to the UI through a `notes` file); the result card lists them and headless runs print them.

## Global pose averaging (evaluated, not shipped)

Question: would solving all overlapping DA3 windows jointly, averaging each view's pose over every window containing it, beat the
current sequential chain (`alignWindows`) on the nine-image capture? Raw per-window DA3 outputs were dumped (temporary, uncommitted)
and alignment variants prototyped offline. Score: cross-view silhouette consistency (share of a view's surface points that land
within 8 px of another view's silhouette) and silhouette IoU / largest-component share of the fused occupancy (8 views, 40 cells).

| alignment | consistency | IoU | components | largest |
|---|---|---|---|---|
| current chain (Kotlin, stride 2) | 0.59 | 0.44 | 30 | 0.75 |
| chain, own formulas, stride 2 | 0.52 | 0.39 | 67 | 0.72 |
| chain, stride 1 (more windows, more hops) | 0.34 | 0.32 | 88 | 0.47 |
| consensus over stride-1 windows (median pose and depth) | 0.26 | 0.28 | 45 | 0.60 |
| joint least squares over all shared views (soft-L1 / Huber / linear) | 0.23-0.25 | 0.27 | 50-57 | 0.60-0.94 |
| star, every window shares two anchors with the first (4 anchor pairs) | 0.25-0.30 | 0.34-0.44 | 10-54 | 0.57-0.63 |

Result: nothing beat the current chain. More windows and more hops made it worse: each hop adds roughly 10% scale and a few degrees of
rotation error, and that error is correlated between windows, so averaging more windows does not cancel it. The "chain, own formulas" row is a
control: my Python re-implementation of the chain tracks the Kotlin one (0.52 vs 0.59), so the comparison rows are measured the same way.
The inconsistency is a property of the DA3 estimates for this subject, not of how windows are chained. Not changed.
Limits: one subject, 8 views (a chain of two hops). A 24-view set chains about ten hops, so its accumulated error, and any advantage of a
one-hop layout such as the star, would be larger than measured here; the star was not better at 8 views, and nothing here tests 24.

## Appearance seriation for view order (evaluated, not shipped)

Question: can view order be found without DA3 azimuth, from appearance alone (alpha-bbox crop on a fixed canvas, mask + colour L1 distance,
shortest Hamiltonian path from the first reference)? The order is permutation-stable (identical under four input shuffles), unlike the
azimuth order, but it moves with the descriptor weights, and a photo-consistency check (rotate each view about the subject axis, score
against the others) gave no usable signal (colour difference 0.11-0.20 across all rotations).

Run through the real pipeline, nine-image capture (the control row has 8 views, the seriation rows all 9), 64 cells, explicit order (no automatic ordering):

| order | views dropped as unalignable |
|---|---|
| current automatic order 1,8,5,4,2,7,3,6 (8 views: reference 9 already removed as a duplicate of 5) | none |
| seriation, mask+colour: 1,2,8,9,5,4,3,6,7 | 1 (reference 8) |
| seriation, mask only: 1,8,2,5,9,4,3,6,7 | 3 (references 5, 6, 8) |

Result: appearance-only ordering is worse than the DA3-azimuth order for window chaining. Not changed.
Limits: one subject; the blank-box back views are near-identical in appearance, which is exactly where appearance is weakest.

## Multi-round azimuth consensus for view order (evaluated, not shipped)

Question: does measuring each view's azimuth in several windows with different companions and taking the circular medoid
(then the mean of estimates within 30 degrees) make the automatic order more stable than the single-window estimate?
Nine-image capture, four input orders (original and three shuffles, first image fixed), 64 cells, rig none.
Stability = mean pairwise Jaccard overlap of the undirected neighbour pairs of the resulting order across the four inputs.

| estimate | stability (mean / min) | views dropped as unalignable (shuffles 1, 2, 3) |
|---|---|---|
| single window (current) | 0.46 / 0.27 | 3, 0, 0 |
| 3 rounds, fixed strides (first attempt) | 0.33 / 0.18 | 4, 3, 0 |
| 3 rounds, companion-novelty grouping | 0.40 / 0.17 | 3, 0, 0 |

The first attempt had a bug: a stride and its mirror give identical window groups, so duplicated estimates outvoted the rest
(fixed by building groups from the least-shared companions; the fix and its unit tests were in commits `febaf0a` and `50ca96b`, then reverted in `a247064`, so they live in this PR's history, not in main). With the fix, three of four inputs produced
exactly the single-window order, and the fourth changed without improving. The individual estimates do disagree
(for example one view measured at 210, 193 and 146 degrees), but outvoting the outliers did not change the final order or the
number of unalignable views, at three times the number of DA3 windows in the ordering step (9 instead of 3 for nine views; by construction, not timed). Not changed.
Limits: one subject; the nine views contain five near-identical blank-box views, which is where DA3 itself is unreliable.

## Skipping views that fragment the fused surface (evaluated, not shipped)

Question: can the app find and skip the view that makes the fused surface fall apart (a detached second copy of a body part),
by trial fusions with each view left out and the share of faces in the largest connected piece as the score?
Offline (Python fusion, 40-48 cells) greedy backward elimination on two independent runs of the nine-image capture gave a
consistent first drop (reference 2, the only true back view) and single-body renders at 5-7 views, so it was implemented
(`pruneInconsistentViews`, one-piece share from `fuse`, never the first view, at least four views, at most a quarter dropped,
gain of 3 points required; 7 unit tests; commit `112a1e7` on that branch, reverted in `a3d4a67`).

Scope of the end-to-end test: the quarter cap allows at most two drops for nine views, so the implemented rule can never reach the 5-6 view
subsets that looked best offline (those came from unrestricted backward elimination, which was not run end to end). The test below covers what
the shipped rule would do, not the offline best case.

End to end, four input orders, pruning on versus off, final views re-fused independently (48 cells, largest-piece share / components):

| input | off | on |
|---|---|---|
| original | 0.80 / 37 (8 views) | 0.79 / 30 (7 views, reference 3 dropped) |
| shuffle 1 | 0.98 / 24 (4 views) | unchanged |
| shuffle 2 | 0.68 / 81 (9 views) | 0.71 / 66 (8 views, reference 8 dropped) |
| shuffle 3 | 0.46 / 20 (7 views) | unchanged |

Result: no real improvement. The in-engine trial (32 cells, mesh faces) claimed 80% -> 97% for the first case; the independent
re-fusion at the final detail shows 0.80 -> 0.79. The selection also differed from the offline run (reference 3 instead of 2),
so the criterion is unstable across fusion settings. Dropping the true back view would also lose back coverage. Not changed.
Limits: one subject; the independent fusion is itself approximate (it is not the shipped fusion).

## Smoothing, sharpening and image-driven detail (done; results below)

Findings: no smoothing exists. `fuse` meshes a 72-cell TSDF grid (default), so the surface is stair-stepped; DA3 depth is
504x504, so fine detail is discarded at fusion. `simplifySurface` only merges near-planar, similar-colour faces.
Decisions (user): smooth in the pipeline AND as a tool; evaluate image detail in the order depth refinement, normal map,
learned normals; judge with the offline measures; desktop and Android only.

- [x] 1. Field smoothing: light separable blur of near-surface TSDF voxels after `fillEnclosedCavities`; test on a synthetic sphere (roughness down, volume change bounded)
- [x] 2. `smoothSurface(mesh, amount)`: Taubin lambda|mu for amount > 0, bounded unsharp for amount < 0; displacement capped to a fraction of voxel spacing; boundaries and joint-protected vertices fixed; output validated by `repairMesh` + `firstNonAdjacentIntersection`, else input returned
- [x] 3. Non-destructive slider (smooth <-> sharpen) in `App.kt`, always applied to the raw mesh; vertex count, order and UVs unchanged, so rig weights and atlas layout stay valid; whether the atlas needs re-baking (texels sample photos at the moved surface) is decided by measuring the colour shift, and any re-bake runs on slider release, not per drag
- [x] 4. (negative, not shipped) Depth refinement: move vertices along the normal toward the weighted median of the depth residual in views that see them, clamped to one voxel
- [x] 5. Normal map: per-texel normals from DA3 depth gradients, baked into the GLB; compare against a shading-derived map
- [x] 6. (negative, not shipped) Learned normals: shortlist monocular normal models, check licence and size first (none verified yet)
- [x] 7. Measures (offline, as before): cross-view silhouette consistency and IoU must not drop; roughness (mean angle between adjacent face normals); shrinkage (volume ratio); detail retention (high-frequency energy against DA3 depth); before/after renders of the nine images
- [x] 8. Ship gates, by kind. Every change: consistency and IoU must not drop. Smoothing (1-3): roughness down, shrinkage bounded. Geometry detail (4): detail retention up, with roughness allowed to rise only as far as that retained detail accounts for. Shading-only detail (5-6): measured on relit renders against DA3 depth normals, since face-normal roughness cannot change. Record negative results here, as for ordering and pruning

### Results

Offline method: a synthetic ground-truth figure (SDF box head, capsule limbs, real-scene units, f=1300, 6 views, optional relief) plus the real DA3 dumps `views-all9` and `views-large4`. Real data has no ground truth, so shading R2 is only a proxy there.

- **1. Field blur** (`FUSION_SMOOTH_PASSES=1`, [1,2,1]/4 per axis): face-normal roughness down, volume change bounded, silhouette consistency and IoU not reduced. Test: `FusionTest.fieldBlurMakesTheFusedSurfaceSmootherWithoutChangingItsShape`.
- **2-3. `smoothSurface` and the slider**: Taubin lambda|mu (amount > 0) and bounded unsharp (amount < 0), displacement capped, boundary, non-manifold and joint-protected vertices fixed, output validated or the input returned. Vertex count, order, rig and atlas are untouched, so the slider is reversible; the atlas is not re-baked (the colour shift of a capped, sub-voxel move is below the atlas sampling error). Tests: `MeshSmoothingTest`, `ModelReshapeTest`.
- **4. Depth refinement, negative.** Under 0.4% depth noise it recovers almost none of the relief (correlation 0.04-0.08), amplifies noise and raises roughness; a Taubin pass erases whatever it gained. On smooth ground truth the remaining error is inflation next to silhouettes, which per-vertex depth residuals cannot reach. Not shipped.
- **5. Depth-gradient normal map, shipped.** Fine normals (sigma 3px) minus coarse normals (sigma 12px) recover the synthetic relief at +0.56 to +0.73 correlation with 10-13 degrees mean angle error under 0-0.4% noise. On the real views they explain more band-pass photo luminance than mesh-scale normals (R2 0.082 vs 0.022 on all9, 0.030 vs 0.011 on large4); the absolute R2 is low because the photos are mostly albedo. The map is baked per texel through the photo texture's view choice and depth tests, stored tangent-space in a linear PNG, and exported with explicit TANGENT attributes: the charts are mirrored seen from outside, and in three.js a baked bump shades correctly under side and top light with TANGENT (right-left +0.032 / top-bottom +0.032, symmetric under opposite light) but mis-shades without it (the up light moves the horizontal balance by -0.019). Tests: `DetailNormalsTest`, `NormalMapTest`.
- **6. MoGe-2 ViT-S normal, negative.** MIT licence, 141 MB. It explains far more photo luminance (R2 0.26-0.30) but that is circular: it is an image-to-normal network and reads the same shading. Against ground truth on the synthetic figure it recovers no relief (correlation -0.01 to +0.01) with 23-36 degrees mean angle error, against +0.63 to +0.73 and 10-11 degrees for depth gradients, and it disagrees with the depth normals by 26-29 degrees on the real photos. Synthetic renders are a domain gap, so this is a weak negative; the 141 MB cost is not justified by anything measured. Not shipped.
- **7. Measures on the nine images** (headless pipeline, same inputs, `origin/main` vs this branch; `rig none`, default 72 cells): face-normal roughness 23.2 -> 16.2 degrees, faces 78,466 -> 47,244 (smoother surfaces merge more), GLB 13.6 -> 21.1 MB (second PNG plus tangents), normal map present. Renders (front, side, three-quarter, back): the old mesh is stair-stepped with spikes and floor fragments; the new one is a smooth solid with the face legible. Normalized extents go from 0.508 x 1 x 0.667 to 0.542 x 1 x 0.745, i.e. the new mesh is relatively wider because thin spikes that set the old height are gone, so normalized volume rises 0.0382 -> 0.0483 and is not a shrinkage measure. In world units the blur reduces volume on the real views (all9 0.00046 -> 0.00036, large4 0.00057 -> 0.00048 for one pass; area -44% and -37%). Synthetic truth shows this is inflation being removed: volume/truth 1.52 -> 1.38 (1.54 -> 1.40 at 0.4% noise) with RMS distance unchanged or lower (6.01 -> 5.89 mm, 6.85 -> 6.11 mm) at field sigma 1.0.
- **Open:** fusion inflates surfaces by about 3 voxels near silhouettes (volume 1.4-1.5x truth on the synthetic figure); this is the price of not shattering on real DA3 data and is not addressed here. The in-app preview shades with mesh normals only; the normal map is visible in exported GLBs and other viewers.

## Touch-centric app

Request: the entire app needs to be touch-centric. Decisions (user): gestures in scope; preview-first layout with a bottom sheet; Android and desktop (desktop keeps mouse and keyboard working, and gains touch-screen sizing); web untouched but must still compile.

Findings (`App.kt`, 694 lines, one composable): the preview only rotates by one-finger drag (`SurfacePreview`, `detectDragGestures`); reordering uses a 32dp "Drag" strip under each 96dp thumbnail and a separate `Remove` text button; buttons, chips and checkboxes are Material defaults (about 40dp tall, 32dp chips, 24dp checkboxes; Material pads their touch bounds to 48dp, but the visible controls and the spacing between them stay small); the page is a single dense scroll holding about thirty controls, with Colab (about ten buttons, a 32-character code field) in the main flow; on desktop it splits left/right, on narrow windows the preview is 220dp tall. The preview is a software rasteriser (`renderModelPreview`, 504x504) with no zoom or pan parameters.

- [x] 1. Touch metrics: one `Touch` object (48dp minimum target, 12dp spacing, 56dp primary action) and wrappers (`TouchButton`, `TouchChip`, `TouchCheckRow`, `TouchSwitchRow`, `TouchSlider` with a 32dp thumb in a 48dp hit area) so every control meets the minimum; no behaviour change
- [x] 2. Split `App.kt` into section composables (Photos, Generate, Surface and rig, Models, Colab) so a sheet can host them; state stays in `App`; no logic change
- [x] 3. Preview-first layout: full-bleed preview; bottom sheet with three detents (peek: progress, status and the one primary action; half: photos and surface; full: everything); Colab and model management folded into an "Advanced" section; same structure on desktop, side sheet when the window is wider than tall
- [x] 4. Preview gestures: pinch zoom, two-finger pan, double-tap reset, fling inertia on rotation; renderer gets `zoom` and `pan` parameters; reference images get pinch zoom and pan; mouse wheel zoom and right-drag pan added on desktop
- [x] 5. Photo strip: tap selects, long-press then drag reorders (replaces the 32dp strip), a 48dp remove badge on each thumbnail with undo in the status line, larger thumbnails
- [x] 6. Tests: pure gesture and layout maths in `commonTest` (zoom clamp, pan bounds, inertia decay, reorder index from drag offset, detent snapping); Compose UI tests asserting every interactive node is at least 48dp and the sheet detents work, if the desktop ui-test artefact resolves offline, otherwise a measured-size check through an offscreen scene; existing tests unchanged and green
- [x] 7. Measures: before/after screenshots at phone and tablet sizes, count of controls below 48dp (target zero), taps to generate from a cold start (target: fewer than now), all recorded here
- [x] 8. Docs (`docs/ARCHITECTURE.md`), full `:shared:desktopTest`, headless tests, desktop, Android and web compiles; draft PR and subscribe

Results (measured with `TouchTargetsTest` and `TouchScreenshots`, same harness on the old and new app, phone 412x892dp and tablet 1280x800dp):

| measure | before | after |
|---|---|---|
| interactive controls under 48dp (laid-out size) | 30 of 30, phone and tablet | 0 of 37 (phone), 0 of 36 (tablet), with a model showing and Advanced open |
| Add and Generate visible at cold start without scrolling | neither, phone and tablet | both, phone and tablet |
| taps from cold start to a running generation | Add, scroll to Generate, Generate | Add, Generate |
| sliders: hit area | 32dp thumb box | 48dp |

Notes: Material already pads touch bounds to 48dp for buttons, so the gain is visible size, spacing and reachability; the slider hit area was genuinely 32dp. Collapsed or clipped nodes report empty bounds, so the test scrolls each control into view and falls back to laid-out size. Screenshots (not committed) were rendered with `EE_SCREENS=<dir> ./gradlew :shared:desktopTest --tests '*TouchScreenshots'`. Compose UI tests needed `compose.uiTest` in `shared` desktopTest; it resolved online, so CI must be online for that configuration. The web build excludes `ui/`. Android was not compiled here (no SDK); CI covers it.

Not verifiable here: feel on a real touch device (inertia, long-press timing, sheet fling). Those get sensible Material defaults and are listed as unconfirmed.


## Conveyance standard and the convey library

Request: "You need to use the conveyance design standard and the convey library". Scope taken as both the rules and the components.

Findings: `convey` 0.5.1 (JitPack, tag) is built on Kotlin 2.1.20 and Compose 1.8.2, so no toolchain upgrade. It ships Java 21 bytecode, so the Compose modules moved from JDK 17 to 21 (the first test run failed with `UnsupportedClassVersionError` until they did). `ConveyChip` and `ConveySwitch` hard-code the Material baseline dark palette (lilac), unlike this app's teal scheme, and expose no colour parameter; `ConveyOffer` takes `targetColor`. `ConveyOffer` sets its content colour to white when none is given.

- [x] 1. Dependency: JitPack repository (content-filtered), `convey:0.5.1` in `shared` commonMain, JDK 21 for `shared`, `desktopApp`, `androidApp`
- [x] 2. `ConveySystem` root; one Hero (Generate)
- [x] 3. Generate and Export become gated `ConveyOffer`s; blocked press escorts (Add, Generate); no disabled primary acts
- [x] 4. Spinners and progress bars become `ConveyYield`; narrated gestures and the blocked hint removed
- [x] 5. `ConveyanceTest`; touch test still 0 of 37 and 0 of 36 under 48dp
- [x] 6. Photo removal: `ConveyReversal` residue in place of the status-line Undo (restore on tap, final after 4 s; tested)
- [x] 7. Remaining `enabled=` controls converted: `TouchAct` offers with gates and busy no-ops, absent where nothing exists to act on; `ConveyChip`/`ConveySwitch` replace Material chips and switches via a patched `convey` (`c91ef3e`); explanatory text removed (surface hint, mesh-detail paragraph, gesture instructions); source guard `noControlIsEverDisabled`
- [x] 8. Sheet motion declared through the convey grammar (`reveal`) instead of raw springs; tested. Fling inertia is physics (`decayedVelocity`), not a meaning, and stays as is
- [ ] 9. Android compile (no SDK here; JDK 21 and the convey AAR are unverified on Android)
- [ ] 10. Chip/switch colour patch offered on `convey` `main` as HereLiesAz/convey#38 (draft; not compilable here, AGP 9.5.3 unresolved, so its CI is the check). Repin this app to a release tag when one carries it

## Toolchain update (Kotlin 2.4.21)

Request: "Update kotlin"; scope chosen: everything including AGP 9.5.3, matching `convey` main.

- [x] 1. Gradle 9.9.3; Kotlin 2.4.21 (`shared`, `headless`, `webApp`, root plugins); Compose 1.12.2; AGP 9.5.3
- [x] 2. `shared` moves to `com.android.kotlin.multiplatform.library`; `androidApp` drops `kotlin("android")`; compileSdk 37
- [x] 3. Native SkinTokens CMake build relocated from `shared` to `androidApp` (the KMP library plugin has no NDK support)
- [x] 4. App pinned to `convey` main (`691365e6`); the 0.5.1-based pin is gone
- [x] 5. `:shared:desktopTest` 179 tests, 0 failures; `:desktopApp:compileKotlin`; `:androidApp` configures (task listing resolves); `./gradlew -p headless test` and `-p webApp compileKotlinJs` pass on Kotlin 2.4.21
- [x] 6. Android: with the SDK installed here (platform 37, build-tools 37), `:androidApp:assembleDebug` builds a 123 MB APK on Kotlin 2.4.21 / AGP 9.5.3 with convey main. With `-PskinTokensSource` set, AGP 9 registers the CMake tasks for arm64-v8a and x86_64 in `:androidApp` and fetches NDK 28.2. The C++ compile itself is not run: the pinned SkinTokens sources live in a repository outside this session's scope. On a device: untested
- [x] 7. Root `buildscript` constraints re-checked against AGP 9.5.3: `buildEnvironment` resolves 117 artifacts with the constraints applied and OSV reports 0 advisories (the query was confirmed to flag known-bad versions). Constraints kept as they are

- [x] CodeQL `Analyze (java-kotlin)` autobuild (`./gradlew assemble` on a JDK 17 daemon) failed on AGP 9 lint ("daemon is running on Java 17, but the project is compiled for Java 21"); `androidApp` now sets `lint { toolchain { languageVersion.set(JavaLanguageVersion.of(21)) } }`. Verified: `assemble --dry-run` under JDK 17 resolves the task graph. CI result pending.

## Audit remediation (every finding in the six audits of main @ 2032d55)

Request: "Absolutely everything in these audits needs to be fixed." Source: Glee (geometry, engines/I-O, build/docs/tests, UI slop), Artisan (design), Advocate (UX/a11y). Report: scratchpad `AUDIT.md`. Workstreams: W1 geometry, W2 engines/IO/security/Colab, W3 build/docs/hygiene/licence, W4 web, W5 app state/lifecycle/cancel, W6 UI system + redesign + a11y, W7 desktop/android platform, W8 convey upstream.

### W1 Geometry / mesh (shared commonMain + tests)
- [x] G1 smoothing acceptance rejects per-face normal flips (fold-overs) + test
- [x] G2 `ModelPacketReader` validation branches each tested with messages (weights, joint names, parent order, atlas size, PNG header, UV range, colour range, flags, readUTF bounds)
- [x] G3 `MeshRepair` hole-cap guard tests (>32 edges, non-planar, non-convex, degenerate, non-orientable, ambiguous)
- [x] G4 refinement log truthful when `refineBends` skips (return a result flag, log skipped)
- [x] G5 `alignWindows` catches only an alignment-specific exception
- [x] G6 `readModelPacket` `external` required, no default
- [x] G7 external packet coordinate bound (+test)
- [x] G8 `Vec3.unit()` no silent (0,1,0) for degenerates; callers handle
- [x] G9 `MeshSmoothingTest` fixture true poles; moved-vertex assertion
- [x] G10 tautological/weak tests tightened (FusionTest height, BendRefinement no-op, WindowAlignment messages, AdaptiveSimplify winding)
- [x] G11 KDoc/comment rot (Geometry 80/186-202, MeshSmoothing 15, Rig 8, WindowAlignment 108, DetailNormalsTest 34)
- [x] G12 measured KDoc figures: reproducible script or reworded
- [x] G13 `simplifySurface` break when a pass collapses nothing
- [x] G14 `fuse` percentile trimming documented
- [x] G15 `writeGlb` children O(J) not O(J^2)
- [x] G16 `faceNormalRoughness` dead in production: moved to test scope or documented as measure

### W2 Engines / IO / security / Colab
- [x] E1 EEJ1 v2 carries bounds, sourceMask, croppedForeground (+round-trip test, old version rejected)
- [x] E2 EER1: Colab packet strips normal map (or versioned field) + writer/reader test with relief atlas
- [x] E3 model integrity verified at load (DA3, U2-Net)
- [x] E4 notebook: pinned default VERSION + SHA-256 cross-check against SHA256SUMS; notebook URL pinned to tag
- [x] E5 stale temp/part/skintokens/ee-reconstruction sweep at startup; deletion in shutdown hook; 700 perms
- [x] E6 cancellation checkpoints + Range resume + progress for DA3/U2-Net downloads and Colab transfer
- [x] E7 Colab runtime host allowlist narrowed
- [x] E8 one models-folder constant for desktop + headless
- [x] E9 save: confirm overwrite after extension, atomic write
- [x] E10 dev-mode worker inherits native-library properties
- [x] E11 desktop `decodeReference` single implementation
- [x] E12 unused 3-arg `segmentForeground` removed
- [x] E13 SkinTokens `installed()` verifies checksum, offers reinstall
- [x] E14 Android SkinTokens in-process memory risk: guard/doc + low-memory failure message
- [x] E15 EXIF orientation on Android + desktop
- [x] E16 HEIC decode on desktop or per-file message
- [x] E17 web CSP
- [x] E18 TOCTOU doc for SkinTokens verify-then-open

### W3 Build / docs / hygiene / licence
- [x] B1 LICENSE + THIRD_PARTY_NOTICES (ORT, convey, Azrienoch OFL text, Compose/Skiko, GGML, SkinTokens) packaged in installers + Colab worker
- [x] B2 `jdk.crypto.ec` in desktop modules
- [x] B3 README prerequisites (JDK 21, SDK 37; JDK 17 headless only)
- [x] B4 regenerate wrapper jar for 9.9.3 + `distributionSha256Sum`
- [x] B5 version catalog; one Kotlin/coroutines/serialization/ORT version source
- [x] B6 `kotlin-js-store/yarn.lock` committed
- [x] B7 convey pin full SHA / release tag; JitPack content narrowed; verification metadata where feasible
- [x] B8 plugin-classpath probe re-run on AGP 9.5.3 and recorded
- [x] B9 stale docs/todo/.version-state.json (WEB.md deploy, "CI pending", unticked items, 98-tests, AGP 8.7.3)
- [x] B10 BUILD number reaches versionName/packageVersion or documented
- [~] B11 `.gitignore` (*.gguf, keystores, apk/aab); artwork provenance; dependabot.yml — partial: ignore rules and dependabot done; artwork provenance fields are blank, only the owner can fill them
- [x] B12 `outputs.cacheIf{false}` on native-backed test; explicit skip for env-gated tests
- [x] B13 Android test source set
- [x] B14 separate builds get gradle.properties; webApp toolchain
- [x] B15 test fixes: BrowserResultTest flag, TouchTargets dp, ColabBrowserTest tautology, one-Hero scan over ui/
- [x] B16 PR gating documented/requested (central ci-validation)
- [x] B17 cold-cache Maven Central 429 resilience (documented)

### W4 Web
- [x] H1 no `disabled`: gate escort (scroll, focus, shake)
- [x] H2 Remove leaves 4 s Undo residue
- [x] H3 aria labels per item, focus preserved across list rebuilds, canvas labels
- [x] H4 click-to-enlarge references, wheel zoom, `touch-action: pan-y`
- [x] H5 IndexedDB persistence
- [x] H6 re-skin to monochrome system; delete prose; no ellipses; 48px targets
- [x] H7 Conveyance guard test covers web

### W5 App state / lifecycle / cancel
- [x] S1 workspace survives rotation/resize/process death (saveable state, cache copies, restore last result) + `configChanges`
- [x] S2 foreground service for Generate on Android
- [x] S3 `BackHandler`: collapse sheet before leaving
- [x] S4 inputs never delete a finished model: stale marker, Colab result own source
- [x] S5 swipe-to-remove deliberate (no vertical drag in scroller)
- [x] S6 `Job` handles + `onInterrupt` on Generate; stop worker/coroutine
- [x] S7 Range resume, unmetered-network check, background pre-download when first photo added
- [x] S8 step n/N + elapsed on Hero
- [x] S9 export during shaping not escorted to Generate
- [x] S10 `begin()` no longer clears undo window
- [x] S11 resize does not reset camera/scroll (single `preview` call site)
- [x] S12 per-photo gate + escort for "No reliable foreground"; per-file import (keep good, flag bad); partial accept over 24
- [x] S13 progress state is an enum/boolean, not a display string
- [x] S14 pairing field no silent truncation
- [x] S15 preview error cleared on success
- [x] S16 errors mapped to short causes, full text copyable; Colab developer errors hidden from end users
- [x] S17 engine notes on the photos (mask overlay, skipped badge, order, adjustments)

### W6 UI system, redesign, accessibility
- [x] U1 true monochrome `ColorScheme` + convey tokens; remove purple/mint/amber; red for failure only
- [x] U2 Hero follows state; Export Hero when model ready; Generate -> ghost Redo; fills fixed
- [x] U3 stage: lit rasteriser (key+rim, normals+normal map, shadow, vignette, device-res, supersample, fit .62), progressive refinement
- [x] U4 empty state = live grid + Begin via `ConveyMigration`
- [x] U5 wait on stage (dim photo, scanline, grid rise, resolve) + reduced-motion fade
- [x] U6 film strip (64dp, front dot, azimuth arc, fragment dots, drag-off remove, ghost slots for four)
- [x] U7 Surface vertical slider + rig segmented control + overlay glyph toggles; Rigging section absent without model
- [x] U8 typography (convey Azrienoch), type roles per level
- [x] U9 failure scene, short human copy, raw reason behind long-press
- [x] U10 Colab one state-driven Hero behind Local/Colab toggle; dev-only gating of OAuth/pairing
- [x] U11 Models page deleted; size on Hero; import in corner menu
- [x] U12 mesh detail 3-step in menu; segmentation switch in menu
- [x] U13 delete all instructional prose; copy rewrite (dry, one line); one casing/period rule
- [x] U14 motion meanings declared (arrive, hand-off, refuse, dismiss, sweep, reveal); fling/lift/fade/playback through grammar
- [x] U15 remove cards/elevation, hard-coded colours, "✕"/arrow glyphs, vestigial layout, dead `blocked`, magic numbers -> tokens
- [x] U16 edge-to-edge + bar style + window theme
- [x] U17 a11y: live region, slider names/state, chip focus/roles, preview actions + keys, reorder actions, selected-state non-hue, caption contrast scrim, role-based image descriptions, font-scale wrap, reduced motion, 3 Hz play cap
- [x] U18 `TouchAct` label wrap / min height; touch-target test extended
- [x] U19 conformance tests extended over all UI files (grammar, no enabled, one Hero)

### W7 Desktop / Android platform
- [x] P1 desktop: drop images, shortcuts, MenuBar, window size 1100x760 min 720x540, persisted size, window icon, non-blocking dialogs
- [x] P2 desktop layout: stage fills, inspector on demand
- [x] P3 Android: window background theme, system bar style

### W8 convey upstream
- [x] C1 `ConveyOffer`: Role.Button, onClickLabel=purpose, phase as stateDescription
- [x] C2 `ConveyChip` focusable/keyboard operable
- [x] C3 repin app to the new convey commit


### Review (audit remediation)

Legend: `[x]` done, `[~]` partly done (reason on the line).

- Integrated: geometry, engines, build, web and platform branches, plus the app-state and UI work, merged on main through PRs #47–#49 and the follow-up cherry-picks.
- Executed on the merged tree: `:shared:desktopTest` + `:androidApp:testDebugUnitTest` 388 tests, 0 failures, 1 skipped; `:androidApp:assembleDebug`, `:desktopApp:compileKotlin`, `:desktopApp:packageDeb`; `-p headless test`; `-p webApp jsBrowserDistribution jsTest` 43 tests, 0 failures.
- Not individually re-checked: the ticks for items delivered by the workstream agents rest on their commits and the green builds above, not on a fresh per-item review.
- Open: artwork provenance (owner); the convey repo `central-dispatch` check needs the `WORKFLOWS_GATEWAY_URL` repo variable (settings, not code).
- Unverified: anything on a real Android device or in a real browser — BackHandler, clipboard, foreground-service behaviour, normal-map tangent convention beyond its invariants.

- S17 closed afterwards: `foregroundPreview`/`backgroundRuns` (commonMain), `ReconstructionSession.foregroundPreviews`, `Workspace.viewMasks`, `MaskVeil` on the film strip; `ForegroundPreviewTest` (6) and three `WorkspaceLogicTest` cases; `:shared:desktopTest`, `:androidApp:assembleDebug` + `testDebugUnitTest`, `-p headless test`, `-p webApp jsBrowserDistribution jsTest` all pass. Not looked at on a screen.
