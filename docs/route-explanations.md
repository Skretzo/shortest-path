# Route explanations

Status: experimental. "Why not" on the world map is built (branch
`feature/why-not-route-explanations`); the sidebar "Why this route?" expander and the
what-ifs are not.

## What's built: "Why not" on the world map

Right-click the world map near a teleport landing, a fairy ring, a ship pier or
any other journey's end. Below Set Target the menu offers up to four entries,
nearest first:

- **Why not Varrock Teleport**: a teleport that lands here (one entry per
  teleport name).
- **Why not Fairy ring to here**: every transport of that kind that lands here,
  from wherever it starts.
- **Why not Fairy ring from here**: every journey of that kind that leaves from
  here, to wherever it goes.

The entries only appear once a route has been found. The answer goes to chat:

- *Already on your route.*
- *Isn't used: it needs Fairytale II - Cure a Queen* (or the setting, item or
  level that blocks it).
- *Needs items from your bank, and Include Path To Bank is off.*
- *Via X is 14 ticks slower: 112 against 98.*
- *Via X is 9 ticks faster, but your settings add 20 to it (Varrock teleport
  +20).*
- *No route from where you are reaches X* / *No route from where X lands
  reaches your target.*

A found route is also shown straight away, as the last route in the sidebar's
Routes list ("Via X, +14 ticks"). Picking another route there, or the
next-route hotkey, switches back. Asking about another transport replaces it.

### Hover

With a route found and the world map open, resting the mouse near a journey's
end for 150 ms asks the nearest choice's question. A game-style tooltip shows
the answer, and the route through the transport is drawn thin in orange. The
right-click "Why not" then shows that route without searching again. The
tooltip names how many more choices the spot has. Answers are kept until the
route changes. Moving to another choice stops a search still running for the
last one. The path's own tooltip takes precedence over the hover.

A preview takes 12–30 ms warm, and the first after a new route 25–60 ms (see
the headless timings). It runs on the pathfinding thread after the route
search.

### How the route through a transport is found

`ViaRoutes` makes two exact searches joined at the transport. The first goes
from the start to the transport's origin. A teleport is cast at the start when
its items are carried, or else after the nearest bank. The second goes from
where the transport lands to the target, and starts in the bank layer the first
ended in. That needed one engine change: a search can now start already banked.
The origins of a group (every ring that dials a code) are searched together,
so the first leg ends at the nearest one.

The answer splits time from settings afterwards. It adds up
`getAdditionalTransportCost` over each route's transports, so the search state
doesn't change.

Known gaps:
- The join fixes the bank layer at the transport. A route that banks only after
  the transport, but would have been faster banking before it, isn't compared.
- Bank penalties (Other Bank Threshold) aren't split out as settings yet.
- Answers say what blocks a transport, but not which item is missing.

## Standalone experiment

This branch builds directly on upstream master. It includes the shared Routes
picker and Next Route hotkey so the player can return from a requested via route
to the original route. It does not automatically generate alternatives and does
not need the alternative-routes PR, debug overlays, or underground-map PR.

Build with `./gradlew shadowJar`, or launch with `./gradlew run`. Enable Shortest
Path, find a route, then hover or right-click near a teleport destination or a
transport endpoint on the world map. Click the original route in the sidebar to
switch back, or configure Next Route under Hotkeys.

Grouped origins with different journey costs use the nearest reachable origin,
which need not give the cheapest complete route. Together with the bank-layer
join limitation above, this means a via answer is an experimental comparison,
not proof that every possible route through that journey was considered.
The standalone branch uses master's map coordinates; displaced underground maps
still need the separate underground-map fix.

Focused checks: `./gradlew test --tests '*ViaRoutesTest' --tests
'*AStarPathfinderViaTest' --tests '*WhyNotQueriesTest' --tests
'*WhyNotCandidatesTest' --tests '*MenuVerbsTest'`.

## The original proposal

## Problem

Players see *what* the route does, never *why*. When it differs from what they
would have done, they assume the plugin is wrong. Often the real reason is
something they can act on: a missing item, a setting they forgot, or a bank they
could have used instead.

This is different from the existing "unavailable" explanation (`explainUnavailable`,
`RejectionReason`, shown in debug tooltips). That one answers "why *can't* I use
this transport?" with a check on one transport. This feature answers "why was it
picked?" and "why *wasn't* this usable option picked?", which means comparing
route costs.

