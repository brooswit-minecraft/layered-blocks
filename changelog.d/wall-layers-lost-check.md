bump: patch

### Fixed
- Layers on a wall no longer stay floating when the wall breaks in the next
  chunk and both chunks unload right then: the check that brings them down
  is now saved with their chunk.
