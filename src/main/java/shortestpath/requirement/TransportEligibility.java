package shortestpath.requirement;

import java.util.*;
import net.runelite.api.gameval.*;
import shortestpath.ItemVariations;
import shortestpath.items.OwnedItems;
import shortestpath.pathfinder.*;
import shortestpath.requirement.model.*;
import shortestpath.settings.TeleportationItem;
import shortestpath.transport.*;
import lombok.*;
import lombok.experimental.Accessors;

/**
 * Immutable snapshot of everything transport item-requirement evaluation needs, captured
 * once per refresh on the client thread. One snapshot answers every layer's question so
 * they can no longer diverge:
 * <ul>
 * <li>{@link #usable} — the pathfinding verdict over the carried pool ({@code banked}
 * false) or the bank-path pool ({@code banked} true), honouring the teleportation-item
 * setting, the fairy-ring staff rule and the currency threshold.</li>
 * <li>{@link #satisfiedByPlayer} — the carried-pool-only check the overlays use, with no
 * currency threshold (the player already owns the items, so none would be spent).</li>
 * <li>{@link #bankPickupPlan} and {@link #targetPickupPlan} — the items the bank must
 * supply for one transport or target, plus the bank item ids to highlight.</li>
 * </ul>
 *
 * <p>The pools are fixed at construction: {@code carriedItems} is inventory + worn +
 * rune pouch in hand, {@code bankPathItems} additionally contains the bank contents when
 * bank paths are enabled (otherwise it is the carried pool), {@code bankHas} is the raw
 * bank contents and {@code bankPouchRunes} the runes inside a banked rune pouch.
 *
 * <p>Pickup witnesses are resolved in a canonical order shared by phrase and highlight:
 * the banked rune pouch first (when taken); then, per requirement the carried pool does
 * not satisfy, topping up a variant the player already carries across all OR branches in
 * declaration order; else the OR branches in declaration order with the pure
 * (first-listed) variant preferred; else staff ids, then offhand ids. The displayed item
 * id is the carried variant when topping up, else the chosen branch's first
 * (canonical) id.
 */
public final class TransportEligibility
{
	/**
	 * Fairy-ring staff requirement: a Dramen/Lunar staff, unless the Lumbridge Elite
	 * diary is complete. This is the single representation of that rule.
	 */
	private static final TransportItems DRAMEN_STAFF = new TransportItems(List.of(
		new ItemRequirement(null, ItemVariations.fromName("DRAMEN_STAFF").getIds(), null, 1)));

	private final Map<Integer, Integer> carriedItems;
	private final Map<Integer, Integer> bankPathItems;
	private final Map<Integer, Integer> bankHas;
	private final int bankPouchId;
	private final Map<Integer, Integer> bankPouchRunes;
	private final boolean fairyRingStaffRequired;
	private final TeleportationItem teleportationItemSetting;
	private final int currencyThreshold;
	private final Set<Unlock> unlocks;
	/**
	 * Packed destinations of the balloon routes whose log basket the player
	 * declared stocked — the destinations a {@link TransportType#HOT_AIR_BALLOON}
	 * transport may land on to be granted {@link Unlock#BALLOON_LOG_BASKET}.
	 */
	private final Set<Integer> balloonLogBasketDestinations;
	@Getter @Accessors(fluent = true) private final HeldItems heldItems;

	public TransportEligibility(
		Map<Integer, Integer> carriedItems,
		Map<Integer, Integer> bankPathItems,
		Map<Integer, Integer> bankHas,
		int bankPouchId,
		Map<Integer, Integer> bankPouchRunes,
		boolean fairyRingStaffRequired,
		TeleportationItem teleportationItemSetting,
		int currencyThreshold,
		Set<Unlock> unlocks,
		boolean bankSeen,
		Set<Integer> balloonLogBasketDestinations)
	{
		this.carriedItems = Map.copyOf(carriedItems);
		this.bankPathItems = Map.copyOf(bankPathItems);
		this.bankHas = Map.copyOf(bankHas);
		this.bankPouchId = bankPouchId;
		this.bankPouchRunes = Map.copyOf(bankPouchRunes);
		this.fairyRingStaffRequired = fairyRingStaffRequired;
		this.teleportationItemSetting = teleportationItemSetting;
		this.currencyThreshold = currencyThreshold;
		this.unlocks = Set.copyOf(unlocks);
		this.balloonLogBasketDestinations = Set.copyOf(balloonLogBasketDestinations);
		// What the player holds is a projection of this same collection: the carried
		// pool, plus the bank contents and a banked pouch's runes once the bank has
		// been seen — the one item snapshot also answers the target-status question.
		this.heldItems = new HeldItems(carriedItems, merged(merged(carriedItems, bankHas), bankPouchRunes), bankSeen);
	}

