# Traffic continuity and coverage follow-up

This work follows the P0–P6 prototype. High-speed flight and Dayun integration are out of scope.

## Near simulation

The original 0.7.5 traffic network is rebuilt only after a stable selection changes. A spatial anchor (256-block hysteresis), a 60-tick minimum rebuild interval and a 20-tick coalescing window reduce churn. The new native network inherits compatible cars by road ID, directional lane and exact path geometry, including vehicle ID, model, position, speed, movement, render poses and compatible junction reservations. Existing population targets are recalculated without instant bulk reseeding. Cars on removed or geometrically changed lanes, incompatible turns and held cars are not transferred; native interaction keys also include the network object, so active vehicle interaction continuity is not guaranteed.

The log reports total near graph rebuilds, carried cars and retired cars. Check a stationary camera for at least 60 seconds while tiles finish arriving: subsequent routine selection ticks must not rebuild an unchanged graph.
