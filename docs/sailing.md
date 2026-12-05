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

## Known gaps

- Flood times ignore turning. Stored legs include it.
- Avoiding the Wilderness and league region gates are not applied to stored
  legs or floods.
- The boarding and docking times and the docking box are estimates.
- Fit is judged per tile: the boat fits there facing *some* heading. A flood
  path can squeeze through a gap a turning boat could not. Stored legs are
  exact.