	/** The items of both maps, their quantities summed. */
	private static Map<Integer, Integer> merged(Map<Integer, Integer> first, Map<Integer, Integer> second)
	{
		Map<Integer, Integer> merged = new HashMap<>(first);
		second.forEach((itemId, quantity) -> merged.merge(itemId, quantity, Integer::sum));
		return merged;
	}

	/**
	 * Captures the client state both the pathfinding verdicts and the bank-pickup plans
	 * read: the carried pool (inventory + worn + rune pouch in hand), the bank-path pool
	 * (which adds the bank contents when bank paths are enabled), the bank contents
	 * themselves, the runes inside a banked rune pouch, the fairy-ring staff gate and
	 * the currency threshold. {@code balloonLogBasketDestinations} additionally
	 * captures the packed destinations of the balloon routes whose log basket the
	 * player declared stocked. Shared by
	 * {@link RequirementContext#capture RequirementContext.capture}
	 * and the lazy {@code PathfinderConfig#getEligibility()} rebuild so exactly one
	 * collection path exists.
	 */
	public static TransportEligibility collect(
		PlayerStateSource source,
		Map<Integer, Integer> bank,
		TeleportationItem teleportationItemSetting,
		int currencyThreshold,
		boolean includeBankPath,
		Set<Unlock> unlocks,
		Set<Integer> balloonLogBasketDestinations)
	{
		Map<Integer, Integer> carriedItems = new HashMap<>();
		OwnedItems.addContainer(carriedItems, source.itemContainer(InventoryID.INV));
		OwnedItems.addContainer(carriedItems, source.itemContainer(InventoryID.WORN));
		Map<Integer, Integer> bankHas = bank == null ? Map.of() : bank;
		Map<Integer, Integer> bankPathItems = new HashMap<>(carriedItems);
		if (includeBankPath && TeleportationItemPolicy.includesBank(teleportationItemSetting))
		{
			bankPathItems = merged(carriedItems, bankHas);
		}
		source.addRunePouchContents(carriedItems);
		source.addRunePouchContents(bankPathItems);
		int bankPouchId = OwnedItems.RUNE_POUCHES.stream().filter(bankHas::containsKey).findFirst().orElse(-1);
		Map<Integer, Integer> bankPouchRunes = bankPouchId == -1
			? Map.of()
			: source.runePouchContents();
		boolean fairyRingStaffRequired =
			source.varbit(VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE) != 1;
		return new TransportEligibility(carriedItems, bankPathItems, bankHas, bankPouchId, bankPouchRunes,
			fairyRingStaffRequired, teleportationItemSetting, currencyThreshold,
			unlocks, bank != null, balloonLogBasketDestinations);
	}

	/**
	 * The unlocks one transport's requirements are evaluated with: the declared
	 * unlocks, plus {@link Unlock#BALLOON_LOG_BASKET} when the transport is a
	 * hot-air balloon whose destination basket the player declared stocked.
	 * The grant is destination-scoped — only balloon rows carry the
	 * {@code UNLOCK_BALLOON_LOG_BASKET} token, so nothing else can consume it,
	 * and a balloon route whose destination is not configured still demands
	 * its specific log.
	 */
	private Set<Unlock> unlocksFor(Transport transport)
	{
		if (transport.getType() != TransportType.HOT_AIR_BALLOON
			|| !balloonLogBasketDestinations.contains(transport.getDestination()))
		{
			return unlocks;
		}
		Set<Unlock> withBasket = EnumSet.of(Unlock.BALLOON_LOG_BASKET);
		withBasket.addAll(unlocks);
		return withBasket;
	}

	/** Injects the staff requirement for every fairy ring unless Lumbridge Elite is complete. */
	public Transport wrapFairyRingStaff(Transport transport)
	{
		if (!fairyRingStaffRequired || !TransportType.FAIRY_RING.equals(transport.getType()))
		{
			return transport;
		}
		return transport.withItemRequirements(
			TransportItems.merge(transport.getItemRequirements(), DRAMEN_STAFF));
	}

	/**
	 * Whether the transport's item requirements are met by the carried pool
	 * ({@link BankVisitState#CARRIED}) or the bank-path pool ({@link BankVisitState#BANKED}).
	 * Teleportation item transports are first bypassed or blocked by the
	 * teleportation-item setting; everything else defers to
	 * {@link TransportItems#isSatisfiedBy} at the configured currency threshold.
	 * The mixed mode evaluates consumables against the carried pool in both layers.
	 * Fairy rings reaching this point already carry the injected staff
	 * requirement — see {@link #wrapFairyRingStaff}.
	 */
	public boolean usable(Transport transport, BankVisitState banked)
	{
		// Mirror the requirement chain's teleportation-item gate: the shared
		// policy verdict bypasses the pools or rejects outright, and
		// item evaluation falls through to the selected pool below.
		TeleportationItemPolicy.Verdict verdict = TeleportRestriction.isItemTeleportType(transport.getType())
			? TeleportationItemPolicy.verdict(teleportationItemSetting, transport.isConsumable())
			: TeleportationItemPolicy.Verdict.EVALUATE_ITEMS;
		return verdict == TeleportationItemPolicy.Verdict.BYPASS
			|| verdict != TeleportationItemPolicy.Verdict.REJECT && satisfied(transport,
				banked == BankVisitState.BANKED && verdict == TeleportationItemPolicy.Verdict.EVALUATE_ITEMS
					? bankPathItems : carriedItems, currencyThreshold);
	}

