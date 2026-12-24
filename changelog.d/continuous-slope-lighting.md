bump: patch

### Fixed
- Smooth the lighting of enabled layered slopes: shared geometric vertices now
  use continuous, softly interpolated normals instead of conflicting
  rectangular ambient occlusion on the triangle fan. Existing heights,
  collisions, textures, and block states remain unchanged.
