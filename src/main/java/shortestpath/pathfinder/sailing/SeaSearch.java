package shortestpath.pathfinder.sailing;

import java.util.*;
import lombok.AllArgsConstructor;
import net.runelite.api.Constants;
import shortestpath.*;
import shortestpath.pathfinder.*;
import shortestpath.pathfinder.astar.*;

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

	private final SeaFlags flags;
	private final SailingVessel vessel;
	private final SailingMoves moves;
	// The tiles to sail to, in order, and the box around them: its left, bottom, right and top
	private final int[] goal;
	private final int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
	// The sea's cells and their distances to the goal, to price a way and aim it by
	private final SeaCells cells;
	private final int[] toGoal;
	private final SplitFlagMap.RegionExtent extent;

	/** Ways for {@code vessel} to any of {@code to}. */
	SeaSearch(SeaFlags flags, SailingVessel vessel, int[] to)
	{
		this.flags = flags;
		this.vessel = vessel;
		moves = vessel.moves().withSlow();
		goal = to.clone();
		Arrays.sort(goal);
		for (int tile : to)
		{
			box[0] = Math.min(box[0], WorldPointUtil.unpackWorldX(tile));
			box[1] = Math.min(box[1], WorldPointUtil.unpackWorldY(tile));
			box[2] = Math.max(box[2], WorldPointUtil.unpackWorldX(tile));
			box[3] = Math.max(box[3], WorldPointUtil.unpackWorldY(tile));
		}
		cells = SeaCells.of(flags, vessel);
		toGoal = cells.toward(to);
		extent = flags.map.regionExtent();
	}

	/**
	 * The fewest ticks the way from any of {@code from} could take: in a line in open water, or round land as the sea's
	 * cells show; {@link Integer#MAX_VALUE} if the boat can't get there at all.
	 */
	int leastTicks(int[] from)
	{
		int least = Integer.MAX_VALUE;
		// Worked out from every move, so once for all the tiles
		double perTile = moves.ticksPerTile();
		// Less two cells' diagonals, as the tiles can be anywhere in their cells
		for (int tile : from)
			least = Math.min(least, cells.ticks(toGoal, tile, perTile, SeaCells.OCTILE, 2 * SeaCells.CELL * 1.415));
		return least == Integer.MAX_VALUE ? least : Math.max(straightTicks(from), least / PER_TICK);
	}

	// The fewest ticks in a line in open water from any of from
	private int straightTicks(int[] from)
	{
		int least = Integer.MAX_VALUE;
		for (int tile : from) least = Math.min(least, openWater(tile));
		return least / PER_TICK;
	}

	// How much the search trusts its estimate over the cost so far, in the order it tries tiles: above 1 it presses on
	// toward the goal rather than ruling out every tile that could be on a quicker way, and may find a way up to that
	// much longer than the quickest. Only the order: a way that couldn't beat the best route is still cut off unweighted
	private static final double WEIGHT = 1.05;

	// How many ticks in a straight line a way must be for the search to aim by the sea's cells
	private static final int CELLS_FROM = 40;

	// The ticks in open water from tile to the nearest corner or side of the box, in thousandths. The boat's moves are
	// the same mirrored, so no other tile in the box is quicker to reach
	private int openWater(int tile)
	{
		int x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile);
		int dx = Math.max(0, Math.max(box[0] - x, x - box[2])), dy = Math.max(0, Math.max(box[1] - y, y - box[3]));
		return (int) (moves.openWaterTicks(dx, dy) * PER_TICK);
	}

	private int index(int tile)
	{
		return extent.tileIndex(WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile));
	}

	private int estimate(int tile, boolean aimed, double perTile)
	{
		int open = openWater(tile);
		if (!aimed) return open;
		// Aimed close to the cells' distance, a cell's width under, so it heads round land; out of their reach, never
		int aim = cells.ticks(toGoal, tile, perTile, 1, SeaCells.CELL);
		return aim == Integer.MAX_VALUE ? Integer.MAX_VALUE / 2 : Math.max(open, aim);
	}

	/** The quickest way from any of {@code from}, in at most {@code most} ticks; null if the boat can't sail there. */
	Path sail(int[] from, int most)
	{
		if (leastTicks(from) == Integer.MAX_VALUE) return null;
		long maxCost = (long) most * PER_TICK;
		// A long way is aimed round land by the sea's cells, or the search fills every gulf facing the goal first
		boolean aimed = straightTicks(from) > CELLS_FROM;
		double perTile = moves.ticksPerTile();
		int fullMoves = vessel.moves().size(), settled = 0;
		BoatHull hull = new BoatHull(vessel);
		// Each tile's least cost so far, and the move that reached it at that cost (-1 for a start)
		int tiles = extent.count() * Constants.REGION_SIZE * Constants.REGION_SIZE;
		PagedSearchArray cost = new PagedSearchArray(tiles, Integer.MAX_VALUE), via = new PagedSearchArray(tiles, -1);
		AStarMinHeap open = new AStarMinHeap(1024);
		for (int tile : from)
		{
			cost.set(index(tile), 0);
			open.push((int) (estimate(tile, aimed, perTile) * WEIGHT), 0, tile);
		}
		while (open.poll())
		{
			int tile = open.state(), costSoFar = open.cost();
			if (costSoFar != cost.get(index(tile))) continue;
			if (Arrays.binarySearch(goal, tile) >= 0) return path(tile, via);
			if (++settled > MAX_TILES) return null;
			int x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile);
			int arrived = via.get(index(tile)), facing = arrived < 0 ? -1 : moves.heading(arrived);
			// In wide water the boat never needs to slow
			int tried = flags.wide(vessel.kind(), x, y) ? fullMoves : moves.size();
			for (int m = 0; m < tried; m++)
			{
				int dx = moves.dx(m), dy = moves.dy(m), heading = moves.heading(m);
				if (!flags.water(vessel, x + dx, y + dy)) continue;
				int next = WorldPointUtil.packWorldPoint(x + dx, y + dy, 0), node = index(next);
				int nextCost = costSoFar + moves.ticks(m) * PER_TICK + (facing >= 0 && heading != facing ? 1 : 0);
				if (nextCost >= cost.get(node)) continue;
				int toGo = estimate(next, aimed, perTile);
				if (nextCost + toGo > maxCost) continue;
				if (!flags.wideAlong(vessel.kind(), x, y, dx, dy) && !hull.canMove(flags.map, x, y, 0, heading, dx, dy)) continue;
				cost.set(node, nextCost);
				via.set(node, m);
				open.push(nextCost + (int) (toGo * WEIGHT), nextCost, next);
			}
		}
		return null;
	}

	// The way to tile, followed back by the moves that reached each tile. A tile is kept where the move changes (a
	// slowed move on the same heading goes a slightly different way), and every few tiles along a line
	private Path path(int tile, PagedSearchArray via)
	{
		Deque<Integer> back = new ArrayDeque<>();
		int ticks = 0;
		for (int at = tile, after = -1; ; )
		{
			int m = via.get(index(at));
			if (m < 0 || m != after || Tiles.distance(at, back.peek()) >= MAX_RUN) back.push(at);
			if (m < 0) return new Path(back.stream().mapToInt(Integer::intValue).toArray(), ticks);
			ticks += moves.ticks(m);
			after = m;
			at = WorldPointUtil.dxdy(at, -moves.dx(m), -moves.dy(m));
		}
	}
}
