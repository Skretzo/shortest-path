# A* pathfinder

The A* pathfinder is the plugin's tile search — its only engine. It computes
every shown path and answers every cross-plugin `query`. The legacy engine
survives only in the test sources, as a frozen oracle the parity tests and the
route corpus check A* against. If A* fails to build its routing data or run a
search, the failure is reported — a query answers with `BACKEND_FAILURE` —
rather than silently degrading.

## Layout

A* core code lives in `src/main/java/shortestpath/pathfinder/astar/`.
`AStarPathfinder` adapts it to the plugin's `ActiveSearch` contract, which the
legacy `Pathfinder` also implements. `PathStep`, `PathfinderResult`, packed
coordinates, collision data and transport types are shared with legacy.

`ShortestPathConfig` owns RuneLite user settings. `PathfinderConfig` owns
client/account refresh, requirement evaluation, transport availability, costs,
wilderness preference, bank-path enablement, bank requirements and the
calculation cutoff. A* code consumes prepared values and never evaluates
requirements or reads the client directly.

## Data lifetimes

- **Static routing data** (`RoutingStatic`) is built once per plugin session,
  on the pathfinding thread, the first time an A* search runs
  (`AStarRoutingStaticProvider`, `RoutingStaticLoader`). It comes from the
  precomputed routing component layer `routing-components.bin`,
  `collision-map.zip`, and the transport and bank resources.
- **Prepared account data** (`PreparedRoutingAccount`) is compiled from the
  current account state for each search. The `SiteGraph` built from it is kept
  by `AStarRoutingSession` while the account's routing fingerprint is
  unchanged.
- **Per-target data** (`TargetOverlay`, `ReverseLabels`, `PreparedHeuristic`,
  held by `PreparedTarget`) gives an admissible heuristic for one target set;
  see [astar-heuristic.md](astar-heuristic.md). The session keeps recent
  targets for reuse while the graph and collision map are unchanged.
- **Search state** (`AStarForwardSearch`) belongs to one active search.
  Costs and predecessors use 1,024-entry pages allocated on first write,
  including bank layers and teleport hubs. Reading an untouched page returns
  the initial value without allocating it. Only the small page directories
  are allocated for the full state space upfront.

## Routing components and cuts

