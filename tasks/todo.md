# Headless automation

- [x] Headless decoder uses shared framing (PR #32)
- [x] Viewpoint ordering from DA3 azimuths (`ViewOrdering.kt`, tests in `ViewOrderingTest.kt`)
- [x] Mesh-detail fallback 64 -> 48 -> 32 on repair/intersection failure (`ReconstructionOptions`)
- [x] Skip duplicate viewpoints (< 10 degrees), never below four views
- [x] Window offset tolerance 10% -> 20% of shared depth (`WINDOW_OFFSET_TOLERANCE`)
- [ ] CLI simplification (directory input, defaults, no fresh-directory requirement) not started
- [ ] Reconstruction quality: nine-image result is fragmentary; inputs (near-duplicate fronts 6/8 with different poses, mixed scales) are the likely limit

## Review

Nine images, no hand-ordering or tuning: order 1,8,5,4,2,7,3,6 (9 skipped as duplicate of 5), 64 -> 48 cells
fallback, unrigged and humanoid GLBs exported. Geometry is fragmentary (scattered torso/head patches).
