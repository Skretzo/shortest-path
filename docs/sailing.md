# Sailing

A route may board one of the player's own boats at a mooring, sail it, and dock
at another mooring; end aboard at a target out at sea; or start with the player
already aboard. All of it runs inside the normal A* search
([astar-pathfinder.md](astar-pathfinder.md)), next to walking and the other
transports. Routes for players without a boat are unchanged.

The design rule is that **sailing is just more transports**. Sailing between moorings uses legs that were worked out offline.
Trips to or from open water use a quick search aimed at where they go, worked
out once per route request.

The sailing code is in `src/main/java/shortestpath/pathfinder/sailing/`. The
data it reads is described in [collision-map.md](collision-map.md).

## What the router knows

- **Moorings** (`sailing/moorings.tsv`, `SailingMoorings`). Each mooring has:
  - a *land tile*, where the player boards or steps off;
  - a *berth*, the boat's tile while moored;
  - its Sailing level and quest requirements;
  - which boat kinds fit;
  - the game's dock id;
  - whether a shipwright works there.

  A boat can cast off or dock anywhere in a 17 × 17 box around the berth
  (`SailingMooring.DOCKING_RANGE`).
- **Boats** (`SailingFleets`, read from the game by `SailingService`). For each
  boat the player owns, the router knows:
  - its kind (raft, skiff or sloop);
  - the dock it is moored at;
  - its base speed, which comes from the hull;
  - the restricted sea areas its parts let it enter;
  - what a shipwright charges to bring it to their mooring.

  If the player is aboard, it also knows the boat's tile.
- **Sea areas** (`SeaArea`). Most of the sea is open water. Tempor Tantrum's
  storm, the northern icy seas, crystal-flecked water, fetid water and kelp need
  a particular part fitted.
- **Moves** (`SailingMoves`). A boat sails one of 16 headings. Each tick it moves
  that heading's velocity at its speed, rounded to quarter tiles as the game
  does. A move holds a heading for 1, 2 or 4 ticks, so it always ends a whole
  number of tiles away. A boat can also slow to one tile a tick.

Simplifications, on purpose:
- Boats stay where they are while a route is planned.
- A boat always sails at its base speed; random speed boosts are ignored.
- The boarding time (12 ticks), docking time (8 ticks) and docking box are
  estimates.

## The three kinds of sailing transport

### 1. Mooring to mooring (account transports)

`SailingTransports` makes one transport for each pairing of:
- a boat;
- a mooring where that boat can be boarded;
- another mooring that boat fits and has a stored leg to.

Each transport goes from one land tile to the other. Its time is boarding, plus
the leg's ticks, plus docking.

A boat can be boarded at the mooring where it is moored. It can also be boarded
at a shipwright's mooring, if the recovery fee is within the
"Boat Recovery Limit", taking 10 ticks more for the shipwright to bring it
(`SailingMooring.RECOVER_TICKS`). The fee is an ordinary coins requirement on the
transport, `BANK_COINS`, since the shipwright takes coins from the bank as
well as the inventory: within the currency threshold, from the coins carried
plus those in the bank, with no bank visit. Its label
says so: "Recover skiff (4,125 gp), then sail to X", where an ordinary leg says
"Sail skiff to X", and a trip to a target at sea "Sail skiff to the target". Every sailing transport
carries its boat and how to draw it (`Transport.getSailing`).

