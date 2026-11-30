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
