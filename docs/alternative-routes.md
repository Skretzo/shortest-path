# Alternative routes (proof of concept)

After finding the fastest route, the plugin looks for up to two more routes that
use different teleports or transports. Players can then pick one they prefer, even
if it takes a little longer.

## Example

The numbers below are made up to show how it works.

You set a target in Seers' Village. The fastest route is **Camelot Teleport,
then walk: 100 ticks**.

1. **Set a budget.** An alternative may be up to 25% slower than the fastest
   route, or 20 ticks slower if that is more. Here that is 25 ticks, so nothing
   over 125 ticks is offered.
2. **Search again, charging for reuse.** Using Camelot Teleport again now costs
   an extra 25 ticks, so any Camelot route scores at least 100 + 25 = 125. A
   route through **Fairy ring CJR at 112 ticks** scores better, so it becomes
   route 2 (+12 ticks).
3. **Search once more**, now charging for both Camelot Teleport and the CJR fairy
   ring. A **charter ship to Catherby at 121 ticks** becomes route 3 (+21 ticks).

The sidebar then shows:

```
Routes
Fastest · 100 ticks
  Camelot Teleport
+12 ticks · 112 ticks
  Fairy ring CJR
+21 ticks · 121 ticks
  Charter ship
```

The extra 25-tick charge only steers the search. The times shown are real travel
times.

## What counts as a different route

Only **journeys** count: teleports, and transports that move you more than eight
tiles. Doors, stairs and short jumps don't. Otherwise the plugin would offer
"the same route, but walk around this door", which isn't a real choice.

A journey is identified by where it lands. Camelot Teleport cast from the
spellbook and from a tablet is the same journey.

Each new route must use a different set of journeys from every route already
offered. The search stops early if it finds nothing new.

## Try it

Build with `./gradlew shadowJar`, or run with `./gradlew run`. Set a target. When
there are alternatives, a **Routes** list appears under the sidebar search. Click
a row to show that route. You can also set a **Next Route** hotkey under Hotkeys;
it cycles the routes and says in chat which one is showing.

A new target, a restarted route or a routing setting change goes back to the
fastest route.

## Limits

- The extra searches run after the first route appears, on the same thread as
  other pathfinding work, so they can delay it on long routes.
- It can miss a valid alternative. The search keeps only the best way to reach
  each tile, so a slightly worse path that would have led somewhere new is lost.
- Routes appear in the order found, not sorted. Routes that differ only in
  where you bank are not filtered out.

Focused tests: `./gradlew test --tests '*AlternativeRoutesTest' --tests
'*AStarPathfinderAlternativesTest' --tests '*ShortestPathPanelLayoutTest'`.