**Boat spells.** With a teleport focus (`SAILING_BOAT_n_TELEPORT_FOCUS`),
*Summon Boat* lets the boat be boarded at any mooring it fits ("Summon skiff,
then sail to X", 4 ticks more). With a greater focus, *Teleport to Boat* and
the house's *Boat Portal* go to the mooring where it is moored. Each is
offered only if its requirements are met, as for any transport.

These transports are built when the account refreshes. They join the transport
graph like any teleport or boat ride. So the A* heuristic already sees across
the sea, and nothing extra is needed for land-to-land routes. The moorings'
land tiles are always routing sites (`RoutingStaticLoader`'s joined tiles), so
the static routing data knows the moorings connect to each other.

**Stored legs.** The tooling's `sailingData` task works out the legs offline,
once per collision map. For each boat kind, at the fastest hull speed, it sails
from every mooring to every other with a full search over (tile, heading):
- the boat turns at most one heading a tick;
- the whole hull must clear every tile it sweeps;
- a sharp turn costs more than a gentle one, so legs hold a course.

It sails each pair once with every part fitted. Then, for each smaller set of
parts, it sails the pair again if that set would need a different path. At
runtime a boat takes the cheapest leg its parts allow (`SailingLegs.leg`). A
slower boat follows the same line, timed by its own moves (`SailingLegs.ticks`):
each straight run takes what the boat's moves take to go as far in open water.
Scaling by top speed alone would be wrong, as a slow boat's headings round to
different steps; on some legs it made a raft look 8% quicker than it sails.

### 2. A target at sea (query transports)

If a target is a sea tile (`SeaFlags.contains`), or a blocked tile no route
ashore can end on or beside, such as a rock offshore, `SailingQuery` adds
transports for that one route request (`QueryTransports`):

1. It finds the water tiles near the target where the boat fits and its hull
   would cover the target: within the hull's reach (`SailingVessel.Kind.reach`).
2. Every mooring where the boat can be boarded offers its trip to the route
   search at the least it could take (`QueryTransports.offer`), which the sea
   grid gives (see below). A mooring the boat can't get to the target from,
   as the grid shows, offers nothing. The trip is sailed only when the search
   reaches that cost, and only within what could still beat the cheapest
   route found so far. So a route never sails a stored leg to a mooring only
   to board again there, and trips that can't win are never sailed. The
   search's estimate is hinted at each mooring by the same least time.
3. If no mooring can get there, no trip is offered, so the route search never
   sails anywhere trying.
4. Each trip is a transport from the land tile to the target. Its time is
   boarding plus the ticks sailed. Any recovery fee, and its 10 ticks, are added
   as for mooring-to-mooring trips.

The search's goal test accepts the sea target itself. The heuristic is seeded
at the sea targets, and at each boarding mooring. A mooring's seed is the
cheapest boarding-and-sailing time from it (`TargetOverlay` seed costs), so
A* heads for the right harbour.

### 3. Starting aboard (query transports)

If the player is aboard, the route starts at the boat's tile:
- **At sea:** docking at every mooring the boat fits and can get to is offered
  to the route search at the least the trip could take, by the sea grid
  (`QueryTransports.offer`). A trip is sailed only when the search reaches
  that cost, within what could still beat the best route so far, so the
  search, not distance, picks where to dock: a mooring far from the boat, off
  an island the route goes to, is found as readily as a near one. For each sea
  target it adds a direct trip.
- **Still at a berth** (on a tile that isn't open water): the boat is treated
  as just boarded at the nearest mooring in docking range. That gives a trip
  docking straight away, a stored leg to every other mooring, and trips to sea
  targets. Docking has no label: the player is already aboard.

A route that starts aboard can only leave the boat by one of these transports
(`AStarForwardSearch`). So it never teleports from the boat: it starts in a
teleport band that casts nothing (`TeleportCapability.NONE`), and teleports
become available where it docks, as far as that tile's band allows. The
search's estimate counts on them from there, so a mooring on an island with no
way off but teleports is still a good place to dock.

Rafts can never enter crystal-flecked or fetid water, whatever their parts
(`SailingVessel.Kind`).

## The sea search

`SeaSearch` works like master's old sailing search: A* over tiles, by the
boat's own moves.
- **Moves:** each holds one of the 16 headings for 1, 2 or 4 ticks, at the
  boat's base speed, so it lands a whole number of tiles away
  (`SailingMoves`). Near rocks or coast it may also slow to 1 tile a tick.
- **Hull:** the whole hull is swept along every move, facing the move's
  heading (`BoatHull.canMove`), unless the move stays on wide water. It must
  also have room to spare: it must still fit widened by a quarter tile to one
  side or the other. A gap only as wide as the boat, which the game lets
  through only when the boat is lined up exactly, is never sailed (#1030).
  Water a boat can't sail to bow first from any berth isn't water for it in the
  sailing data, so a target there fails at once.
- **One state per tile:** each tile is settled once, and the boat turns
  freely between moves. A turn costs a thousandth of a tick, so of equally
  quick ways the one with fewest turns wins.
- **Aim:** it heads for the goal by the ticks a straight line takes in open
  water (`SailingMoves.openWaterTicks`), which is exact there. On a way longer
  than 40 ticks it aims by the sea grid instead, which goes round land, and
  weights that aim by 1.05: it presses on along the way rather than ruling out
  every tile that could be a little quicker. A way found can be up to 5%
  longer than the quickest, about 1% in practice.
- **Limits:** it gives up past the most ticks that could still beat the best
  route found so far, or 400,000 tiles.

Its way is both what the trip costs and what is drawn, so the two always match.

## The sea grid

`SeaCells` cuts the sea into cells 8 tiles a side, for one kind of boat and set
of parts, and joins two touching cells where the boat can step from water in
one to water in the next. Land, or water the boat's parts keep it out of,
leaves cells apart. It is built from the sea flags the first time a boat with
those parts sails, in well under a second, and kept.

For a goal, one Dijkstra over the cells gives every cell's distance by water,
round land. That one result does three jobs:
- **Whether the boat can get there:** a cell it never reaches can't. A trip
  from there is never offered, so a target no boat can reach fails at once.
- **A trip's price:** the cell's distance, in ticks at the boat's fastest
  heading, shaved by 8% and two cells' diagonals so it never overshoots the
  real trip. It is far nearer the real time than a straight line where land
  is in the way, so the route search stops chasing moorings that only look
  close.
- **The search's aim:** the same distance less one cell, as above.

The distances to the last goal are kept, as the same target is priced from
every mooring. Docking from a boat at sea is priced back to the boat, so one
Dijkstra covers every mooring.

## Drawing the route

After the search, `SailingQuery.fill` replaces each sailing transport step with
the boat's tiles (`PathStep` with `Traversal.SAILING`):

- **A stored leg** is drawn move by move (`SailingLegs.tiles`), so it
  matches the plan exactly and can be sailed as drawn.
- **Any other trip** is drawn along the way `SeaSearch` found: a point
  wherever the move changes, and at least every 12 tiles. So every line holds
  one heading and clears the hull.

The boarding label is shown where the boat is boarded, not at the start of the
route (`PathAnnotator`). The minimap fills in every tile along a sailing line.
A route that ends at sea ends on its last drawn tile. It counts as arrived once
the boat is within its hull's reach of the target
(`AStarPathfinder.sailingArrivedTarget`).

## What is simplified, and how it could be improved

An earlier design (#937) searched the sea tile by tile and heading by heading,
inside the A* search itself, for every route. This version moves the hard
work offline into stored legs, and uses a short aimed search for the rest. It
reached the same routes on the sailing benchmarks, with no route docking on the
way only to board again, and adds about 10k tokens instead of about 25k. Since
boats need room to spare (#1030) it reaches 253 of the 299 routes between named
places, and 1,546 of the 1,688 to sea-charting spots across the whole sea.

The model is deliberately rough in the places below. Each one is a known
trade-off, not a bug, and each says what a better version would do.

- **Trips at sea turn for free.** `SeaSearch` lets the boat turn any amount
  between moves, so sharp corners can be drawn. Stored legs use the slower
  `SteeredSearch` (in the test sources), which limits turning.
  *Improvement:* search by tile and heading at runtime too, turning one
  heading a tick, so trips sail as drawn and the same search could make the
  stored legs. This is path planning for a vehicle with a turning limit,
  which is well studied; the boat is a discrete Dubins car (Dubins, 1957). The
  standard method is Hybrid A* (Dolgov, Thrun, Montemerlo and Diebel,
  "Practical Search Techniques in Path Planning for Autonomous Driving",
  2008): one state per tile and heading, a state dropped when another at the
  tile could turn to its heading sooner, and an estimate that is the larger
  of one that knows land but not turning (the sea grid) and one that knows
  turning but not land (a table of open-water ticks by heading and offset).
  State lattices (Pivtoraiko and Kelly, 2005) and LaValle's *Planning
  Algorithms* (2006, chapters 13 to 15) cover the same ground.
- **Long trips are weighted.** A trip the sea grid aims is searched at a
  weight of 1.05, so it can come out a little longer than the quickest, about
  1% in practice. Without the weight a trip across the sea settles over half a
  million tiles. *Improvement:* a finer grid, or one with headings, would aim
  closely enough to search exactly.
- **The grid is coarse.** Two cells join wherever water touches, so a gap too
  narrow for the hull still joins them, and a price is only a lower bound.
  The trip itself is always sailed and checked tile by tile.
- **Charting spots by land must be touched.** A target at sea is reached when
  the hull is over it, and a target on land is walked to. In game, charting
  spots and their NPCs, some on land, are dealt with from the boat several
  tiles away. So a spot hard against a shore can be out of reach when it isn't,
  and one on land (as Quest Helper sends a meteorologist) is out of reach
  unless it can be walked to. *Improvement:* list the spots dealt with from
  the sea, with how close the boat must be, and end a route aboard anywhere
  within that range.
- **Legs are sailed at one speed.** Stored legs are worked out at the fastest
  hull speed, and a slower boat follows the same line, timed by its own moves.
  At some speeds the in-between headings point a degree or two differently, so
  a slow boat's best line may differ slightly. *Improvement:* store legs per
  hull speed. There are only four, at the cost of a bigger data file.
- **Boats don't move during a route.** After a route sails a boat from A to
  B, the model still has that boat at A. Speed is always the base speed: no
  boosts, wind or acceleration. *Improvement:* carry each boat's position in
  the search state. This would make the search state much bigger, so it's only
  worth it if multi-leg sailing routes matter.
- **Timings and docking range are estimates.** Boarding takes 12 ticks and
  docking 8, and every mooring docks within a 17 × 17 box. *Improvement:*
  measure them in game, and read each mooring's real docking area from its dock
  buoys.
- **Area gates are not applied at sea.** Avoiding the Wilderness and league
  region restrictions don't affect stored legs or trips at sea. *Improvement:* record
  which gated areas each leg crosses, as legs already record restricted sea
  areas, and skip the ones the settings rule out. Check `SeaSearch`'s moves the same
  way.
- **No teleporting from the boat.** A route that starts aboard must dock
  before it can teleport. *Improvement:* if the game allows it, offer the
  start's teleports from the boat too.
- **Moorings are hand-maintained.** `moorings.tsv` is built from the wiki and
  another plugin's data. Wyrmscraig Cavern's tiles are guessed, and no boat
  sails in or out of it, because the cave mouth isn't modelled: a boat docked
  there is only teleported to (Teleport to Boat). An experiment that models the
  cave mouth is on `mpickering:sea-links`. *Improvement:* read the moorings, and
  their requirements, from the game cache in the tooling.
