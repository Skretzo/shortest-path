# "Why not?" route explanations (proof of concept)

Players often expect a route to use a teleport or transport they know, and assume
the plugin is wrong when it doesn't. This lets them point at that teleport on the
world map and ask **"Why not?"**. The answer says whether it can't be used, is
slower, or is faster but loses because of their own settings.

## Example

The numbers below are made up to show how it works.

Your route to Varrock takes **98 ticks**, but you expected it to use Varrock
Teleport. Open the world map and rest the mouse on the Varrock Teleport landing.
After a moment a tooltip appears:

```
Why not Varrock Teleport?
Via Varrock Teleport is 9 ticks faster, but
your settings add 20 more to it (Varrock
Teleport +20).
Right-click, Why not, to show it as a route.
```

Behind that answer:

1. The plugin finds the fastest route that uses Varrock Teleport: **109**.
2. It adds up the extra cost your settings put on that route's transports. Here
   a 20-tick cost on Varrock Teleport (for example, a cost on using consumable
   teleports) gives **20**.
3. Without settings the teleport route takes 109 − 20 = **89 ticks**, which is
   9 ticks faster than 98. With your settings it costs 109, which loses to 98.

To follow that route anyway, right-click the landing and choose **Why not Varrock
Teleport**. The route is shown and added to the sidebar's **Routes** list. Click
the original route there to switch back.

## Possible answers

- *Varrock Teleport is already on your route.*
- *Varrock Teleport isn't used: it needs 25 Magic.* (or the quest, item or
  setting that blocks it)
- *Varrock Teleport needs items from your bank, and Include Path To Bank is off.*
- *Via Varrock Teleport is 14 ticks slower: 112 against 98.*
- *Via Varrock Teleport is 9 ticks faster, but your settings add 20 more to it
  (Varrock Teleport +20).*
- *No route from where you are reaches Varrock Teleport.* / *No route from where
  Varrock Teleport lands reaches your target.*

The first three need no search, so they appear at once.

## What you can ask about

Right-click the world map on or near a teleport landing, a fairy ring, a
shortcut or any other transport. Anything within about 24 pixels of the click
counts (at least two tiles when zoomed right in), so pointing at the game's own
map icon is close enough. Under Set Target, up to six **Why not** entries appear,
nearest first:

- **Why not Varrock Teleport**: a teleport landing here.
- **Why not Fairy ring to here**: every fairy ring that dials this ring.
- **Why not Fairy ring from here**: every code you could dial from this ring.
- **Why not Squeeze-through Pipe**: a door, staircase, agility shortcut or other
  short hop, named by its menu text. Both directions are one choice.

Ships, charter ships and other transport types work like fairy rings. Agility
shortcuts that move you further than eight tiles go by their own name too.

A common answer for a shortcut needs no search: *Squeeze-through Pipe isn't used:
it needs 22 Agility.*

## How the route through a transport is found

It is two ordinary searches joined at the transport:

1. From where you are to where you take the transport. A teleport is cast where
   you stand if you carry what it needs; otherwise after the nearest bank.
2. From where the transport lands to your target. If the first search visited a
   bank, the second starts with the bank items.

For a group such as "Fairy ring to here", the first search stops at whichever ring
is nearest.

## Limits

- It can miss a faster route through the transport. The nearest fairy ring in a
  group might not give the fastest route overall. A route that banks *after* the
  transport, when banking before it would be faster, is not compared.
- The cost of bank visits set by your settings isn't split out yet, so it counts
  as travel time.
- It says what blocks a transport, but not which item is missing.

## Try it

Build with `./gradlew shadowJar`, or run with `./gradlew run`. Find a route, then
open the world map and hover over or right-click near a teleport landing or a
transport. You can also set a **Next Route** hotkey under Hotkeys to switch
between routes.

This branch builds on master alone. It includes the Routes list and Next Route
hotkey from the alternative-routes proof of concept, but doesn't search for
alternatives itself.

Focused tests: `./gradlew test --tests '*ViaRoutesTest' --tests
'*AStarPathfinderViaTest' --tests '*WhyNotQueriesTest' --tests
'*WhyNotCandidatesTest' --tests '*MenuVerbsTest'`.

## Ideas not built

- A "Why this route?" section in the sidebar listing each bank visit and any
  settings that shaped the route.
- Naming the missing item: "+38 without a Ring of dueling".
- When no route is found at all: "Reachable if you had a Dramen staff".
