package shortestpath.pathfinder.sailing;

import java.util.*;
import shortestpath.WorldPointUtil;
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
	// The 8 directions between cells, the first 4 covering each pair of touching tiles once, and each step in tenths of a
	// cell
	private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1}, DY = {0, 1, 1, 1, 0, -1, -1, -1};
	private static final int[] STEP = {10, 14, 10, 14, 10, 14, 10, 14};
	// The boat's heading along each of the first 4 directions: east, north-east, north and north-west
	private static final int[] HEADING = {12, 10, 8, 6};
	/** Cells' steps run up to this much longer than a straight line, so a price is cut by it to stay a lower bound. */
	static final double OCTILE = 1.0824;
	private static final int FAR = Integer.MAX_VALUE;
	// Built once per kind and set of parts
	private static final Map<List<Object>, SeaCells> BUILT = new HashMap<>();

	private final SeaFlags flags;
	private final int x0, y0, width, height;
	// Per cell, a bit per direction it is joined to the next cell that way
	private final byte[] joins;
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
		this.flags = flags;
		int[] box = flags.seaBox();
		x0 = box[0] / CELL;
		y0 = box[1] / CELL;
		width = box[2] / CELL - x0 + 1;
		height = box[3] / CELL - y0 + 1;
		joins = new byte[width * height];
		BoatHull hull = BoatHull.of(vessel);
		// Only the regions with sea, as the box round them spans the sea above ground and Wyrmscraig Cavern's pool below
		for (int[] base : flags.seaRegions())
		for (int x = base[0]; x < base[0] + 64; x++)
		{
			for (int y = base[1]; y < base[1] + 64; y++)
			{
				if (!flags.water(vessel, x, y)) continue;
				for (int d = 0; d < 4; d++)
				{
					int a = cell(x, y), b = cell(x + DX[d], y + DY[d]);
					if (a == b || b < 0 || !flags.water(vessel, x + DX[d], y + DY[d])) continue;
					if (!flags.wideAlong(vessel.kind(), x, y, DX[d], DY[d])
						&& !hull.canMove(flags.map, x, y, 0, HEADING[d], DX[d], DY[d])
						&& !hull.canMove(flags.map, x, y, 0, (HEADING[d] + 8) % 16, DX[d], DY[d])) continue;
					int dir = direction(b % width - a % width, b / width - a / width);
					joins[a] |= (byte) (1 << dir);
					joins[b] |= (byte) (1 << (dir + 4) % 8);
				}
			}
		}
	}

	/** The cells for {@code vessel}'s kind and parts, built on first ask. */
	static synchronized SeaCells of(SeaFlags flags, SailingVessel vessel)
	{
		List<Object> key = List.of(vessel.kind(), vessel.areas());
		SeaCells cells = BUILT.get(key);
		if (cells == null || cells.flags != flags) BUILT.put(key, cells = new SeaCells(flags, vessel));
		return cells;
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
			for (int dir = 0; dir < 8; dir++)
			{
				int n = c + DX[dir] + DY[dir] * width, nd = d + STEP[dir];
				if ((joins[c] & 1 << dir) == 0 || nd >= dist[n]) continue;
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
		int cx = x / CELL - x0, cy = y / CELL - y0;
		return cx < 0 || cy < 0 || cx >= width || cy >= height ? -1 : cx + cy * width;
	}

	private static int direction(int dx, int dy)
	{
		for (int d = 0; ; d++) if (DX[d] == dx && DY[d] == dy) return d;
	}
}
