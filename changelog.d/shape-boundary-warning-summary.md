bump: patch

### Fixed
- Aggregate excluded collision-shape timing counts into a 200-tick diagnostic summary, including affected ticks and maximum per tick, and flush the final partial window at server stop. Retain slow attributed-tick warnings and the original measurement counters. No collision, cache, world-generation, or gameplay changes.
