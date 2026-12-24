# Preferred bank

Routing used to treat every bank in `destinations/game_features/bank.tsv` the
same: whichever bank made the whole trip cheapest won, even by one tick. Players
have a home bank that a teleport drops them beside: Castle Wars by ring of
dueling, the Crafting Guild by crafting cape, and so on. Those banks all cost
about the same to reach, so the route flips between them depending on where it
goes next, and players stop trusting it.

## Settings

Both live in the Banking section of the plugin settings, under **Bank Items**:

- **Preferred Bank** (`preferredBank`): None, the default, keeps the old
  behaviour exactly. The other options are the banks a teleport lands next to:
  Castle Wars, Crafting Guild, Deepfin Point, Farming Guild, Hallowed Sepulchre,
  Seers' Village and Shantay Pass.
- **Other Bank Threshold** (`costOtherBanks`, default 5 tiles): once a bank is
  preferred, a visit to any other bank costs this much more. The preferred bank
  costs the Bank Visit Threshold alone, and any other bank costs Bank Visit
  Threshold + Other Bank Threshold. The default is small on purpose: these banks
  are only a few tiles apart in cost, so a small margin settles the near-ties
  without making the route walk a long way.

## Behaviour

- **Soft, never forced.** The cost of reaching the preferred bank comes from what
  the player has *now*. Without their usual item the preferred bank may lose,
  which is correct.
- **A bank near the start counts as preferred.** A bank with a tile within the
  Other Bank Threshold of where the route starts (on the same floor) is charged
  like the preferred bank, so standing beside a bank never sends the route to the
  preferred one.
- The threshold applies against *not banking* too: a bank other than the
  preferred one must also save the threshold over a route that skips banking.
- **It only applies when the route banks**, that is when neither Bank Items nor Inventory Items is None
  and Use Teleportation Items or Use Teleportation Tablets is on, or when the target's items are in the
  bank. Banked coins, runes and staves count for transports only under the first condition.
- A preferred bank the player can't use (quest, varbit, skill) is never visited,
  like any inaccessible bank.

## Bank identity

`PreferredBank` names a bank by the `Info` name its `bank.tsv` tiles share, so
the preference survives edits to the tiles. `PreferredBanksTest` checks every
option still names a bank.

## Implementation

- `PreparedRoutingAccount.bankVisitCost(tile)` is the cost of banking at that
  tile. `bankVisitCost()` stays the cheapest visit, which is the preferred-bank
  cost.
- `AStarForwardSearch` treats a bank as reached at **arrival + its visit cost**:
  `updateBestBank` records that, and `relaxBank` compares a bank's own banked
  cost against it before casting banked globals. The bank-dominance check in
  `effectiveHeuristic` compares `g + bankVisitCost()`, which is identical to the
  old check while every bank costs the same.
- `SiteGraph` gives each bank's heuristic edges that bank's own visit cost.
- The sailing pathfinder's `VisitedTiles` still reads the single
  `getBankVisitCost()`; routes at sea never bank.

Tests: `PreferredBankTest` (routing, including the pruning regression),
`PathfinderConfigPreferredBanksTest` (the settings reach the account) and
`PreferredBanksTest` (names).

## Not yet

- Naming the bank in the route summary (`Bank (Castle Wars) > …`).
- Explaining a skipped preferred bank, e.g. *"Your bank (Castle Wars) is +38
  without a ring of dueling"*.
