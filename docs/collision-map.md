# The collision map

`src/main/resources/collision-map.zip` holds the plugin's map data: which tile
edges can be walked across, and the sailing data. It is generated. Never edit
it by hand.

The zip has three kinds of entry:

| Entry | What it is | Read at runtime? | Written by |
|---|---|---|---|
| `X_Y` (no folder) | Collision flags for one region | Yes | The collision map dumper |
| `sea/…` | Which tiles are sea water, by area | No: a build input only | The collision map dumper |
| `sailing/…` | Sea flags, stored legs, fingerprint | Yes | The tooling's `sailingData` task |

`SplitFlagMap.fromZip` loads the regions and only the `sailing/` folder
(`RUNTIME_LAYER`). Every other folder is skipped at load, so adding a build
input costs no memory in the plugin.

Two related files sit outside the zip but are derived from it:
- `src/main/resources/routing-components.bin`: the A* routing components; see
  [astar-pathfinder.md](astar-pathfinder.md).
- `src/main/resources/sailing/moorings.tsv`: the moorings, an input to the
  `sailing/` folder.

## Region entries: `X_Y`

There is one entry per 64 × 64 tile region that has collision data. It is named
by the region's coordinates, for example `50_50` for tiles x 3200–3263,
y 3200–3263. A region with no entry is entirely blocked.

The bytes are a Java `BitSet.toByteArray()`, which is little-endian. Each tile
has four bits on each plane. The plane count is worked out from the length.
Tile (x, y) on plane z, with local coordinates lx = x mod 64 and ly = y mod 64,
uses these bits:

```
bit = ((z * 64 + ly) * 64 + lx) * 4 + flag
```

| Flag | Meaning |
|---|---|
| 0 | The north edge is open: you can walk between (x, y) and (x, y + 1) |
| 1 | The east edge is open: you can walk between (x, y) and (x + 1, y) |
| 2 | A wall or door is on the north edge, whether or not it is open |
| 3 | A wall or door is on the east edge, whether or not it is open |

South and west come from the neighbouring tile: `s(x, y)` is `n(x, y - 1)`
(`CollisionMap`). A tile with no open edge is blocked. The wall flags tell a
real wall or door apart from an edge that is closed only because an object
stands there.

The Wilderness Ditch can be jumped anywhere along it, so the map has it open
in the direction of the jump and routes walk across it. The edges between
neighbouring ditch tiles are shut.

`SplitFlagMap.fingerprint()` is a hash of the region entries alone. Derived
files (the routing components, the routing cuts) record it, so they go stale
when the walkable map changes, but not when only the sailing data changes.

## The sea water layer: `sea/`

This is a build input for the sailing data. The plugin never reads it. The
collision map dumper (`collision-map-update/CollisionMapDumper.java` in
shortest-path-tooling) writes it from each tile's floor overlay texture. The
collision flags alone can't tell water from land, since open sea is as
walkable as a beach.

- `sea/X_Y`: one byte per plane-0 tile of a region that has any sea water, in
  rows from the south-west with x changing fastest (`index = ly * 64 + lx`).
  0 means not sea water; any other value is a number from the legend.
- `sea/legend`: one line per number, `number<TAB>name`. `OPEN` is open water;
  the other names are `SeaArea` values (`TEMPOR_TANTRUM`, `NORTHERN`,
  `CRYSTALLINE`, `FETID`, `KELP`).

The dumper treats these as sea water:
- the sailing water textures 130–189, in families of five shades, one family
  per restricted area;
- the dark water past the world edge;
- the coastal shallows.

Under a bridge it reads the floor one plane up.

## The sailing layer: `sailing/`

The tooling's `sailingData` task writes this from the region entries, `sea/`
and `moorings.tsv` (`SailingDataGenerator`). The plugin reads it through
`SeaFlags` and `SailingLegs`.

### `sailing/flags`

This holds one number per sea tile, stored as a **tile layer** (`TileLayer`).
Only plane 0 has sea.

The tile layer format, big-endian:

```
int   region count
per region:
  short regionX, short regionY
  byte  format
  format 0 (uniform):  int number; then 512 bytes, one bit per tile, set where the tile has it
  format 1 (palette):  byte n; n ints; then 4096 bytes, each the number's place in the palette from 1, or 0
  format 2 (full):     4096 ints
```

Tiles are numbered `ly * 64 + lx`. A tile not covered holds 0. The writer picks
the smallest format that fits each region.

The bits of each number (`SeaFlags`):

| Bits | Meaning |
|---|---|
| 0–2 | Area: 0 not sea, 1 open water, 2–6 a `SeaArea` (ordinal + 2) |
| 3–5 | One per boat kind (raft, skiff, sloop): a boat of that kind can be here |
| 6–8 | One per boat kind: the tile is *wide* for that kind |

**"Can be here"** (bits 3–5) means two things are both true:
- the kind's hull is clear facing at least one heading;
- a boat of that kind with every part can sail here from some berth.

So water cut off from every mooring for that kind isn't water for it. The task
works out the hull clearance with an exact distance transform
(`SeaFlagsBuilder`).

**"Wide"** (bits 6–8) means the hull can't touch anything from anywhere within
half a tile of the tile. The plugin doesn't use these bits at runtime. The
tooling's leg search uses them to skip hull checks.

**The sea itself** is every sea-water tile you can reach by open edges from the
water within 3 tiles of a berth. This leaves out lakes and inland water.

### `sailing/legs`

This holds the stored legs between moorings (`SailingLegs`). Big-endian:

```
byte  kind count
per kind:
  byte  kind ordinal
  int   leg count
  per leg:
    byte  from mooring id, byte to mooring id      (ids are row order in moorings.tsv)
    short ticks                                    (at the fastest hull speed)
    byte  areas crossed                            (one bit per SeaArea)
    byte  cast-off x, byte cast-off y              (relative to the berth, + DOCKING_RANGE)
    byte  first heading                            (0 south, 4 west, 8 north, 12 east)
    varint run count
    varint run, repeated                           (ticks << 5 | slowed << 4 | heading)
```

A pair of moorings can have several legs, one for each set of parts that
changes the path. A run holds one heading, at full speed or slowed, for that
many ticks. Replaying the runs from the cast-off tile gives the boat's tile
after every move.

Mooring ids are positions in `moorings.tsv`. So reordering, adding or removing
moorings means regenerating the layer, and the fingerprint below catches it.

### `sailing/inputs`

This is a text fingerprint of what the layer was built from
(`SailingDataFingerprint`). It covers:
- a CRC of every zip entry outside `sailing/`;
- the moorings;
- the layer version;
- the leg search's settings.

For example: `9f38cf2c layer 4 speed 384 slow 1.0 turning 4 weight 1.02`. The
plugin doesn't route with it. `SailingDataTest` fails when it no longer matches
the zip and `moorings.tsv`.

## Regenerating

The `ExtractCollisionMap` workflow rebuilds everything in this order, and
commits the files together:

1. **Dump the cache** with the tooling's `CollisionMapDumper`, writing the
   regions and `sea/`, and zip them.
2. **Run `sailingData`** (tooling), which adds `sailing/` to the zip.
3. **Run `routingCuts`**, then regenerate `routing-components.bin`.

To rebuild only the sailing layer locally, for example after editing
`moorings.tsv`, run this from a tooling checkout:

```sh
./gradlew sailingData -PshortestPathDir=/path/to/shortest-path
```

Two tests check the derived data is fresh:
- `SailingDataTest` checks the sailing layer;
- `RoutingComponentsFreshnessTest` checks the routing components.