Large walking areas are split into routing components along separator cut
edges. The cuts (`src/test/resources/routing-cuts.bin`, generated with KaHIP by
the `routingCuts` task in
[shortest-path-tooling](https://github.com/osrs-pathfinding/shortest-path-tooling))
are an offline input. The test sources derive `src/main/resources/routing-components.bin`
from the collision map and the cuts: a routing component for every
collision-walkable tile, stored as runs, plus the crossings. The plugin ships
only that file. Reachability, sites, exact walks and the sparse network stay
runtime work because they depend on the transports.

The layer records a fingerprint of the collision data it was generated from,
and the loader refuses a layer whose fingerprint differs from the loaded map,
so a stale layer fails at load instead of routing differently.
`RoutingComponentsFreshnessTest` fails in CI when the layer is stale. The
`ExtractCollisionMap` workflow regenerates the collision map, the cuts and the
layer together and commits all three files in one commit. To regenerate the
layer locally, run
`ROUTING_COMPONENTS_REGEN=1 ./gradlew test --tests '*RoutingComponentsFreshnessTest' --rerun`.

The cuts only affect how much preparation and search the heuristic needs: cuts
that no longer match the collision map are dropped at generation, so they only
cost performance, never routes.

## Sailing

A route may board one of the player's own boats at a mooring, sail it, and dock
at another mooring or end at a target at sea; or it may start aboard. All of it
happens in the one A* search, beside walking. Searches without boats are
unchanged.

### The model

- **The sea** is the water a boat can reach from a berth, read from the game's
  water textures. Each sea tile is open water or in a restricted area (Tempor
  Tantrum, the icy seas, crystal-flecked, fetid or kelp water), which a boat
  enters only with the right part fitted.
- **A boat** has a kind (raft, skiff or sloop), which sets its hull and the water
  it fits through; a speed from its hull; and the restricted areas its parts
  allow. The player's boats stay where they are while a route is planned.
- **Boarding** happens at a mooring's land tile, with a boat moored there or one a
  shipwright brings for the game's fee (up to the "Boat Recovery Limit"
  setting). **Docking** lands on a mooring's land tile, from anywhere in a box
  round its berth, and is the only way off a boat. Boarding and docking are
  transports: they need the mooring's requirements, and land tiles are walkable.
- **Sailing** moves hold a heading at the boat's speed, or at a tile a tick,
  since a boat can always slow down. The hull must clear every tile it sweeps.
  The boat turns at most one heading a tick while it moves.
- **A target at sea** is reached when the hull passes over it.

Speeds between full and slow, boats moving during a route, and positions
within a tile are left out. The docking box and the boarding and docking times
are estimates.

### Steering

Everything at sea is sailed by one search, `SteeredSearch`: A* over a tile and
one of 16 headings, the usual state-lattice approach for a vehicle that cannot
turn on the spot. A move holds a heading for one, two or four ticks, at full
speed or slowed, and a move of k ticks turns at most k headings. Each move
sweeps the hull and is refused if it would touch anything; on tiles where the
hull cannot touch anything the sweep is skipped. Whatever the search returns
can therefore be sailed.

A path costs its ticks plus a quarter tick per unit of turning, where a move
that turns n headings adds n² units. A gentle curve is cheap and a sharp corner
is not, so routes hold a course and bend smoothly. Only the ticks are reported.
The estimate comes from a flood (`SeaFlood`): the boat as a point stepping in
16 directions, each priced at the boat's open-water speed. It ignores turning,
so it never overestimates; the search weights it by 1.02, which cuts the work
about fivefold for a few extra one-heading turns.

### Planning

- **Between moorings** nothing is searched while routing. Tooling's
  `sailingData` task sails every leg from one mooring to another for each boat
  kind at the fastest hull speed (`SailingLegs`), once with every part and again
  for each smaller set of parts that would need a different path. A boat sails
  the cheapest leg its parts allow, and a slower boat takes the same line with
  its ticks scaled by its top speed.
- **To a target at sea, and from a start aboard**, the stretch is planned with a
  flood from the target or the boat that stops at the nearest few moorings. It
  joins a mooring's legs where they first reach open water, so a planned stretch
  leaves harbour the way the stored legs do (`Waterway`).

`SeaSearch` adds the sea to the search as a side graph (`SideGraph`): states
beside the walking ones that a route enters from tiles and leaves onto tiles,
or ends in. Each different boat the player has gets a state per mooring, and
the boat they are aboard one more for where it is. A stored leg is one edge
from a mooring to any other.

The A* estimate sees across the sea through estimate edges (`EstimateEdges`):
for each pair of moorings the account can use, boarding, the boat's stored leg
and docking. A target at sea is reached from land by seeding the estimate at
the moorings a boat can leave from.

The walking search's gates (avoiding the Wilderness, a league's blocked region)
also apply at sea. A stored leg that enters a gated area is skipped in favour of
the cheapest one that does not, and a searched stretch checks every move.

Unreachable targets fail quickly. Water a boat of a kind cannot reach from any
berth is not water for that kind, so a target there, or in an area the boat
lacks the part for, has no clear hull position over it and gets no edge. Any
other unreachable target fails when the flood from it runs out without meeting
a mooring, within a few milliseconds.

### Drawing a route

A leg between moorings is drawn as stored, so it matches the plan exactly. A
stretch to or from a place at sea is sailed by `SteeredSearch` once the route is
known, guided by the flood that planned it. It starts along the departure
mooring's stored legs and, when docking from a boat at sea, may finish along a
stored leg into the mooring. Because the flood turns for free, such a stretch
can take a few ticks longer than planned.

### Data

Sailing reads the `sailing/` layer of the collision map:

- `flags`: per sea tile, its area, and per boat kind whether a boat can be
  there (its hull fits and a boat with every part can reach it from a berth)
  and whether the tile is wide enough to skip hull checks;
- `legs`: the stored legs;
- `inputs`: a fingerprint of what the layer was built from.

The moorings are in `sailing/moorings.tsv`. Tooling's `sailingData` task builds
the layer from the collision map and the moorings. The `ExtractCollisionMap`
workflow reruns it for each new map, and `SailingDataTest` fails when the layer
is out of date.