	private boolean satisfied(Transport transport, Map<Integer, Integer> ownedItems, int currencyThreshold)
	{
		TransportItems transportItems = transport.getItemRequirements();
		return transportItems == null
			|| transportItems.isSatisfiedBy(ownedItems, heldItems.carriedAndBanked(), TransportItems.CURRENCIES, currencyThreshold,
				unlocksFor(transport));
	}

	/**
	 * Whether the carried pool alone meets the transport's item requirements, ignoring
	 * the currency threshold — the player already owns the items, so nothing is spent.
	 */
	public boolean satisfiedByPlayer(Transport transport)
	{
		return satisfied(transport, carriedItems, Integer.MAX_VALUE);
	}

	/**
	 * The items to pick up from the bank for one transport and the bank item ids to
	 * highlight. {@link BankPickupPlan#items} is {@code null} when the bank cannot fully
	 * supply the transport; the highlight ids are still populated with whatever relevant
	 * items the bank does hold.
	 */
	public BankPickupPlan bankPickupPlan(Transport transport)
	{
		Map<Integer, Long> items = new LinkedHashMap<>();
		Set<Integer> bankItemIds = new HashSet<>();
		if (transport.getItemRequirements() == null)
		{
			return new BankPickupPlan(items, bankItemIds);
		}

		// Prefer the bank rune pouch over individual runes. This avoids surfacing
		// combination rune variants (mist, dust, etc.) when the pouch already covers
		// the requirement.
		Set<Unlock> transportUnlocks = unlocksFor(transport);
		Map<Integer, Integer> carried = carriedItems;
		if (takesBankPouch(transport, transportUnlocks))
		{
			carried = merged(carriedItems, bankPouchRunes);
			items.put(bankPouchId, 1L);
			bankItemIds.add(bankPouchId);
		}

		boolean fullySupplied = true;
		for (ItemRequirement req : transport.getItemRequirements().getRequirements())
		{
			if (playerSatisfies(req, carried, transportUnlocks))
			{
				continue;
			}

			// Highlight every bank item that covers part of the shortfall: all item
			// variants of each OR branch at that branch's quantity, plus any covering
			// staff or offhand the bank holds. Resolve the pickup under the canonical
			// witness order: topping up a variant the player already carries, across all
			// OR branches, saves a slot, so it beats the branches in declaration order
			// (pure item variant first within each branch). The displayed item id is the
			// carried variant when topping up, else the chosen branch's canonical id.
			ItemRequirement.Branch chosen = null;
			int carriedId = -1;
			for (ItemRequirement.Branch branch : req.getBranches())
			{
				for (int id : covering(branch.getItemIds(), pickupQuantity(branch), carried, bankHas))
				{
					bankItemIds.add(id);
					boolean toppingUp = carriedId == -1 && carried.getOrDefault(id, 0) > 0;
					if (toppingUp)
					{
						carriedId = id;
					}
					if (toppingUp || chosen == null)
					{
						chosen = branch;
					}
				}
			}
			List<Integer> substitutes = covering(req.getStaffIds(), 1, Map.of(), bankHas);
			substitutes.addAll(covering(req.getOffhandIds(), 1, Map.of(), bankHas));
			bankItemIds.addAll(substitutes);

			if (chosen != null)
			{
				items.merge(carriedId != -1 ? carriedId : chosen.getItemIds()[0],
					(long) (pickupQuantity(chosen) - carried.getOrDefault(carriedId, 0)), Long::sum);
			}
			else if (!substitutes.isEmpty())
			{
				items.merge(substitutes.get(0), 1L, Long::sum);
			}
			else
			{
				fullySupplied = false; // bank can't satisfy this requirement
			}
		}
		return new BankPickupPlan(fullySupplied ? items : null, bankItemIds);
	}

