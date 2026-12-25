package shortestpath.presentation;

import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.PathStep;
import shortestpath.transport.Transport;

/**
 * What a displayed route means, worked out once when its search finishes (and again when the
 * player's items change), so the overlays only draw it. Nothing here depends on where the player
 * stands: overlays that care about "what's next" ask for {@link #progress} and look after it.
 */
@RequiredArgsConstructor
public final class RoutePlan
{
	public static final RoutePlan EMPTY = new RoutePlan(List.of(), List.of(), null, Set.of(), -1);

	// Extra tiles of grace past the recalculation distance: beyond it the route recalculates but the
	// stale path stays on screen while the replacement is computed, so its nearest step still guides.
	private static final int REPLANNING_MARGIN_TILES = 5;

	public final List<PathStep> path;
	/** One per edge the route takes a transport on, in route order. */
	public final List<Hint> hints;
	/** Where the route switches to banked items, or {@code null} when it never does. */
	public final BankStop bankStop;
	/** Items that satisfy the fairy rings up to {@link #lastFairyRingIndex}. */
	public final Set<Integer> fairyRingItemIds;
	public final int lastFairyRingIndex;

	/** A transport taken from step {@code index}, labelled at {@code labelTile} (a boat's berth when boarding). */
	@RequiredArgsConstructor
	public static final class Hint
	{
		public final int index;
		public final int labelTile;
		public final Set<Transport> transports;
		/** Labels of the transports the player can use, or of all of them when none. */
		public final List<String> labels;
	}

	/** The step before the switch to banked items, and what to take out there (nothing before a bank is seen). */
	@RequiredArgsConstructor
	public static final class BankStop
	{
		public final int index;
		public final int tile;
		public final List<String> pickups;
		public final Set<Integer> bankItemIds;
	}

	/**
	 * How far along {@code path} the player is: the step they stand on, else the nearest step while the
	 * route is still shown (within the recalculation distance plus a margin), else -1. Steps on other
	 * planes are never nearest.
	 */
	public static int progress(List<PathStep> path, int playerLocation, int recalculateDistance)
	{
		int maxDistance = recalculateDistance < 0 ? Integer.MAX_VALUE : recalculateDistance + REPLANNING_MARGIN_TILES;
		int bestIndex = -1;
		int bestDistance = Integer.MAX_VALUE;
		for (int i = 0; i < path.size() && bestDistance > 0; i++)
		{
			// Other planes are Integer.MAX_VALUE away, so never nearest
			int distance = WorldPointUtil.distanceBetween(playerLocation, path.get(i).getPackedPosition());
			if (distance < bestDistance && distance < maxDistance)
			{
				bestDistance = distance;
				bestIndex = i;
			}
		}
		return bestIndex;
	}

	/** The transports of the next hint at or after {@code progress}; empty when there is none. */
	public Set<Transport> nextTransports(int progress)
	{
		for (Hint hint : hints)
		{
			if (progress >= 0 && hint.index >= progress)
			{
				return hint.transports;
			}
		}
		return Set.of();
	}
}
