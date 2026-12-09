package shortestpath.pathfinder.sailing;

import java.util.*;
import java.util.function.BooleanSupplier;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.astar.AStarMinHeap;

/**
 * A* over a boat's tile and heading, using only moves the boat can make. A move holds one of 16 headings for 1, 2 or
 * 4 ticks, at full speed or slowed ({@link SailingMoves#withSlow}), and a move of k ticks turns at most k headings.
 * The hull is swept along every move ({@link BoatHull#canMove}) unless the move stays on tiles that are wide for the
 * boat ({@link SeaFlags#wideAlong}), so every path found can be sailed.
 * <p>
 * A path's cost has two parts: its ticks, and its turning, where a move that turns n headings adds n². The search
 * minimises ticks plus turning at {@link #TURNING_PER_TICK} units a tick, so it prefers a gentle curve to a sharp
 * corner, and reports the ticks alone. Its estimate of the ticks left is weighted by {@link #WEIGHT}.
 */
final class SteeredSearch
{
	static final int NO_ROUTE = Integer.MAX_VALUE;
	/** An estimate's units: thousandths of a tick. */
	static final int PER_TICK = 1000;
	/** Turning units worth one tick: turning one heading costs a quarter tick, four headings in one move four ticks. */
	static final int TURNING_PER_TICK = 4;
	/** The estimate's weight. Just above 1, it cuts the search about fivefold for a few more single-heading turns. */
	static final double WEIGHT = 1.02;
	private static final int HEADINGS = 16;

	/** Where a path may end. */
	interface Goal
	{
		boolean reached(int tile, int heading);
	}

	/** Thousandths of a tick from a tile to the goal, never more than it takes; {@link #NO_ROUTE} if there is no path. */
	interface Estimate
	{
		int at(int tile);
	}

	/** A path: the boat's tile at the start and after each move, its heading there, and the ticks taken. */
	static final class Path
	{
		final int[] tiles, headings;
		final int ticks;

		Path(int[] tiles, int[] headings, int ticks)
		{
			this.tiles = tiles;
			this.headings = headings;
			this.ticks = ticks;
		}
	}

	private final CollisionMap map;
	private final SeaFlags flags;
	private final SailingVessel vessel;
	private final SailingMoves moves;
	// The number of full-speed moves, which come before the slowed ones
	private final int fullMoves;
	private final BoatHull hull;
	private final SeaGate gate;
	// The estimate's thousandths of a tick to cost units, times 256
	private final long estimateScale;
	// Tiles are numbered as the search reaches them; states are tile number * HEADINGS + heading
	private TileInts index;
	private int[] tileOf = new int[256], estimate = new int[256];
	private int[] cost = new int[256 * HEADINGS], ticks = new int[256 * HEADINGS], parent = new int[256 * HEADINGS];
	private int tiles;
	private boolean capped;

	SteeredSearch(CollisionMap map, SeaFlags flags, SailingVessel vessel, SeaGate gate)
	{
		this(map, flags, vessel, gate, WEIGHT);
	}

	SteeredSearch(CollisionMap map, SeaFlags flags, SailingVessel vessel, SeaGate gate, double weight)
	{
		this.map = map;
		this.flags = flags;
		this.vessel = vessel;
		this.moves = vessel.moves().withSlow();
		this.fullMoves = vessel.moves().size();
		this.hull = BoatHull.of(vessel);
		this.gate = gate;
		this.estimateScale = Math.round(TURNING_PER_TICK * weight * 256);
	}

	/**
	 * The cheapest path from any of {@code from}, facing {@code heading} (-1 for any), to {@code goal} in at most
	 * {@code maxTicks}; null if there is none, or if the search numbers more than {@code maxTiles} tiles.
	 */
	Path sail(int[] from, int heading, Estimate toGo, Goal goal, int maxTicks, int maxTiles, BooleanSupplier cancelled)
	{
		int[] headings = new int[from.length];
		Arrays.fill(headings, heading);
		return sail(from, headings, new int[from.length], toGo, goal, maxTicks, maxTiles, cancelled);
	}

