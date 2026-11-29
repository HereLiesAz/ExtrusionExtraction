# Headless automation

- [x] Headless decoder uses shared framing (PR #32)
- [x] Viewpoint ordering from DA3 azimuths (`ViewOrdering.kt`, tests in `ViewOrderingTest.kt`)
- [x] Mesh-detail fallback 64 -> 48 -> 32 on repair/intersection failure (`ReconstructionOptions`)
- [ ] Remaining: nine-image set still fails window alignment (offset 0.087 vs 0.059 limit); CLI simplification and mixed-resolution check not started

## Review

Real data, large four views at 64 cells: fallback reached 32 and exported. Nine images: order estimated
(1, 8, 5, 9, 4, 2, 7, 3, 6); window 2 misses the pose tolerance. Tolerance untouched.
