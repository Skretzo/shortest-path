# Sailing

A route may board one of the player's own boats at a mooring, sail it, and dock
at another mooring; end aboard at a target out at sea; or start with the player
already aboard. All of it runs inside the normal A* search
([astar-pathfinder.md](astar-pathfinder.md)), next to walking and the other
transports. Routes for players without a boat are unchanged.

The design rule is that **sailing is just more transports**. Nothing at sea is
searched tile by tile during a route. Sailing between moorings uses legs that
were worked out offline. Trips to or from open water use a quick flood that is
worked out once per route request.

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
"Boat Recovery Limit" and the currency threshold, and the player owns enough
coins. The fee is an ordinary coins requirement on the transport. If the
player carries the coins, the trip is available straight away. If the coins are
only in the bank, the trip is available only after a bank visit, so only when
bank visits are allowed. Its label says so: "Recover boat (N gp), then sail
skiff to X".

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
slower boat follows the same line, with the ticks scaled by its top speed.

### 2. A target at sea (query transports)

If a target is a sea tile (`SeaFlags.contains`), `SailingQuery` adds
transports for that one route request (`QueryTransports`):

1. It finds the water tiles near the target where the boat fits and its hull
   would cover the target: within the hull's reach (`SailingVessel.Kind.reach`).
2. It floods outwards from those tiles (`SeaFlood`). The flood stops once it
   has reached 4 moorings where the boat can be boarded, plus a 25% margin.
3. For each mooring reached, it adds a transport from the land tile to the
   target. Its time is boarding plus the flood's ticks from the nearest
   cast-off tile. Any recovery fee is added as for mooring-to-mooring trips.

The search's goal test accepts the sea target itself. The heuristic is seeded
at the sea targets, and at each boarding mooring. A mooring's seed is the
cheapest boarding-and-sailing time from it (`TargetOverlay` seed costs), so
A* heads for the right harbour.

### 3. Starting aboard (query transports)

If the player is aboard, the route starts at the boat's tile:
- **At sea:** a flood from the boat finds the nearest moorings the boat fits.
  It adds a "Dock at X" transport for each. For each sea target it adds a
  direct trip, using a flood from the target aimed at the boat.
- **Still at a berth** (on a tile that isn't open water): the boat is treated
  as just boarded at the nearest mooring in docking range. That gives a
  "Dock at X" trip, a stored leg to every other mooring, and trips to sea
  targets.

A route that starts aboard can only leave the boat by one of these transports
(`AStarForwardSearch`). So it never teleports from the boat. Teleports become
available once it has docked, as they would at the start of a walk.

Rafts can never enter crystal-flecked or fetid water, whatever their parts
(`SailingVessel.Kind`).

## The flood

`SeaFlood` is Dial's algorithm (a bucket queue) over the sea:
- **The boat is a point.** It steps to 16 neighbours: the 8 surrounding tiles
  and the 8 knight's moves.
- **Fit:** a step may only land on a tile where the boat's kind fits and its
  parts allow the area (`SeaFlags.water`). The tiles a step cuts across must be
  water too.
- **Cost:** each step costs the least time the boat's moves could cover that
  distance in, in thousandths of a tick (`SailingMoves.openWaterTicks`, from the
  convex hull of the move velocities). So flood times never overestimate open
  water.
- **Speed:** floods run at the fastest hull speed, and times are scaled to the
  boat's own speed.
- **Aimed floods** (`SeaFlood.toward`) are used when the flood only needs to
  reach one place. They visit tiles in order of the time so far plus the
  straight-line time still to go, so they cover an ellipse instead of a disc.

Floods ignore turning, so a planned trip at sea can take a few ticks longer in
game than the route says.

## Drawing the route

After the search, `SailingQuery.fill` replaces each sailing transport step with
the boat's tiles (`PathStep` with `Traversal.SAILING`):

- **A stored leg** is replayed move by move (`SailingLegs.replay`), so it
  matches the plan exactly and can be sailed as drawn.
- **A flood trip** is drawn by `SeaLines.alongHeadings`:
  1. Follow the flood back down to its source (`SeaFlood.descend`).
  2. Straighten it into a few long lines, each over water the boat fits
     (line-of-sight corners, sampled four times a tile).
  3. Draw each line as at most two runs, on the two headings either side of it.
     A line within 4° of a heading is one run. If neither order of the two runs
     stays on water, try each half of the line, up to three times, and in the
     end keep the straight line.
  4. Put a point at least every 12 tiles.

  Docking trips are drawn from the boat towards the mooring.

The boarding label is shown where the boat is boarded, not at the start of the
route (`PathAnnotator`). The minimap fills in every tile along a sailing line.
A route that ends at sea ends on its last drawn tile. It counts as arrived once
the boat is within its hull's reach of the target
(`AStarPathfinder.sailingArrivedTarget`).

## What is simplified, and how it could be improved

An earlier design (#937) searched the sea tile by tile and heading by heading,
inside the A* search itself, for every route. This version moves the hard
work offline into stored legs, and uses a cheap flood for the rest. On the
sailing benchmark it finds the same 253 of 299 routes, with costs within 0.3%
on average and 2 ticks at worst. It adds about 9k tokens instead of about 25k.

The model is deliberately rough in the places below. Each one is a known
trade-off, not a bug, and each says what a better version would do.

- **Flood trips ignore turning.** Trips to or from open water price a boat as
  a point that turns for free, so their times can be a few ticks short, and
  the drawn line is straightened afterwards rather than steered.
  *Improvement:* add a cost per corner of the drawn line. Or, for the one
  trip a route actually uses, run a heading-aware search after the route is
  found. The offline leg search (`SteeredSearch`, in the test sources) already
  does this.
- **Fit is judged per tile.** A tile counts as water for a boat kind if the
  hull fits there facing *some* heading. So a flood can squeeze through a gap
  that a turning boat could not. Stored legs check the real hull, so this only
  affects flood trips. *Improvement:* the same heading-aware search as above,
  or keep a fit flag per heading.
- **Only the nearest moorings are tried.** A target at sea, or a boat at sea,
  is joined to its 4 nearest usable moorings (plus a 25% margin), not to all of
  them. A faster route through a more distant harbour could be missed.
  *Improvement:* raise `NEAREST_MOORINGS`, or keep flooding until the time
  passes the best route found so far.
- **Legs are sailed at one speed.** Stored legs are worked out at the fastest
  hull speed, and a slower boat follows the same line, scaled by its speed. At
  some speeds the in-between headings point a degree or two differently, so a
  slow boat's best line may differ slightly. *Improvement:* store legs per hull
  speed. There are only four, at the cost of a bigger data file.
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
  region restrictions don't affect stored legs or floods. *Improvement:* record
  which gated areas each leg crosses, as legs already record restricted sea
  areas, and skip the ones the settings rule out. Check flood steps the same
  way.
- **No teleporting from the boat.** A route that starts aboard must dock
  before it can teleport. *Improvement:* if the game allows it, offer the
  start's teleports from the boat too.
- **Moorings are hand-maintained.** `moorings.tsv` is built from the wiki and
  another plugin's data, and Wyrmscraig Cavern is missing. *Improvement:* read
  the moorings, and their requirements, from the game cache in the tooling.
