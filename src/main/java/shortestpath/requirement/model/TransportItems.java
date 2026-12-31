package shortestpath.requirement.model;

import java.util.*;
import java.util.function.*;
import java.util.stream.IntStream;

import lombok.*;
import net.runelite.api.gameval.ItemID;

/**
 * Represents all item requirements for a transport.
 * All requirements must be satisfied.
 */
@Getter
@EqualsAndHashCode
@ToString
public final class TransportItems
{
	/**
	 * Item ids treated as spendable currency by {@link #isSatisfiedBy}: a branch priced
	 * in one of these counts only when the price is within the configured currency
	 * threshold.
	 */
	public static final Set<Integer> CURRENCIES = Set.of(
		ItemID.COINS, ItemID.VILLAGE_TRADE_STICKS, ItemID.ECTOTOKEN, ItemID.WARGUILD_TOKENS);

	private final List<ItemRequirement> requirements;

	public TransportItems(List<ItemRequirement> requirements)
	{
		this.requirements = List.copyOf(requirements);
	}

	/**
	 * Whether every ANDed requirement retains an unblocked OR alternative —
	 * the transport-set gate for player-declared per-item restrictions. A
	 * transport drops out of consideration only when some requirement's last
	 * alternative is blocked; blocking one variant of an OR group leaves the
	 * rest routable. Satisfaction and ownership are separate questions
	 * answered by {@link #isSatisfiedBy}.
	 */
	public boolean survivesBlockedItems(Set<Integer> blockedIds)
	{
		return survives(ItemRequirement.Branch::ids, blockedIds::contains);
	}

	/**
	 * Whether every ANDed requirement retains an OR branch that is not
	 * option-blocked at {@code packedDest} — the destination-scoped sibling
	 * of {@link #survivesBlockedItems}. An empty {@code blockedDests} map
	 * means nothing is option-blocked anywhere; otherwise every requirement
	 * must keep at least one branch whose item ids do not all resolve to a
	 * blocked (representative, destination) pair.
	 */
	public boolean survivesOptionBlocks(int packedDest,
		Map<Integer, Integer> repIndex, Map<Integer, Set<Integer>> blockedDests)
	{
		return survives(branch -> Arrays.stream(branch.getItemIds() == null ? new int[0] : branch.getItemIds()),
			id -> blockedDests.getOrDefault(repIndex.getOrDefault(id, -1), Set.of()).contains(packedDest));
	}

	// A branch survives with an id that is not blocked, or with no ids at all, as an unlock
	private boolean survives(Function<ItemRequirement.Branch, IntStream> ids, IntPredicate blocked)
	{
		return requirements.stream().allMatch(req -> req.getBranches().stream().anyMatch(branch ->
			ids.apply(branch).count() == 0 || !ids.apply(branch).allMatch(blocked)));
	}

	/** Every id that meets any of these requirements, substitutes included. */
	public IntStream ids()
	{
		return requirements.stream().flatMap(req -> req.getBranches().stream()).flatMapToInt(ItemRequirement.Branch::ids);
	}

	/**
	 * Merges two TransportItems, combining all requirements from both.
	 * If either is null, returns the other.
	 */
	public static TransportItems merge(TransportItems first, TransportItems second)
	{
		if (first == null)
		{
			return second;
		}
		if (second == null)
		{
			return first;
		}
		List<ItemRequirement> merged = new ArrayList<>();
		merged.addAll(first.requirements);
		merged.addAll(second.requirements);
		return new TransportItems(merged);
	}

	/**
	 * Gets the number of item requirements.
	 */
	public int size()
	{
		return requirements.size();
	}

	/**
	 * Returns whether the player can satisfy every item requirement at once.
	 *
	 * <p>Runes (and other counted items) are applied first, then at most one offhand
	 * (tome), then at most one staff. Combination staves may cover multiple leftover
	 * rune types because the same item id appears in more than one staff list. Two
	 * different staves cannot be used together.
	 *
	 * {@code unlocks} are the player-declared {@link Unlock unlocks}. An unlock branch of an OR group
	 * is satisfied when its unlock is declared; it never relieves item terms
	 * of other branches and is never covered by items, staves or offhands.
	 * {@code withBank} counts the items of a {@link ItemRequirement.Branch#isFromBank} branch.
	 */
	public boolean isSatisfiedBy(Map<Integer, Integer> itemCounts, Map<Integer, Integer> withBank,
		int currencyThreshold, Set<Unlock> unlocks)
	{
		boolean usedOffhand = false;
		Set<Integer> staves = null;
		for (ItemRequirement req : requirements)
		{
			Boolean itemsResult = satisfiedByItems(req, itemCounts, withBank, currencyThreshold, unlocks);
			if (itemsResult == null)
			{
				return false;
			}
			if (itemsResult)
			{
				continue;
			}
			if (!usedOffhand && !owned(req, ItemRequirement.Branch::getOffhandIds, itemCounts).isEmpty())
			{
				usedOffhand = true;
				continue;
			}
			// One staff must cover everything left over
			Set<Integer> covering = owned(req, ItemRequirement.Branch::getStaffIds, itemCounts);
			if (staves != null)
			{
				covering.retainAll(staves);
			}
			if (covering.isEmpty())
			{
				return false;
			}
			staves = covering;
		}
		return true;
	}

	/**
	 * {@code true} if counted items pay this requirement through any OR branch at that
	 * branch's quantity, {@code false} if not, {@code null} if the player has the items
	 * but every covering branch exceeds the currency threshold. A satisfied branch wins
	 * over a blocked one, whatever their order.
	 */
	private static Boolean satisfiedByItems(ItemRequirement req, Map<Integer, Integer> itemCounts,
		Map<Integer, Integer> withBank, int currencyThreshold, Set<Unlock> unlocks)
	{
		boolean blocked = false;
		for (ItemRequirement.Branch branch : req.getBranches())
		{
			if (branch.getUnlock() != null && unlocks.contains(branch.getUnlock()))
			{
				return true;
			}
			int quantity = branch.getQuantity();
			for (int itemId : branch.getItemIds() == null ? new int[0] : branch.getItemIds())
			{
				int owned = (branch.isFromBank() ? withBank : itemCounts).getOrDefault(itemId, 0);
				if (quantity > 0 ? owned >= quantity : owned == 0)
				{
					if (!CURRENCIES.contains(itemId) || quantity <= currencyThreshold)
					{
						return true;
					}
					blocked = true;
					break;
				}
			}
		}
		return blocked ? null : false;
	}

	/** The player's staves or offhands, by {@code ids}, that cover any OR branch; one covers any quantity. */
	private static Set<Integer> owned(ItemRequirement req, Function<ItemRequirement.Branch, int[]> ids,
		Map<Integer, Integer> itemCounts)
	{
		Set<Integer> owned = new HashSet<>();
		for (ItemRequirement.Branch branch : req.getBranches())
		{
			int[] substitutes = ids.apply(branch);
			for (int itemId : substitutes == null ? new int[0] : substitutes)
			{
				if (branch.getQuantity() > 0 == itemCounts.getOrDefault(itemId, 0) > 0)
				{
					owned.add(itemId);
				}
			}
		}
		return owned;
	}
}
