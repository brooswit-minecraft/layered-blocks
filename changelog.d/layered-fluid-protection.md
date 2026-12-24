bump: patch

### Fixed
- Water, lava and other fluids can no longer replace thin layered blocks.
  Real bucket placement and flowing-fluid holder checks now refuse these
  cells without changing their collision shape, layer count, anchor or
  save format. Ordinary neighboring air still receives water normally.
