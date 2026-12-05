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
	private static final int ENCLOSURE_DEPTH = 3;
	// How far out from a blocked target to score walkable candidates. Tiles
	// in the innermost ring holding a sufficiently enclosed candidate become
	// goals, so this bounds the enclosure scan; deeper rings only contribute
	// transport destinations.
	private static final int ENCLOSURE_SCAN_RADIUS = 4;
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
		final boolean collisionAware = config.isCollisionAwareBlockedTargets();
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
				return collisionAware
					? expandingConnectedGoals(map, transportDestination, start, target, radius)
					: expandingRingGoals(map, transportDestination, start, target, radius);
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

	// A blocked tile's movement flags report every direction blocked, so the
	// target's own edges cannot tell apart a wall and the object's footprint
	// -- but the boundary flags still record which edges carry a wall or
	// door, and neighbours behind one are kept back while open neighbours
	// remain. When every walkable neighbour is behind a boundary edge the
	// target is itself the wall or rock face, and the tiles touching it are
	// the only ones it can be interacted with from. Where several sides
	// remain, tiles on the target's side of a wall (its room or corridor)
	// reach fewer tiles in a few steps than tiles on open ground: the most
	// enclosed candidate of the innermost ring anchors the side, and flooding
	// from it stays inside the same wall-bounded component. Scanning deeper
	// rings matters only for targets hemmed in by other objects, where every
	// adjacent tile lies outside the room and only ring 2+ tiles sit inside
	// it. Transport destinations ignore walls entirely; they are scanned per
	// Chebyshev ring and count as equally near goals.
	private static Set<Integer> expandingConnectedGoals(CollisionMap map, IntPredicate transportDestination,
		int start, int target, int radius)
	{
		final int x = WorldPointUtil.unpackWorldX(target);
		final int y = WorldPointUtil.unpackWorldY(target);
		final int z = WorldPointUtil.unpackWorldPlane(target);
		final int scan = Math.min(radius, ENCLOSURE_SCAN_RADIUS);
		// Walkable candidates in the innermost non-empty ring: {packed, reach}.
		final ArrayList<int[]> candidates = new ArrayList<>();
		// Adjacent tiles behind a boundary edge -- a wall or door rather than
		// the object's own footprint -- may sit on the wrong side of the
		// target, so they never anchor the side the search expands on. They
		// remain eligible as goals: when one shares the anchor's side after
		// all, the boundary is the target's own face -- a wall or rock that
		// can only be interacted with from the tiles touching it.
		final Set<Integer> boundaryFaces = new HashSet<>();
		// The candidate marking the target's side is the most enclosed one
		// of the nearest ring with any candidate at all.
		int anchor = -1;
		int anchorRing = 0;
		int anchorReach = Integer.MAX_VALUE;
		for (int d = 1; d <= scan && anchorRing == 0; d++)
		{
			final int[] ring = ringOffsets(d);
			for (int i = 0; i < ring.length; i += 2)
			{
				final int nx = x + ring[i];
				final int ny = y + ring[i + 1];
				final int packed = WorldPointUtil.packWorldPoint(nx, ny, z);
				// The player's own tile is never a useful goal: ending on
				// the first dequeued node yields an invisible path.
				if (packed == start || map.isBlocked(nx, ny, z))
				{
					continue;
				}
				if (d == 1 && wallSeparated(map, x, y, nx, ny, z))
				{
					boundaryFaces.add(packed);
					continue;
				}
				final int reach = localReach(map, packed);
				candidates.add(new int[] {packed, reach});
				if (reach < anchorReach)
				{
					anchorReach = reach;
					anchor = packed;
				}
			}
			if (!candidates.isEmpty())
			{
				anchorRing = d;
			}
		}
		// Tiles that share the anchor's side of the target's walls. The
		// flood is bounded by the anchor's own ring and does not cross
		// boundary edges. A wall end inside the box is still walked around
		// -- such tiles are legitimately connected, just not usable goals
		// when an adjacent face qualifies first.
		final Set<Integer> sameSide = new HashSet<>();
		if (anchor != -1)
		{
			final ArrayDeque<Integer> queue = new ArrayDeque<>();
			sameSide.add(anchor);
			queue.add(anchor);
			while (!queue.isEmpty())
			{
				final int from = queue.poll();
				final int fx = WorldPointUtil.unpackWorldX(from);
				final int fy = WorldPointUtil.unpackWorldY(from);
				for (int step : map.ordinaryWalkingNeighbors(from))
				{
					final int sx = WorldPointUtil.unpackWorldX(step);
					final int sy = WorldPointUtil.unpackWorldY(step);
					if (Math.max(Math.abs(sx - x), Math.abs(sy - y)) <= anchorRing
						&& !wallSeparated(map, fx, fy, sx, sy, z) && sameSide.add(step))
					{
						queue.add(step);
					}
				}
			}
		}
		final Set<Integer> goals = new HashSet<>();
		// Adjacent tiles that share the anchor's side are the nearest usable
		// goals. Cardinal faces are kept apart from diagonals: nothing can be
		// interacted with from a diagonal tile, so a diagonal only counts when
		// no cardinally adjacent tile is usable at all.
		final Set<Integer> diagonals = new HashSet<>();
		for (int d = 1; d <= radius && goals.isEmpty(); d++)
		{
			if (d == 1)
			{
				for (int face : boundaryFaces)
				{
					if (sameSide.contains(face))
					{
						(isCardinalFace(face, x, y) ? goals : diagonals).add(face);
					}
				}
				if (anchorRing == 1)
				{
					for (int[] candidate : candidates)
					{
						if (sameSide.contains(candidate[0]))
						{
							(isCardinalFace(candidate[0], x, y) ? goals : diagonals)
								.add(candidate[0]);
						}
					}
				}
				if (goals.isEmpty())
				{
					goals.addAll(diagonals);
				}
			}
			else if (d == anchorRing)
			{
				for (int[] candidate : candidates)
				{
					if (sameSide.contains(candidate[0]))
					{
						goals.add(candidate[0]);
					}
				}
			}
			addTransportRingGoals(transportDestination, start, goals, x, y, z, d);
		}
		return goals;
	}

	// Cardinally adjacent to the target: the only direction an object on the
	// target tile can be interacted with from.
	private static boolean isCardinalFace(int packed, int x, int y)
	{
		return WorldPointUtil.unpackWorldX(packed) == x
			|| WorldPointUtil.unpackWorldY(packed) == y;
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

	// Counts the distinct tiles reachable from packedPoint within
	// ENCLOSURE_DEPTH ordinary walking steps -- a proxy for how enclosed the
	// tile is. Open ground scores near the geometric maximum; rooms and
	// corridors score lower because walls bound the flood.
	private static int localReach(CollisionMap map, int packedPoint)
	{
		// Each queued entry is the packed tile shifted by its remaining flood
		// depth, so one queue replaces per-depth draining.
		final Set<Integer> seen = new HashSet<>();
		final ArrayDeque<Long> queue = new ArrayDeque<>();
		seen.add(packedPoint);
		queue.add((long) packedPoint << 8 | ENCLOSURE_DEPTH);
		while (!queue.isEmpty())
		{
			final long entry = queue.poll();
			final int depth = (int) (entry & 0xff);
			if (depth == 0)
			{
				continue;
			}
			for (int neighbour : map.ordinaryWalkingNeighbors((int) (entry >> 8)))
			{
				if (seen.add(neighbour))
				{
					queue.add((long) neighbour << 8 | depth - 1);
				}
			}
		}
		return seen.size();
	}

	private static void addTransportRingGoals(IntPredicate transportDestination, int start,
		Set<Integer> goals, int x, int y, int z, int r)
	{
		final int[] ring = ringOffsets(r);
		for (int i = 0; i < ring.length; i += 2)
		{
			final int packed = WorldPointUtil.packWorldPoint(x + ring[i], y + ring[i + 1], z);
			if (packed != start && transportDestination.test(packed))
			{
				goals.add(packed);
			}
		}
	}
}
