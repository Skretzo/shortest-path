package shortestpath.pathfinder.sailing;

import java.util.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.SplitFlagMap;
import shortestpath.pathfinder.astar.AStarMinHeap;

/**
 * The sea in cells {@value #CELL} tiles a side, for one kind of boat and set of parts: two touching cells are joined
 * where the boat can step from water in one to water in the next, its hull clear facing the step or the reverse, as the
 * sea flags were made. A Dijkstra over the cells from a goal ({@link #toward})
 * shows, for every tile, whether the boat can get there at all and about how long the way round land takes
 * ({@link #ticks}): a trip's price before it is sailed, and the sea search's aim.
 */
final class SeaCells
{
	static final int CELL = 8;
	// Directions between touching cells or tiles are numbered dx + 1 + 3 * (dy + 1), so the opposite of d is 8 - d and the
	// diagonals are even. 5 to 8 cover each pair of touching tiles once: the boat's heading along each, east, north-west,
	// north and north-east
	private static final int[] HEADING = {12, 6, 8, 10};
	/** Cells' steps run up to this much longer than a straight line, so a price is cut by it to stay a lower bound. */
	static final double OCTILE = 1.0824;
	private static final int FAR = Integer.MAX_VALUE;

	private final SplitFlagMap.RegionExtent grid;
	// Per cell, a bit per direction it is joined to the next cell that way
	private final short[] joins;
	// Recent goals' distances, as a target is priced from every mooring and sailed to between docking trips
	private final Map<List<Integer>, int[]> recent = new LinkedHashMap<>(16, 0.75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<List<Integer>, int[]> eldest)
		{
			return size() > 8;
		}
	};

	private SeaCells(SeaFlags flags, SailingVessel vessel)
	{
		int[] bases = flags.seaRegions.column(1, 0);
		IntSummaryStatistics xs = Arrays.stream(bases).map(WorldPointUtil::unpackWorldX).summaryStatistics();
		IntSummaryStatistics ys = Arrays.stream(bases).map(WorldPointUtil::unpackWorldY).summaryStatistics();
		grid = new SplitFlagMap.RegionExtent(xs.getMin() / CELL, ys.getMin() / CELL, (xs.getMax() + 63) / CELL,
			(ys.getMax() + 63) / CELL);
		joins = new short[grid.count()];
		BoatHull hull = new BoatHull(vessel);
		// Only the regions with sea, as the box round them spans the sea above ground and Wyrmscraig Cavern's pool below
		for (int base : bases)
		{
			for (int i = 0; i < 64 * 64; i++)
			{
				int x = WorldPointUtil.unpackWorldX(base) + i % 64, y = WorldPointUtil.unpackWorldY(base) + i / 64;
				if (!flags.water(vessel, x, y)) continue;
				for (int d = 5; d < 9; d++)
				{
					int dx = d % 3 - 1, dy = d / 3 - 1, heading = HEADING[d - 5];
					int a = cell(x, y), b = cell(x + dx, y + dy);
					if (a == b || b < 0 || !flags.water(vessel, x + dx, y + dy)) continue;
					if (!flags.wideAlong(vessel.kind(), x, y, dx, dy)
						&& !hull.canMove(flags.map, x, y, 0, heading, dx, dy)
						&& !hull.canMove(flags.map, x, y, 0, (heading + 8) % 16, dx, dy)) continue;
					int dir = (x + dx) / CELL - x / CELL + 1 + 3 * ((y + dy) / CELL - y / CELL + 1);
					joins[a] |= 1 << dir;
					joins[b] |= 1 << 8 - dir;
				}
			}
		}
	}

	/** The cells for {@code vessel}'s kind and parts, built on first ask. */
	static synchronized SeaCells of(SeaFlags flags, SailingVessel vessel)
	{
		return flags.cells.computeIfAbsent(List.of(vessel.kind(), vessel.areas()), key -> new SeaCells(flags, vessel));
	}

	/** Each cell's distance to the nearest of {@code goal}'s, in tenths of a cell; {@link Integer#MAX_VALUE} out of reach. */
	synchronized int[] toward(int[] goal)
	{
		List<Integer> key = Arrays.stream(goal).sorted().boxed().collect(java.util.stream.Collectors.toList());
		int[] dist = recent.get(key);
		if (dist != null) return dist;
		dist = new int[joins.length];
		Arrays.fill(dist, FAR);
		AStarMinHeap open = new AStarMinHeap(1024);
		for (int tile : goal)
		{
			int c = cell(WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile));
			if (c < 0 || dist[c] == 0) continue;
			dist[c] = 0;
			open.push(0, 0, c);
		}
		while (open.poll())
		{
			int c = open.state(), d = open.cost();
			if (d != dist[c]) continue;
			for (int dir = 0; dir < 9; dir++)
			{
				if ((joins[c] & 1 << dir) == 0) continue;
				// A step in tenths of a cell
				int n = c + dir % 3 - 1 + (dir / 3 - 1) * (grid.getWidth() + 1), nd = d + (dir % 2 == 0 ? 14 : 10);
				if (nd >= dist[n]) continue;
				dist[n] = nd;
				open.push(nd, nd, n);
			}
		}
		recent.put(key, dist);
		return dist;
	}

	/**
	 * The ticks, in thousandths, from {@code tile} to the goal of {@code dist} by the cells, for a boat taking
	 * {@code perTile} ticks a tile at its quickest, each cell's distance cut by {@code cut} and less {@code slack} tiles
	 * for where in its cell a tile is; {@link Integer#MAX_VALUE} if the boat can't get there, 0 off the cells.
	 */
	int ticks(int[] dist, int tile, double perTile, double cut, double slack)
	{
		int c = cell(WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile));
		if (c < 0) return 0;
		if (dist[c] == FAR) return FAR;
		return (int) (Math.max(0, dist[c] / 10.0 * CELL / cut - slack) * perTile * 1000);
	}

	private int cell(int x, int y)
	{
		return grid.index(x / CELL, y / CELL);
	}
}
