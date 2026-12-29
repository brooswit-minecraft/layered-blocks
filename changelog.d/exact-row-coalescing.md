bump: patch

### Changed
- Coalesce identical neighboring collision-grid row runs without changing their occupied geometry, grid resolution, or material behavior. Reduces cold shape construction allocations on consistent terrain slopes.
