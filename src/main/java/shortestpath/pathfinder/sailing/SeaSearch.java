package shortestpath.pathfinder.sailing;

import java.util.*;
import lombok.AllArgsConstructor;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.astar.AStarMinHeap;

/**
 * A* over the tiles a boat can be on, by its own moves: each holds one of its 16 headings for 1, 2 or 4 ticks, slowed
 * where the water isn't wide ({@link SailingMoves#withSlow}), with the hull swept along it ({@link BoatHull#canMove}).
 * Each tile is settled once and the boat turns freely between moves, a turn costing a
 * thousandth of a tick so that of equally quick ways the one with the fewest turns wins. It aims at the goal by the
 * ticks a straight line takes in open water, which is exact there, so the search stays close to the way it finds.
 */
final class SeaSearch
{
	private static final int PER_TICK = 1000;
	// The most tiles a search may settle before it gives up
	private static final int MAX_TILES = 400_000;
	// The most tiles between points drawn along a line
	private static final int MAX_RUN = 12;

	/** A way found: the tiles to draw it by, where it starts, turns, every few tiles along a line and ends; and its ticks. */
	@AllArgsConstructor
	static final class Path
	{
		final int[] tiles;
		final int ticks;
	}

	private SeaSearch()
	{
	}

	/** The quickest way for {@code vessel} from any of {@code from} to any of {@code to}; null if it can't sail there. */
	static Path sail(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] from, int[] to)
	{
		return sail(map, flags, vessel, from, to, Integer.MAX_VALUE);
	}

	/** As {@link #sail(CollisionMap, SeaFlags, SailingVessel, int[], int[])}, in at most {@code most} ticks. */
	static Path sail(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] from, int[] to, int most)
	{
		if (from.length == 0 || to.length == 0) return null;
		int[] goal = to.clone();
		Arrays.sort(goal);
		int least = leastTicks(flags, vessel, from, to);
		if (least == Integer.MAX_VALUE) return null;
		// A long way is aimed round land by the sea's cells, or the search fills every gulf facing the goal first
		SeaCells cells = straightTicks(vessel, from, to) > CELLS_FROM ? SeaCells.of(flags, vessel) : null;
		return new Search(map, flags, vessel, box(to), cells, cells == null ? null : cells.toward(to)).run(from, goal,
			(int) Math.min((long) most * PER_TICK, Integer.MAX_VALUE));
	}

	/**
	 * The fewest ticks {@code vessel} could take from any of {@code from} to any of {@code to}: in a line in open water,
	 * or round land as the sea's cells show; {@link Integer#MAX_VALUE} if it can't get there at all.
	 */
	static int leastTicks(SeaFlags flags, SailingVessel vessel, int[] from, int[] to)
	{
		SeaCells cells = SeaCells.of(flags, vessel);
		int[] dist = cells.toward(to);
		int least = Integer.MAX_VALUE;
		// Less two cells' diagonals, as the tiles can be anywhere in their cells
		for (int tile : from)
			least = Math.min(least, cells.ticks(dist, tile, vessel.moves().ticksPerTile(), SeaCells.OCTILE, 2 * SeaCells.CELL * 1.415));
		return least == Integer.MAX_VALUE ? least : Math.max(straightTicks(vessel, from, to), least / PER_TICK);
	}

	// The fewest ticks in a line in open water from any of from to any of to
	private static int straightTicks(SailingVessel vessel, int[] from, int[] to)
	{
		int[] box = box(to);
		int least = Integer.MAX_VALUE;
		for (int tile : from) least = Math.min(least, openWater(vessel.moves(), box, tile));
		return least / PER_TICK;
	}

	// How much the search trusts its estimate over the cost so far, in the order it tries tiles: above 1 it presses on
	// toward the goal rather than ruling out every tile that could be on a quicker way, and may find a way up to that
	// much longer than the quickest. Only the order: a way that couldn't beat the best route is still cut off unweighted
	private static final double WEIGHT = 1.05;

	// How many ticks in a straight line a way must be for the search to aim by the sea's cells
	private static final int CELLS_FROM = 40;

	// The box around tiles: its left, bottom, right and top
	private static int[] box(int[] tiles)
	{
		int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		for (int tile : tiles)
		{
			box[0] = Math.min(box[0], WorldPointUtil.unpackWorldX(tile));
			box[1] = Math.min(box[1], WorldPointUtil.unpackWorldY(tile));
			box[2] = Math.max(box[2], WorldPointUtil.unpackWorldX(tile));
			box[3] = Math.max(box[3], WorldPointUtil.unpackWorldY(tile));
		}
		return box;
	}

	// The ticks in open water from tile to the nearest corner or side of box, in thousandths. The boat's moves are the
	// same mirrored, so no other tile in the box is quicker to reach
	private static int openWater(SailingMoves moves, int[] box, int tile)
	{
		int x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile);
		int dx = Math.max(0, Math.max(box[0] - x, x - box[2])), dy = Math.max(0, Math.max(box[1] - y, y - box[3]));
		return (int) (moves.openWaterTicks(dx, dy) * PER_TICK);
	}

	private static final class Search
	{
		private final CollisionMap map;
		private final SeaFlags flags;
		private final SailingVessel vessel;
		private final SailingMoves moves;
		private final int fullMoves;
		private final BoatHull hull;
		private final int[] box;
		// The sea's cells and their distances to the goal, to aim by; null to aim by a straight line alone
		private final SeaCells cells;
		private final int[] toGoal;
		private final double perTile;
		// Each tile's least cost so far, and the move that reached it at that cost (-1 for a start)
		private final TileInts cost, via;

		Search(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] box, SeaCells cells, int[] toGoal)
		{
			this.cells = cells;
			this.toGoal = toGoal;
			this.perTile = vessel.moves().ticksPerTile();
			this.map = map;
			this.flags = flags;
			this.vessel = vessel;
			this.moves = vessel.moves().withSlow();
			this.fullMoves = vessel.moves().size();
			this.hull = BoatHull.of(vessel);
			this.box = box;
			cost = new TileInts(map.regionExtent(), Integer.MAX_VALUE, 0);
			via = new TileInts(map.regionExtent(), -1, -1);
		}

		int estimate(int tile)
		{
			int open = openWater(moves, box, tile);
			if (cells == null) return open;
			// Aimed close to the cells' distance, a cell's width under, so it heads round land; out of their reach, never
			int aim = cells.ticks(toGoal, tile, perTile, 1, SeaCells.CELL);
			return aim == Integer.MAX_VALUE ? Integer.MAX_VALUE / 2 : Math.max(open, aim);
		}

		Path run(int[] from, int[] goal, int maxCost)
		{
			AStarMinHeap open = new AStarMinHeap(1024);
			for (int tile : from)
			{
				if (cost.get(tile) == 0) continue;
				cost.set(tile, 0);
				open.push((int) (estimate(tile) * WEIGHT), 0, tile);
			}
			int settled = 0;
			while (open.poll())
			{
				int tile = open.state(), costSoFar = open.cost();
				if (costSoFar != cost.get(tile)) continue;
				if (Arrays.binarySearch(goal, tile) >= 0) return path(tile);
				if (++settled > MAX_TILES) return null;
				int x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile);
				int arrived = via.get(tile), facing = arrived < 0 ? -1 : moves.heading(arrived);
				// In wide water the boat never needs to slow
				int tried = flags.wide(vessel.kind(), x, y) ? fullMoves : moves.size();
				for (int m = 0; m < tried; m++)
				{
					int dx = moves.dx(m), dy = moves.dy(m), heading = moves.heading(m);
					if (!flags.water(vessel, x + dx, y + dy)) continue;
					int next = WorldPointUtil.packWorldPoint(x + dx, y + dy, 0);
					int nextCost = costSoFar + moves.ticks(m) * PER_TICK + (facing >= 0 && heading != facing ? 1 : 0);
					if (nextCost >= cost.get(next)) continue;
					int toGo = estimate(next);
					if (nextCost + toGo > maxCost) continue;
					if (!flags.wideAlong(vessel.kind(), x, y, dx, dy) && !hull.canMove(map, x, y, 0, heading, dx, dy)) continue;
					cost.set(next, nextCost);
					via.set(next, m);
					open.push(nextCost + (int) (toGo * WEIGHT), nextCost, next);
				}
			}
			return null;
		}

		// The way to tile, followed back by the moves that reached each tile. A tile is kept where the move changes (a
		// slowed move on the same heading goes a slightly different way), and every few tiles along a line
		private Path path(int tile)
		{
			List<Integer> back = new ArrayList<>();
			int ticks = 0;
			for (int at = tile, after = -1; ; )
			{
				int m = via.get(at);
				if (m < 0 || m != after || Tiles.distance(at, back.get(back.size() - 1)) >= MAX_RUN) back.add(at);
				if (m < 0) break;
				ticks += moves.ticks(m);
				after = m;
				at = WorldPointUtil.packWorldPoint(WorldPointUtil.unpackWorldX(at) - moves.dx(m), WorldPointUtil.unpackWorldY(at) - moves.dy(m), 0);
			}
			Collections.reverse(back);
			return new Path(back.stream().mapToInt(Integer::intValue).toArray(), ticks);
		}
	}
}
