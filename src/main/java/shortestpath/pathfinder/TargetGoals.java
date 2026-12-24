package shortestpath.pathfinder;

import java.util.*;
import java.util.function.IntPredicate;
import shortestpath.WorldPointUtil;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Resolves the requested targets into the tiles a search should terminate on.
 * A walkable target terminates on itself; a blocked target can never produce
 * walk-in edges, so it expands to the nearest fallback tiles within the
 * configured unreachable distance — every walkable tile in the square, or only
 * the tiles on the target's enclosed (interior) side when
 * collisionAwareBlockedTargets is on (issue #640). That is
 * {@link #collisionRule}; a search can resolve its targets with another
 * {@link GoalRule}, which can use the ring and wall helpers here.
 */
public final class TargetGoals
{
	// How many walking steps the enclosure check around a blocked target
	// takes. Must stay short: within a couple of steps a wall still separates
	// the two sides, while further out both sides connect around wall ends.

	// How far out from a blocked target to score walkable candidates. Tiles
	// in the innermost ring holding a sufficiently enclosed candidate become
	// goals, so this bounds the enclosure scan; deeper rings only contribute
	// transport destinations.

	// Upper bound for the blocked-target expansion scan. The unreachable distance
	// config allows values up to 20000; scanning a (2r+1)^2 square per blocked
	// target must stay cheap since it runs per request.
	private static final int MAX_GOAL_EXPANSION_RADIUS = 64;

	@Getter @Accessors(fluent = true) private final Set<Integer> goals;
	private final boolean viable;
	private final Map<Integer, Set<Integer>> fallbacks;
	private final Set<Integer> viableTargets;
	private final Set<Integer> blockedTargets;

	private TargetGoals(Set<Integer> goals, boolean viable, Map<Integer, Set<Integer>> fallbacks,
		Set<Integer> viableTargets, Set<Integer> blockedTargets)
	{
		this.goals = goals;
		this.viable = viable;
		this.fallbacks = fallbacks;
		this.viableTargets = viableTargets;
		this.blockedTargets = blockedTargets;
	}

	/**
	 * The termination set: the requested targets plus, for each blocked target,
	 * the fallback tiles it resolved to.
	 */

	/**
	 * Whether any requested target could possibly terminate a search: non-blocked,
	 * a transport destination, or resolved to at least one walkable nearby tile.
	 * When false no goal can ever be visited, so the search can be skipped.
	 */
	public boolean hasViableGoal()
	{
		return viable;
	}

	/**
	 * The fallback tiles a blocked {@code target} resolved to; empty for a walkable target or one
	 * with no usable tile nearby. The target itself is not included.
	 */
	public Set<Integer> fallbacks(int target)
	{
		return fallbacks.getOrDefault(target, Set.of());
	}

	/** Whether {@code target} on its own could terminate a search, as {@link #hasViableGoal()}. */
	public boolean isViable(int target)
	{
		return viableTargets.contains(target);
	}

	/** Whether the target resolved to fallback tiles. */
	public boolean isBlocked(int target)
	{
		return blockedTargets.contains(target);
	}

	/**
	 * Resolves each of {@code targets} with {@code rule}: a target the search can end on is its own
	 * goal; any other is replaced by its fallback tiles. A target is viable when the search can end
	 * on it, a transport lands on it, or it has fallback tiles.
	 */
	public static TargetGoals resolve(Set<Integer> targets, IntPredicate transportDestination, GoalRule rule)
	{
		Set<Integer> resolvedGoals = targets;
		Map<Integer, Set<Integer>> fallbacks = new HashMap<>();
		Set<Integer> viableTargets = new HashSet<>();
		Set<Integer> blockedTargets = new HashSet<>();
		for (int target : targets)
		{
			if (rule.endsOnItself(target))
			{
				viableTargets.add(target);
				continue;
			}
			blockedTargets.add(target);
			// A transport landing on the target can still visit it even when the tile
			// is blocked for walking (e.g. fairy rings).
			if (transportDestination.test(target))
			{
				viableTargets.add(target);
			}
			final Set<Integer> targetGoals = rule.fallbackTiles(target);
			if (!targetGoals.isEmpty())
			{
				if (resolvedGoals == targets)
				{
					resolvedGoals = new HashSet<>(targets);
				}
				resolvedGoals.addAll(targetGoals);
				fallbacks.put(target, targetGoals);
				viableTargets.add(target);
			}
		}
		return new TargetGoals(resolvedGoals, !viableTargets.isEmpty(), fallbacks, viableTargets, blockedTargets);
	}

	/**
	 * The rule decided from the collision map alone: a walkable target ends the search itself; a
	 * blocked target falls back as the class describes. The config values are read here, so a rule
	 * built when a search is created can be applied later on the search's own thread.
	 */
	public static GoalRule collisionRule(PathfinderConfig config, int start)
	{
		final CollisionMap map = config.getMap();
		final IntPredicate transportDestination = config::isTransportDestination;
		final int radius = expansionRadius(config.getUnreachableTargetDistance());

		return new GoalRule()
		{
			@Override
			public boolean endsOnItself(int target)
			{
				return !isBlocked(map, target);
			}

			// The target tile is blocked so it can never be walked into. Route to the
			// nearest fallback tiles within the configured unreachable distance
			// instead: walkable tiles, and blocked tiles that a transport can land
			// on (a teleport that lands adjacent to the target still gets close
			// enough). Both modes scan expanding rings and keep only the innermost
			// ring that yields goals, so the path ends on the tiles closest to the
			// target rather than whichever radius tile is cheapest for the player.
			// When collisionAwareBlockedTargets is on, walkable fallback goals are
			// limited to the target's open side, so the path cannot "reach the
			// target" from the wrong side of a wall. Transport destinations stay
			// goals in both modes.
			@Override
			public Set<Integer> fallbackTiles(int target)
			{
				return expandingRingGoals(map, transportDestination, start, target, radius);
			}
		};
	}

	/**
	 * How far out a rule looks for fallback tiles. The scan is bounded: the config allows huge
	 * distances and goals are resolved per pathfinding request.
	 */
	static int expansionRadius(int unreachableDistance)
	{
		return Math.min(unreachableDistance, MAX_GOAL_EXPANSION_RADIUS);
	}

	static boolean isBlocked(CollisionMap map, int packed)
	{
		return map.isBlocked(WorldPointUtil.unpackWorldX(packed), WorldPointUtil.unpackWorldY(packed),
			WorldPointUtil.unpackWorldPlane(packed));
	}

	// The tiles on Chebyshev ring r as flat (dx, dy) pairs, perimeter order.
	// Generating the perimeter directly keeps ring scans O(r) rather than
	// O(r^2) over the whole square.
	static int[] ringOffsets(int r)
	{
		final int[] offsets = new int[r * 16];
		int i = 0;
		for (int s = -r; s < r; s++)
		{
			offsets[i++] = s;
			offsets[i++] = -r;
			offsets[i++] = r;
			offsets[i++] = s;
			offsets[i++] = -s;
			offsets[i++] = r;
			offsets[i++] = -r;
			offsets[i++] = -s;
		}
		return offsets;
	}

	// Expanding Chebyshev rings around a blocked target: returns the innermost
	// ring that contains any walkable tile or transport destination. Used when
	// collisionAwareBlockedTargets is off, so connectivity is not considered.
	private static Set<Integer> expandingRingGoals(CollisionMap map, IntPredicate transportDestination,
		int start, int target, int radius)
	{
		final int x = WorldPointUtil.unpackWorldX(target);
		final int y = WorldPointUtil.unpackWorldY(target);
		final int z = WorldPointUtil.unpackWorldPlane(target);
		final Set<Integer> goals = new HashSet<>();
		for (int r = 1; r <= radius && goals.isEmpty(); r++)
		{
			final int[] ring = ringOffsets(r);
			// Walkable diagonal tiles on the interaction ring are held back:
			// the target cannot be interacted with from a diagonal tile, so
			// they count only when no cardinally adjacent tile is usable.
			final Set<Integer> diagonals = new HashSet<>();
			for (int i = 0; i < ring.length; i += 2)
			{
				final int nx = x + ring[i];
				final int ny = y + ring[i + 1];
				final int packed = WorldPointUtil.packWorldPoint(nx, ny, z);
				if (r == 1 && nx != x && ny != y && packed != start
					&& !map.isBlocked(nx, ny, z))
				{
					diagonals.add(packed);
					continue;
				}
				addRingGoal(map, transportDestination, start, goals, nx, ny, z);
			}
			if (r == 1 && goals.isEmpty())
			{
				goals.addAll(diagonals);
			}
		}
		return goals;
	}

	private static void addRingGoal(CollisionMap map, IntPredicate transportDestination, int start,
		Set<Integer> goals, int nx, int ny, int nz)
	{
		final int packed = WorldPointUtil.packWorldPoint(nx, ny, nz);
		if (packed == start)
		{
			return;
		}
		if (!map.isBlocked(nx, ny, nz) || transportDestination.test(packed))
		{
			goals.add(packed);
		}
	}

	// The boundary flag for the edge between two cardinally adjacent tiles
	// is stored once, on the lower tile -- mirroring the movement flags.
	private static boolean wallBetween(CollisionMap map, int ax, int ay, int bx, int by, int z)
	{
		if (bx != ax)
		{
			return map.wallE(Math.min(ax, bx), ay, z);
		}
		return map.wallN(ax, Math.min(ay, by), z);
	}

	// A cardinal neighbour shares exactly one edge with the target; a
	// diagonal neighbour counts as separated only when both flanking
	// cardinal routes to it cross a boundary edge.
	static boolean wallSeparated(CollisionMap map, int x, int y, int nx, int ny, int z)
	{
		final int dx = nx - x;
		final int dy = ny - y;
		if (dx == 0 || dy == 0)
		{
			return wallBetween(map, x, y, nx, ny, z);
		}
		return (wallBetween(map, x, y, x + dx, y, z) || wallBetween(map, x + dx, y, nx, ny, z))
			&& (wallBetween(map, x, y, x, y + dy, z) || wallBetween(map, x, y + dy, nx, ny, z));
	}
}
