package shortestpath.pathfinder.astar;

import java.util.*;
import java.util.function.ToIntFunction;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.pathfinder.*;
import shortestpath.transport.*;
import lombok.*;
import lombok.experimental.Accessors;

/** Immutable account/config snapshot used by the A* graph. Equal snapshots route alike. */
@Accessors(fluent = true)
@EqualsAndHashCode
public final class PreparedRoutingAccount
{
	@Getter private final boolean bankPathEnabled;
	/** Bank tiles this account may use, in unsigned order: a subset of the static bank tiles. */
	private final int[] accessibleBankTiles;
	/** The cheapest bank visit: a preferred bank's. */
	@Getter private final int bankVisitCost;
	/** In unsigned order; empty when every bank counts as preferred. */
	private final int[] preferredBankTiles;
	private final int otherBankCost;
	private final View[] local = new View[2];
	/** The global teleports castable with each {@link TeleportCapability}, by ordinal, in each bank layer. */
	private final View[][] global = new View[TeleportCapability.values().length][2];

	/**
	 * @param accessibleBankTiles the bank tiles whose requirements this account meets, as resolved by
	 * {@code PathfinderConfig.bankAccessible}; the static data knows every bank, so this decides
	 * which of them may switch a route into the banked layer
	 * @param bankVisitCost what switching into the banked layer costs
	 * ({@code PathfinderConfig.getBankVisitCost})
	 * @param otherBankCost what a bank outside {@code preferredBankTiles} costs on top; no preferred
	 * banks charges every bank the same
	 */
	public PreparedRoutingAccount(TransportAvailability carried, TransportAvailability banked, boolean bankPathEnabled,
		Collection<Integer> accessibleBankTiles, int bankVisitCost, Collection<Integer> preferredBankTiles,
		int otherBankCost, ToIntFunction<Transport> additionalCost)
	{
		this.bankPathEnabled = bankPathEnabled;
		this.accessibleBankTiles = sortedUnsigned(accessibleBankTiles);
		this.bankVisitCost = CostArithmetic.validate(bankVisitCost);
		this.preferredBankTiles = sortedUnsigned(preferredBankTiles);
		this.otherBankCost = preferredBankTiles.isEmpty() ? 0 : CostArithmetic.validate(otherBankCost);
		for (int layer = 0; layer < 2; layer++)
		{
			TransportAvailability availability = layer == 0 ? carried : banked;
			List<Row> rows = new ArrayList<>();
			PrimitiveIntHashMap<Transport[]> transports = availability.getTransportsPacked();
			// The view sorts the rows: in the map's own order that takes six times the comparisons, on the client thread
			int[] origins = transports.keys();
			Arrays.sort(origins);
			for (int origin : origins)
				for (Transport transport : transports.get(origin)) rows.add(new Row(origin, transport, additionalCost));
			local[layer] = new View(rows);
			for (TeleportCapability capability : TeleportCapability.values())
			{
				rows.clear();
				for (Transport transport : availability.getUsableTeleports())
					if (capability.canCast(transport)) rows.add(new Row(0, transport, additionalCost));
				global[capability.ordinal()][layer] = new View(rows);
			}
		}
	}

	private static int[] sortedUnsigned(Collection<Integer> tiles)
	{
		return IntArrays.sortedUnsigned(tiles.stream().mapToInt(Integer::intValue).toArray());
	}

	/**
	 * Whether this account may bank at {@code packedTile}. Only meaningful for a tile the static
	 * data marks as a bank; the forward search asks only there, so the binary search stays rare.
	 */
	public boolean bankAccessible(int packedTile)
	{
		return IntArrays.binarySearch(accessibleBankTiles, packedTile) >= 0;
	}
	/** The cost of switching into the banked layer at the accessible bank {@code packedTile}. */
	public int bankVisitCost(int packedTile)
	{
		return otherBankCost == 0 || IntArrays.binarySearch(preferredBankTiles, packedTile) >= 0
			? bankVisitCost : CostArithmetic.add(bankVisitCost, otherBankCost);
	}

	View localView(BankVisitState banked)
	{
		return local[banked.ordinal()];
	}

	/** The global teleports castable with {@code capability}; {@link TeleportCapability#ALL} has every one. */
	View globalView(TeleportCapability capability, BankVisitState banked)
	{
		return global[capability.ordinal()][banked.ordinal()];
	}

	/** Transports by origin and then destination, both in unsigned order. */
	@EqualsAndHashCode
	static final class View
	{
		/** The rows' origins. */
		final int[] origins;
		final Row[] rows;

		View(List<Row> rows)
		{
			this.rows = rows.toArray(new Row[0]);
			Arrays.sort(this.rows, View::compare);
			origins = Arrays.stream(this.rows).mapToInt(row -> row.origin).toArray();
		}

		// Not a chain of comparators: in the client that took over a quarter of the client thread's time during queries
		private static int compare(Row row, Row other)
		{
			int order = Integer.compareUnsigned(row.origin, other.origin);
			if (order == 0) order = Integer.compareUnsigned(row.destination, other.destination);
			if (order == 0) order = Integer.compare(row.cost, other.cost);
			if (order == 0) order = row.type.compareTo(other.type);
			return order != 0 ? order : Integer.compare(row.maxWildernessLevel, other.maxWildernessLevel);
		}

		/** The first row at {@code tile}, or past every row before it if there is none. */
		int from(int tile)
		{
			return IntArrays.lowerBound(origins, tile);
		}

		boolean leaves(int tile)
		{
			int row = from(tile);
			return row < origins.length && origins[row] == tile;
		}
	}

	/**
	 * One transport from one origin: it may have others, as every transport in the house has the landing tile.
	 * A graph kept for an equal account shows its own transports, so equality covers the type, name, object and items: it
	 * must not show a spell once the player has a tablet instead, or one item once they have another. The transport itself
	 * is left out, as each refresh makes some anew, such as the sailing ones.
	 */
	@EqualsAndHashCode
	static final class Row
	{
		final int origin, destination, cost, maxWildernessLevel;
		final TransportType type;
		/** For equality only. */
		final Object displayInfo, objectInfo, items;
		@EqualsAndHashCode.Exclude
		final Transport transport;

		Row(int origin, Transport transport, ToIntFunction<Transport> additionalCost)
		{
			this.origin = origin;
			this.transport = transport;
			destination = transport.getDestination();
			type = transport.getType();
			displayInfo = transport.getDisplayInfo();
			objectInfo = transport.getObjectInfo();
			items = transport.getItemRequirements();
			maxWildernessLevel = transport.getMaxWildernessLevel();
			cost = CostArithmetic.add(transport.getDuration(), additionalCost.applyAsInt(transport));
		}
	}
}