## The three answers

Every "why not X?" ends in one of these, and each points to an action:

| Verdict | Example | What the player can do |
|---|---|---|
| **Unavailable** | "Fairy ring BKR needs a Dramen staff, not found in inventory or bank" | Get the item or requirement |
| **Penalised by your settings** | "Varrock teleport tab is 9 faster, but Consumable teleport cost is set" | Change the setting, or accept the cost |
| **Slower** | "Ring of dueling → Castle Wars is +12" | None; the route is right |

**Penalised** matters most. The plugin overrode the raw fastest route because of a
setting, and players forget what they set. The penalty sources today are
per-transport-type costs, the consumable teleport cost, per-item thresholds
(`PathfinderConfig.getAdditionalTransportCost`), the Bank Visit Threshold, and
bank priority once it exists.

## Where it appears

1. **The Routes section: "Why this route?"** Each route row expands to show
   - each bank visit: which bank, what it picks up, and (phase 3) what banking
     saves;
   - which settings shaped this route: *"Avoided Varrock teleport tab (consumable): 9 faster"*;
   - (phase 3) *"Your bank (Ferox) is +38 without a Ring of dueling"*.
2. **Hover a transport or teleport on the world map: "Why not this?"** This is a
   player-facing version of the debug teleport-destination layer, and it gives
   one verdict for that transport. The player has already named what they
   expected, so this is the most direct answer.
3. **The in-game hint and map tooltip** get at most one short line, and only when
   the route breaks a habit (a non-preferred bank or a penalised winner). The
   full answer lives in the sidebar.

## How the verdict is computed

1. **Unavailable.** Call `PathfinderConfig.explainUnavailable(transport)`. If it
   gives a reason, that is the answer. `RejectionReason` is documented as internal
   tooling today, so this needs a wording table that turns each reason into
   player text with the setting or requirement named (for example `TELEPORT_MODE`
   becomes "Teleportation items set to inventory only").
2. **Otherwise, run a forced search** through that transport, on demand and in
   the background like alternative routes. Compare it with the chosen route:
   - Split each route's cost into real time and penalties. Path costs currently
     mix the two; only the reuse penalty is taken out (`duration()` in
     `AStarForwardSearch`). Work this out **afterwards** by summing
     `getAdditionalTransportCost` over the route's transports, plus the bank
     visit costs. That needs no extra memory per search state.
   - If the forced route is faster in real time but costs more once penalties
     are added: **Penalised**, naming the penalties it carries.
   - Otherwise: **Slower by** the real-time difference.
3. **Missing-item attribution** (phase 3), for "+38 *without a Ring of
   dueling*": rerun the forced route with the player's owned-but-absent items
   (`OwnedItems`) treated as carried. If the gap closes, name the transport that
   item unlocks on the relaxed route.

### Forcing a route through a transport

The simplest version is two searches: start → transport origin, then transport
destination → target. Leg 2 starts in the bank state that leg 1 ended in.
Teleports cast from anywhere have no fixed origin: leg 1 ends where the
teleport is first castable, which is a bank if it needs a bank pickup. Open
question: is the two-search version accurate enough, or should it be a
restriction inside one search?

## Wording rules

- Name items, requirements and settings the way the player sees them: "needs 54
  Magic", "Avoid consumables is on", never "penalty +40" or a reason constant.
- Show a bare number only when the difference really is just time.
- Show an explanation only where it can change what the player does. Don't list
  every option that lost.

## Phases

1. **Cheap, no extra searches.** Name the bank in route summaries. Add the
   "Why this route?" expander, listing the bank pickups and any penalties on the
   chosen route.
2. **"Why not this?" on hover**: the unavailable check, then the forced search
   and its verdict.
3. **What-ifs**: what banking saves compared with a carried-only route, the
   preferred-bank gap, and missing-item attribution.
4. **Later**: no route found to the target. "Reachable if you had a Dramen
   staff" is the same comparison run over the unavailable transports.

## Open questions

- Can a forced search per hover keep up with how fast players move the mouse?
  Debounce it, and cache results per (route, transport).
- Should the "penalised" check also flag penalties on the *chosen* route that
  cost the player time?