	/**
	 * The pickup plan for a target's required items: {@link BankPickupPlan#items} holds one
	 * entry per item group the player doesn't already carry, keyed by the first bank-covering
	 * item id of the covering OR branch and valued at the shortfall quantity; each entry is a
	 * separate display phrase. {@link BankPickupPlan#bankItemIds} collects every covering bank
	 * item across all branches. Item groups the player carries and groups the bank cannot
	 * cover contribute nothing.
	 */
	public BankPickupPlan targetPickupPlan(TransportItems targetItems)
	{
		Map<Integer, Long> items = new LinkedHashMap<>();
		Set<Integer> bankItemIds = new HashSet<>();
		for (ItemRequirement group : targetItems.getRequirements())
		{
			if (playerSatisfies(group, carriedItems, Set.of()))
			{
				continue;
			}
			boolean phrased = false;
			for (ItemRequirement.Branch branch : group.getBranches())
			{
				for (int id : covering(branch.getItemIds(), branch.getQuantity(), carriedItems, bankHas))
				{
					bankItemIds.add(id);
					if (!phrased)
					{
						items.put(id, (long) branch.getQuantity() - carriedItems.getOrDefault(id, 0));
						phrased = true;
					}
				}
			}
		}
		return new BankPickupPlan(items, bankItemIds);
	}

	/**
	 * The result of {@link #bankPickupPlan} or {@link #targetPickupPlan}:
	 * the pickup items (id to quantity; {@code null} when the
	 * bank cannot fully supply the transport) and the bank item ids to highlight.
	 */
	@AllArgsConstructor(access = AccessLevel.PRIVATE)
	public static final class BankPickupPlan
	{
		public final Map<Integer, Long> items;
		public final Set<Integer> bankItemIds;
	}

	/**
	 * Returns true if the player already meets this requirement on its own, with enough of
	 * one item variant of any OR branch at that branch's quantity, or with a staff or
	 * offhand that substitutes for it. An unlock branch is met by declaring its unlock;
	 * it can never be covered by items, so it never contributes a pickup.
	 */
	private boolean playerSatisfies(ItemRequirement req, Map<Integer, Integer> playerHas, Set<Unlock> unlocks)
	{
		for (ItemRequirement.Branch branch : req.getBranches())
		{
			if (branch.getUnlock() != null && unlocks.contains(branch.getUnlock())
				|| !covering(branch.getItemIds(), pickupQuantity(branch), playerHas,
					branch.isFromBank() ? bankHas : Map.of()).isEmpty())
			{
				return true;
			}
		}
		return !covering(req.getStaffIds(), 1, Map.of(), playerHas).isEmpty()
			|| !covering(req.getOffhandIds(), 1, Map.of(), playerHas).isEmpty();
	}

	/**
	 * The ids of {@code itemIds} that {@code source} holds enough of to make up what {@code carried} lacks of
	 * {@code requiredQty}. Item variations list the pure item first, so it comes before combination variants.
	 */
	private static List<Integer> covering(int[] itemIds, int requiredQty, Map<Integer, Integer> carried,
		Map<Integer, Integer> source)
	{
		List<Integer> covering = new ArrayList<>();
		for (int id : itemIds == null ? new int[0] : itemIds)
		{
			if (source.getOrDefault(id, 0) >= requiredQty - carried.getOrDefault(id, 0))
			{
				covering.add(id);
			}
		}
		return covering;
	}

	/**
	 * Returns the quantity an OR branch asks for: the branch quantity when that is
	 * positive, otherwise 1.
	 */
	private static int pickupQuantity(ItemRequirement.Branch branch)
	{
		return Math.max(branch.getQuantity(), 1);
	}

	/**
	 * Whether to take the bank rune pouch: when, for at least one requirement the player doesn't already meet,
	 * either the pouch alone covers the shortfall of any OR branch at that branch's quantity,
	 * or loose bank items alone cover the shortfall of no OR branch but the pouch and loose
	 * bank items together cover the shortfall of one of them (counted per item ID, never
	 * across variants).
	 */
	private boolean takesBankPouch(Transport transport, Set<Unlock> unlocks)
	{
		Map<Integer, Integer> pouchAndBank = merged(bankHas, bankPouchRunes);
		for (ItemRequirement req : transport.getItemRequirements().getRequirements())
		{
			if (playerSatisfies(req, carriedItems, unlocks))
			{
				continue;
			}
			boolean pouchAlone = false;
			boolean looseAlone = false;
			boolean combined = false;
			for (ItemRequirement.Branch branch : req.getBranches())
			{
				int qty = pickupQuantity(branch);
				pouchAlone |= !covering(branch.getItemIds(), qty, carriedItems, bankPouchRunes).isEmpty();
				looseAlone |= !covering(branch.getItemIds(), qty, carriedItems, bankHas).isEmpty();
				combined |= !covering(branch.getItemIds(), qty, carriedItems, pouchAndBank).isEmpty();
			}
			if (pouchAlone || !looseAlone && combined)
			{
				return true;
			}
		}
		return false;
	}
}
