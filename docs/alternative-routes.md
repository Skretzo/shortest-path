# Alternative routes experiment

The aim is to offer a few natural-looking, distinct routes so players can choose
what they prefer, even when it costs a little more. Changing a door or one walking
tile is not a useful alternative. This is the initial reuse-penalty experiment;
it does not enumerate one route per opening teleport or rebuild routes via a point.

## Try it

Build a local client with `./gradlew shadowJar`, or launch with `./gradlew run`.
Set a target with Shortest Path enabled. The fastest route appears first; up to
two alternatives are searched afterwards on the pathfinding thread.

A **Routes** section appears beneath the sidebar search when alternatives exist.
Each row shows its cost, extra ticks, journeys and bank visits. Click a row to show
it. **Next Route**, under Hotkeys in the plugin settings, cycles the routes and
announces the selection in chat; it is unset by default. The overlays and bank
pickup highlights follow the selected route. A new target, route restart or
route-affecting setting change resets the selection.

## Why this model

The original experiment used costs `(duration, reused journeys)`. Simply breaking
equal-duration ties would never offer a slower route, so alternative searches
rank a path by `duration + budget * reused journeys`. The duration budget is the
larger of 20 ticks and 25% of the fastest route, rounded up. Paths that cannot
finish within the fastest cost plus that budget are pruned.

A journey is a global teleport or a transport moving more than eight tiles.
Doors, stairs and short crossings are excluded to avoid detours around them.
Journeys are identified by their landing tile: a spell and tablet to the same
place count as the same choice. Each accepted route must have a different set of
journey landings from every route already offered. The next search penalises the
union of those landings. Displayed costs exclude this experimental reuse penalty
but still include the player's normal routing thresholds.

## Limits of the experiment

- Alternatives run automatically after a successful route, on the same worker
  used by API queries. The first route does not wait, but later work can queue.
- The initial implementation reuses the original heuristic and disables bank
  dominance pruning for alternative searches. Long routes or unavoidable shared
  journeys can make these extra searches slower.
- One best score is kept per state. This is an approximate diversity search, not
  an exhaustive list of all routes within the duration budget.
- The loop stops at a duplicate journey set or a failed search. A walking-only
  first route starts no alternative search.
- Routes remain in discovery order. Bank-only variations are not filtered;
  sorting and bank-swap filtering were deliberately deferred for experimentation.

Focused checks: `./gradlew test --tests '*AlternativeRoutesTest' --tests
'*AStarPathfinderAlternativesTest' --tests '*ShortestPathPanelLayoutTest'`.
The engine tests include comparison with plain Dijkstra on random graphs.
