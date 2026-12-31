package shortestpath.requirement.model;

import java.util.*;
import java.util.stream.*;

import lombok.*;
import shortestpath.Util;

/**
 * Represents an item requirement with its variations and quantity.
 * For example: AIR_RUNE=3 where AIR_RUNE can be substituted by DUST_RUNE,
 * SMOKE_RUNE, etc.
 * OR alternatives are kept as separate {@link Branch branches} with their own
 * quantities, for example SHANTAY_PASS=1|COINS=5 is satisfied by one Shantay
 * pass or by 5 coins.
 */
@Getter
@EqualsAndHashCode
@ToString
public final class ItemRequirement
{
	/**
	 * One {@code NAME=quantity} alternative of an OR group. Its itemIds are
	 * that item's variation ids.
	 */
	@Getter
	@EqualsAndHashCode
	@ToString
	@AllArgsConstructor(access = AccessLevel.PRIVATE)
	public static final class Branch
	{
		private final int[] itemIds;
		private final int[] staffIds;
		private final int[] offhandIds;
		private final int quantity;
		/**
		 * The declared unlock this branch references, or {@code null} for a
		 * regular item branch. An unlock branch carries no item ids, so its
		 * {@link #itemIds} is always {@code null}.
		 */
		private final Unlock unlock;
		/** Whether the items may be in the bank as well as carried: {@code BANK_COINS}, as a shipwright takes coins from either. */
		private final boolean fromBank;

		/** An item branch: quantity of any of itemIds, or their staves or offhands. */
		public Branch(int[] itemIds, int[] staffIds, int[] offhandIds, int quantity)
		{
			this(itemIds, staffIds, offhandIds, quantity, null, false);
		}

		/** A branch met by declaring {@code unlock}. */
		public static Branch unlock(Unlock unlock)
		{
			return new Branch(null, null, null, 1, unlock, false);
		}

		/** This branch, with its items taken from the bank as well as the inventory. */
		public Branch fromBank()
		{
			return new Branch(itemIds, staffIds, offhandIds, quantity, unlock, true);
		}

		/** Every id that meets this branch: its items, staves and offhands; none for an unlock. */
		public IntStream ids()
		{
			return Stream.of(itemIds, staffIds, offhandIds).filter(Objects::nonNull).flatMapToInt(Arrays::stream);
		}
	}

	/**
	 * The OR alternatives of this requirement, in declaration order, each with
	 * its own quantity. A requirement without OR alternatives has one branch.
	 */
	private final List<Branch> branches;

	public ItemRequirement(int[] itemIds, int[] staffIds, int[] offhandIds, int quantity)
	{
		this(List.of(new Branch(itemIds, staffIds, offhandIds, quantity)));
	}

	public ItemRequirement(List<Branch> branches)
	{
		if (branches == null || branches.isEmpty())
		{
			throw new IllegalArgumentException("An item requirement needs at least one branch");
		}
		this.branches = List.copyOf(branches);
	}

	/** The staves of every branch, which can substitute runes for this requirement. */
	public int[] getStaffIds()
	{
		return Util.concatenate(branches.stream().map(Branch::getStaffIds).toArray(int[][]::new));
	}

	/** The offhands of every branch, which can substitute for this requirement. */
	public int[] getOffhandIds()
	{
		return Util.concatenate(branches.stream().map(Branch::getOffhandIds).toArray(int[][]::new));
	}

	/**
	 * A pure-unlock requirement consists only of unlock branches: it is
	 * satisfied by declaring any one of them and can never be covered by
	 * items, staves or offhands. Item evaluation is not the only gate for
	 * such requirements, since an Item Check other than Carried skips item
	 * evaluation entirely.
	 */
	public boolean isPureUnlock()
	{
		return branches.stream().allMatch(branch -> branch.getUnlock() != null);
	}
}
