package shortestpath.pathfinder;

import java.util.*;
import java.util.function.IntPredicate;

import shortestpath.WorldPointUtil;

/** The legacy engine's collision-aware fallback rule; the A* backend uses {@link ReachableGoalRule} instead. */
final class ConnectedGoalRule implements GoalRule
{
	private static final int ENCLOSURE_DEPTH = 3;
	private static final int ENCLOSURE_SCAN_RADIUS = 4;

	private final CollisionMap map;
	private final IntPredicate transportDestination;
	private final int start;
	private final int radius;

	private ConnectedGoalRule(PathfinderConfig config, int start)
	{
		this.map = config.getMap();
		this.transportDestination = config::isTransportDestination;
		this.start = start;
		this.radius = TargetGoals.expansionRadius(config.getUnreachableTargetDistance());
	}

	static GoalRule of(PathfinderConfig config, int start)
	{
		return config.isCollisionAwareBlockedTargets() ? new ConnectedGoalRule(config, start)
			: TargetGoals.collisionRule(config, start);
	}

	@Override
	public boolean endsOnItself(int target)
	{
		return !map.isBlocked(WorldPointUtil.unpackWorldX(target), WorldPointUtil.unpackWorldY(target),
			WorldPointUtil.unpackWorldPlane(target));
	}

	@Override
	public Set<Integer> fallbackTiles(int target)
	{
		return expandingConnectedGoals(map, transportDestination, start, target, radius);
	}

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
			final int[] ring = TargetGoals.ringOffsets(d);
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
				if (d == 1 && TargetGoals.wallSeparated(map, x, y, nx, ny, z))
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
						&& !TargetGoals.wallSeparated(map, fx, fy, sx, sy, z) && sameSide.add(step))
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

	private static boolean isCardinalFace(int packed, int x, int y)
	{
		return WorldPointUtil.unpackWorldX(packed) == x
			|| WorldPointUtil.unpackWorldY(packed) == y;
	}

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
		final int[] ring = TargetGoals.ringOffsets(r);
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
