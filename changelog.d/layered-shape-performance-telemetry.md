bump: patch

### Added
- Optional sampled collision-cache cold build and shared-corner timing, measured Java thread allocation when supported, effective collision-grid resolution (zero for flat fast path) and cache occupancy through Sickos Observability. No hard dependency, world coordinates or direct export; no changes to collision accuracy, shape keys or world reads.