	/**
	 * As {@link #sail(int[], int, Estimate, Goal, int, int, BooleanSupplier)}, starting from {@code from[i]} facing
	 * {@code headings[i]} with {@code startTicks[i]} ticks already sailed, such as part of the way along a stored leg.
	 */
	Path sail(int[] from, int[] headings, int[] startTicks, Estimate toGo, Goal goal, int maxTicks, int maxTiles,
		BooleanSupplier cancelled)
	{
		index = new TileInts(map.regionExtent(), -1, -1);
		tiles = 0;
		capped = false;
		AStarMinHeap open = new AStarMinHeap(1024);
		for (int k = 0; k < from.length; k++)
		{
			int n = number(from[k], toGo);
			if (n < 0 || startTicks[k] + estimate[n] / PER_TICK > maxTicks) continue;
			int startCost = startTicks[k] * TURNING_PER_TICK;
			for (int h = 0; h < HEADINGS; h++)
			{
				if (headings[k] >= 0 && h != headings[k]) continue;
				int state = n * HEADINGS + h;
				if (cost[state] <= startCost) continue;
				reach(state, startCost, startTicks[k], -1);
				open.push(priority(startCost, estimate[n]), startCost, state);
			}
		}
		int polled = 0;
		while (open.poll())
		{
			if ((++polled & 0xFF) == 0 && cancelled.getAsBoolean()) return null;
			int state = open.state(), n = state / HEADINGS, facing = state % HEADINGS;
			if (open.cost() != cost[state]) continue;
			int tile = tileOf[n];
			if (goal.reached(tile, facing)) return path(state);
			if (tiles > maxTiles)
			{
				capped = true;
				return null;
			}
			int x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile);
			// In wide water the boat never needs to slow
			int tried = flags.wide(vessel.kind(), x, y) ? fullMoves : moves.size();
			for (int m = 0; m < tried; m++)
			{
				int toHeading = moves.heading(m), moveTicks = moves.ticks(m);
				int turn = Math.abs(toHeading - facing);
				turn = Math.min(turn, HEADINGS - turn);
				if (turn > moveTicks) continue;
				int dx = moves.dx(m), dy = moves.dy(m);
				if (!flags.water(vessel, x + dx, y + dy)) continue;
				int to = WorldPointUtil.packWorldPoint(x + dx, y + dy, 0);
				int j = number(to, toGo);
				if (j < 0) continue;
				int next = j * HEADINGS + toHeading;
				int nextTicks = ticks[state] + moveTicks, nextCost = cost[state] + moveTicks * TURNING_PER_TICK + turn * turn;
				if (nextCost >= cost[next]) continue;
				if ((long) nextTicks + estimate[j] / PER_TICK > maxTicks) continue;
				if (!flags.wideAlong(vessel.kind(), x, y, dx, dy) && !hull.canMove(map, x, y, 0, toHeading, dx, dy)) continue;
				if (gate != SeaGate.NONE && !passes(gate, tile, to)) continue;
				reach(next, nextCost, nextTicks, state);
				open.push(priority(nextCost, estimate[j]), nextCost, next);
			}
		}
		return null;
	}

	/**
	 * {@link #sail(int[], int[], int[], Estimate, Goal, int, int, BooleanSupplier)} with growing tick limits:
	 * {@code estimatedTicks} times 1.25 plus 20, then twice plus 60, then none. A tight limit keeps the search near the
	 * estimate's path; a looser one is tried only when that finds nothing, and none once the tile limit is hit.
	 */
	Path sailNear(int[] from, int[] headings, int[] startTicks, Estimate toGo, Goal goal, int estimatedTicks, int maxTiles,
		BooleanSupplier cancelled)
	{
		for (int maxTicks : new int[] {estimatedTicks * 5 / 4 + 20, estimatedTicks * 2 + 60, NO_ROUTE - 1})
		{
			if (cancelled.getAsBoolean()) return null;
			Path path = sail(from, headings, startTicks, toGo, goal, maxTicks, maxTiles, cancelled);
			if (path != null || capped) return path;
		}
		return null;
	}

	/** Releases what the hull cached. */
	void release()
	{
		hull.release();
		index = null;
	}

	/** Whether {@code gate} allows a move from {@code from} to {@code to}, checking its midpoint too. */
	static boolean passes(SeaGate gate, int from, int to)
	{
		int middle = WorldPointUtil.packWorldPoint((WorldPointUtil.unpackWorldX(from) + WorldPointUtil.unpackWorldX(to)) / 2,
			(WorldPointUtil.unpackWorldY(from) + WorldPointUtil.unpackWorldY(to)) / 2, 0);
		return gate.allowed(from, to) && gate.allowed(from, middle) && gate.allowed(middle, to);
	}

	// The heap priority: the cost so far plus the weighted estimate, in cost units
	private int priority(int costSoFar, int toGo)
	{
		return costSoFar + (int) ((long) toGo * estimateScale / (256L * PER_TICK));
	}

	private void reach(int state, int stateCost, int stateTicks, int from)
	{
		cost[state] = stateCost;
		ticks[state] = stateTicks;
		parent[state] = from;
	}

	private Path path(int state)
	{
		List<Integer> states = new ArrayList<>();
		for (int at = state; at != -1; at = parent[at]) states.add(at);
		int k = states.size();
		int[] pathTiles = new int[k], headings = new int[k];
		for (int s = 0; s < k; s++)
		{
			int at = states.get(k - 1 - s);
			pathTiles[s] = tileOf[at / HEADINGS];
			headings[s] = at % HEADINGS;
		}
		return new Path(pathTiles, headings, ticks[state]);
	}

	// The tile's number in this search, numbering it if new; -1 if it has no path to the goal
	private int number(int tile, Estimate toGo)
	{
		int known = index.get(tile);
		if (known >= 0) return estimate[known] == NO_ROUTE ? -1 : known;
		if (tiles == tileOf.length) grow();
		int n = tiles++;
		index.set(tile, n);
		tileOf[n] = tile;
		estimate[n] = toGo.at(tile);
		Arrays.fill(cost, n * HEADINGS, n * HEADINGS + HEADINGS, Integer.MAX_VALUE);
		return estimate[n] == NO_ROUTE ? -1 : n;
	}

	private void grow()
	{
		int size = tileOf.length * 2;
		tileOf = Arrays.copyOf(tileOf, size);
		estimate = Arrays.copyOf(estimate, size);
		cost = Arrays.copyOf(cost, size * HEADINGS);
		ticks = Arrays.copyOf(ticks, size * HEADINGS);
		parent = Arrays.copyOf(parent, size * HEADINGS);
	}
}
