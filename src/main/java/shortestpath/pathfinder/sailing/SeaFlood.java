package shortestpath.pathfinder.sailing;

import java.util.*;
import java.util.function.BooleanSupplier;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;

/**
 * Shortest ticks over the water a boat can be on ({@link SeaFlags#water}), treating the boat as a point that turns for
 * free. It steps in 16 directions, the 8 neighbours and the 8 knight's moves, each priced at what the boat's own moves
 * take to go that way in open water ({@link SailingMoves#openWaterTicks}), in thousandths of a tick. A step that cuts
 * across tiles needs water on them too.
 * <p>
 * It plans and draws stretches to and from places at sea. Steps cost the same both ways, so a flood from a place gives
 * every tile's ticks to it as well as from it, and {@link #descend} follows the ticks back down to the place.
 */
final class SeaFlood
{
	static final int UNREACHED = Integer.MAX_VALUE;
	static final int PER_TICK = 1000;
	private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1, 2, 2, -2, -2, 1, 1, -1, -1};
	private static final int[] DY = {0, 0, 1, -1, 1, -1, 1, -1, 1, -1, 1, -1, 2, -2, 2, -2};

	private final TileInts distance;
	private final SeaFlags flags;
	private final SailingVessel vessel;
	private final int[] cost;
	/** The stops reached, as their place numbers, nearest first. */
	final List<Integer> reached = new ArrayList<>();

	private SeaFlood(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] cost)
	{
		distance = new TileInts(map.regionExtent(), UNREACHED, UNREACHED);
		this.flags = flags;
		this.vessel = vessel;
		this.cost = cost;
	}

	/** The flood from {@code sources} over all the water {@code vessel} can reach. */
	static SeaFlood from(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] sources)
	{
		return flood(map, flags, vessel, sources, null, 0, 0, -1, () -> false);
	}

	/**
	 * The flood from {@code sources} until it has reached {@code stopAfter} of the places in {@code stops} (tile to
	 * place number, from -1), and then {@code margin} times as far as the last of them.
	 */
	static SeaFlood from(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] sources, Map<Integer, Integer> stops,
		int stopAfter, double margin)
	{
		return flood(map, flags, vessel, sources, stops, stopAfter, margin, -1, () -> false);
	}

	/**
	 * As {@link #from(CollisionMap, SeaFlags, SailingVessel, int[], Map, int, double)}, aimed at {@code toward}: tiles
	 * are taken in order of their ticks plus the open-water ticks on to {@code toward}, and the stop applies to that
	 * sum, so it covers an ellipse rather than a disc. The ticks it gives are still exact.
	 */
	static SeaFlood toward(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] sources, int toward,
		Map<Integer, Integer> stops, int stopAfter, double margin, BooleanSupplier cancelled)
	{
		return flood(map, flags, vessel, sources, stops, stopAfter, margin, toward, cancelled);
	}

	/** The thousandths of a tick between {@code tile} and the sources, or {@link #UNREACHED}. */
	int at(int tile)
	{
		return distance.get(tile);
	}

	/** The least of {@link #at} over {@code tiles}, or {@link #UNREACHED}. */
	int least(int[] tiles)
	{
		int best = UNREACHED;
		for (int tile : tiles) best = Math.min(best, at(tile));
		return best;
	}

	/**
	 * The tiles from {@code tile} down to the flood's sources, each step one the flood took the other way; null if the
	 * flood never reached {@code tile}.
	 */
	int[] descend(int tile)
	{
		if (at(tile) == UNREACHED) return null;
		List<Integer> tiles = new ArrayList<>();
		tiles.add(tile);
		int x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile);
		for (int d = distance.get(x, y); d > 0; d = distance.get(x, y))
		{
			// The neighbour that reaches here most cheaply, closer to the sources
			int best = -1;
			long bestVia = Long.MAX_VALUE;
			for (int k = 0; k < DX.length; k++)
			{
				int at = distance.get(x + DX[k], y + DY[k]);
				if (at >= d || (k >= 4 && !across(flags, vessel, x, y, DX[k], DY[k]))) continue;
				if ((long) at + cost[k] < bestVia)
				{
					best = k;
					bestVia = (long) at + cost[k];
				}
			}
			if (best < 0) break;
			x += DX[best];
			y += DY[best];
			tiles.add(WorldPointUtil.packWorldPoint(x, y, 0));
		}
		return tiles.stream().mapToInt(Integer::intValue).toArray();
	}

	/** Whole ticks, rounded down, of a distance that isn't {@link #UNREACHED}. */
	static int ticks(int distance)
	{
		return distance / PER_TICK;
	}

	// Dial's algorithm: a bucket per cost, as every step costs a small whole number
	private static SeaFlood flood(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] sources,
		Map<Integer, Integer> stops, int stopAfter, double margin, int toward, BooleanSupplier cancelled)
	{
		int tx = toward < 0 ? 0 : WorldPointUtil.unpackWorldX(toward), ty = toward < 0 ? 0 : WorldPointUtil.unpackWorldY(toward);
		SailingMoves moves = vessel.moves();
		int[] cost = new int[DX.length];
		int most = 0;
		for (int k = 0; k < DX.length; k++)
		{
			cost[k] = (int) Math.floor(moves.openWaterTicks(DX[k], DY[k]) * PER_TICK);
			most = Math.max(most, cost[k]);
		}
		SeaFlood flood = new SeaFlood(map, flags, vessel, cost);
		TileInts d = flood.distance;
		// Each stop's place number + 2, so that 0 is no stop
		TileInts stopAt = null;
		Set<Integer> seen = new HashSet<>();
		if (stops != null)
		{
			stopAt = new TileInts(map.regionExtent(), 0, 0);
			for (Map.Entry<Integer, Integer> stop : stops.entrySet()) stopAt.set(stop.getKey(), stop.getValue() + 2);
		}
		// Aimed, a tile's sum grows by at most twice a step's cost past the tile it was reached from
		Buckets open = new Buckets(2 * most + 1);
		for (int tile : sources)
		{
			if (!flags.water(vessel, tile) || d.get(tile) == 0) continue;
			d.set(tile, 0);
			open.add(toward < 0 ? 0 : aim(moves, WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile), tx, ty), tile);
		}
		int limit = Integer.MAX_VALUE, settled = 0;
		while (!open.isEmpty())
		{
			int sum = open.current();
			if (sum > limit) break;
			int tile = open.poll();
			int x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile);
			int at = d.get(x, y);
			if (toward < 0 ? sum > at : sum > at + aim(moves, x, y, tx, ty)) continue;
			if ((++settled & 0xFFF) == 0 && cancelled.getAsBoolean()) break;
			if (stopAt != null)
			{
				int place = stopAt.get(x, y) - 2;
				if (place >= -1 && seen.add(place))
				{
					flood.reached.add(place);
					if (seen.size() == stopAfter) limit = (int) Math.min(limit, sum * margin);
				}
			}
			for (int k = 0; k < DX.length; k++)
			{
				int nx = x + DX[k], ny = y + DY[k];
				int next = at + cost[k];
				if (next >= d.get(nx, ny) || !flags.water(vessel, nx, ny)) continue;
				if (k >= 4 && !across(flags, vessel, x, y, DX[k], DY[k])) continue;
				d.set(nx, ny, next);
				open.add(toward < 0 ? next : next + aim(moves, nx, ny, tx, ty), WorldPointUtil.packWorldPoint(nx, ny, 0));
			}
		}
		return flood;
	}

	// The open-water thousandths of a tick from (x, y) to (tx, ty), rounded down
	private static int aim(SailingMoves moves, int x, int y, int tx, int ty)
	{
		return (int) Math.floor(moves.openWaterTicks(tx - x, ty - y) * PER_TICK);
	}

	// Whether the tiles a diagonal or knight's step cuts across are water too
	private static boolean across(SeaFlags flags, SailingVessel vessel, int x, int y, int dx, int dy)
	{
		if (Math.abs(dx) == 1 && Math.abs(dy) == 1) return flags.water(vessel, x + dx, y) && flags.water(vessel, x, y + dy);
		if (Math.abs(dx) == 2) return flags.water(vessel, x + dx / 2, y) && flags.water(vessel, x + dx / 2, y + dy);
		return flags.water(vessel, x, y + dy / 2) && flags.water(vessel, x + dx, y + dy / 2);
	}

	/** A ring of buckets by cost, for costs never more than its size less one past the least queued. */
	private static final class Buckets
	{
		private final int[][] items;
		private final int[] sizes;
		private int at, queued;

		Buckets(int span)
		{
			items = new int[span][];
			sizes = new int[span];
			for (int b = 0; b < span; b++) items[b] = new int[8];
		}

		void add(int cost, int item)
		{
			int b = cost % items.length;
			if (sizes[b] == items[b].length) items[b] = Arrays.copyOf(items[b], sizes[b] * 2);
			items[b][sizes[b]++] = item;
			queued++;
		}

		boolean isEmpty()
		{
			return queued == 0;
		}

		// The cost of the next item, moving on to the first bucket holding one
		int current()
		{
			while (sizes[at % items.length] == 0) at++;
			return at;
		}

		int poll()
		{
			int b = current() % items.length;
			queued--;
			return items[b][--sizes[b]];
		}
	}
}
