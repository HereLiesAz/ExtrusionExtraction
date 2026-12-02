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

## Smoothing, sharpening and image-driven detail (plan; awaiting go-ahead)

Findings: no smoothing exists. `fuse` meshes a 72-cell TSDF grid (default), so the surface is stair-stepped; DA3 depth is
504x504, so fine detail is discarded at fusion. `simplifySurface` only merges near-planar, similar-colour faces.
Decisions (user): smooth in the pipeline AND as a tool; evaluate image detail in the order depth refinement, normal map,
learned normals; judge with the offline measures; desktop and Android only.

- [ ] 1. Field smoothing: light separable blur of near-surface TSDF voxels after `fillEnclosedCavities`; test on a synthetic sphere (roughness down, volume change bounded)
- [ ] 2. `smoothSurface(mesh, amount)`: Taubin lambda|mu for amount > 0, bounded unsharp for amount < 0; displacement capped to a fraction of voxel spacing; boundaries and joint-protected vertices fixed; output validated by `repairMesh` + `firstNonAdjacentIntersection`, else input returned
- [ ] 3. Non-destructive slider (smooth <-> sharpen) in `App.kt`, always applied to the raw mesh; vertex count, order and UVs unchanged, so rig weights and atlas layout stay valid; whether the atlas needs re-baking (texels sample photos at the moved surface) is decided by measuring the colour shift, and any re-bake runs on slider release, not per drag
- [ ] 4. Depth refinement: move vertices along the normal toward the weighted median of the depth residual in views that see them, clamped to one voxel
- [ ] 5. Normal map: per-texel normals from DA3 depth gradients, baked into the GLB; compare against a shading-derived map
- [ ] 6. Learned normals: shortlist monocular normal models, check licence and size first (none verified yet)
- [ ] 7. Measures (offline, as before): cross-view silhouette consistency and IoU must not drop; roughness (mean angle between adjacent face normals); shrinkage (volume ratio); detail retention (high-frequency energy against DA3 depth); before/after renders of the nine images
- [ ] 8. Ship gates, by kind. Every change: consistency and IoU must not drop. Smoothing (1-3): roughness down, shrinkage bounded. Geometry detail (4): detail retention up, with roughness allowed to rise only as far as that retained detail accounts for. Shading-only detail (5-6): measured on relit renders against DA3 depth normals, since face-normal roughness cannot change. Record negative results here, as for ordering and pruning
