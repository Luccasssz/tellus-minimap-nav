# Traffic continuity and coverage follow-up

This work follows the P0–P6 prototype. High-speed flight and Dayun integration are out of scope.

## Near simulation

The original 0.7.5 traffic network is rebuilt only after a stable selection changes. A spatial anchor (256-block hysteresis), a 60-tick minimum rebuild interval and a 20-tick coalescing window reduce churn. The new native network inherits compatible cars by road ID, directional lane and exact path geometry, including vehicle ID, model, position, speed, movement, render poses and compatible junction reservations. Existing population targets are recalculated without instant bulk reseeding. Cars on removed or geometrically changed lanes, incompatible turns and held cars are not transferred; native interaction keys also include the network object, so active vehicle interaction continuity is not guaranteed.

The log reports total near graph rebuilds, carried cars and retired cars. Check a stationary camera for at least 60 seconds while tiles finish arriving: subsequent routine selection ticks must not rebuild an unchanged graph.

## Distant coverage

Default range follows DH up to 32,768 blocks (the existing road request protocol's 64-tile limit). An explicit trafficRange override remains supported. Tile quotas now scale with ring area, capped at 9/32/112/384 tiles. Distant pose budgets are 384/512/768. Stable spatial ranking removes camera-yaw churn; native frameSeconds drives the selected trajectories every frame. Actual DH road surface and detail checks remain mandatory. This is sparse sampled coverage, not a guarantee of traffic on every road; short clipped road trajectories can still wrap at endpoints and near/far identities are independent. Diagnostics report selected/loaded tiles and maximum submitted distance. The cache remains bounded and server request concurrency unchanged.

Regression checks cover dynamic quota bounds. Full NeoForge build and in-game verification are pending.
