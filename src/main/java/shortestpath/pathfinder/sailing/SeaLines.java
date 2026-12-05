package shortestpath.pathfinder.sailing;

import java.util.*;
import shortestpath.WorldPointUtil;

/**
 * Straightens a stretch at sea for drawing: from each corner, the furthest tile further on that a straight line over
 * water the boat fits ({@link SeaFlags#water}) reaches, so a stretch is a few long runs rather than a staircase. Long
 * runs get a point every few tiles, as a sailed leg has one per move.
 */
final class SeaLines
{
	private static final int MAX_RUN = 12;
	// Samples per tile along a line, enough not to step over a corner of land
	private static final int SAMPLES = 4;

	private SeaLines()
	{
	}

	static int[] straighten(SeaFlags flags, SailingVessel vessel, int[] tiles)
	{
		if (tiles == null || tiles.length < 3) return tiles;
		List<Integer> corners = new ArrayList<>();
		int at = 0;
		corners.add(tiles[0]);
		while (at < tiles.length - 1)
		{
			int next = at + 1;
			for (int k = tiles.length - 1; k > at + 1; k--)
			{
				if (clear(flags, vessel, tiles[at], tiles[k]))
				{
					next = k;
					break;
				}
			}
			corners.add(tiles[next]);
			at = next;
		}
		List<Integer> out = new ArrayList<>();
		out.add(corners.get(0));
		for (int i = 1; i < corners.size(); i++)
		{
			int a = corners.get(i - 1), b = corners.get(i);
			int ax = WorldPointUtil.unpackWorldX(a), ay = WorldPointUtil.unpackWorldY(a);
			int dx = WorldPointUtil.unpackWorldX(b) - ax, dy = WorldPointUtil.unpackWorldY(b) - ay;
			int parts = (int) Math.ceil(Math.hypot(dx, dy) / MAX_RUN);
			for (int p = 1; p < parts; p++)
			{
				out.add(WorldPointUtil.packWorldPoint(ax + Math.round(dx * p / (float) parts), ay + Math.round(dy * p / (float) parts), 0));
			}
			out.add(b);
		}
		return out.stream().mapToInt(Integer::intValue).toArray();
	}

	// Whether every tile a straight line from a to b passes over is water the boat fits
	private static boolean clear(SeaFlags flags, SailingVessel vessel, int a, int b)
	{
		int ax = WorldPointUtil.unpackWorldX(a), ay = WorldPointUtil.unpackWorldY(a);
		int dx = WorldPointUtil.unpackWorldX(b) - ax, dy = WorldPointUtil.unpackWorldY(b) - ay;
		int steps = SAMPLES * Math.max(Math.abs(dx), Math.abs(dy));
		for (int s = 1; s < steps; s++)
		{
			int x = (int) Math.floor(ax + 0.5 + dx * (double) s / steps), y = (int) Math.floor(ay + 0.5 + dy * (double) s / steps);
			if (!flags.water(vessel, x, y)) return false;
		}
		return true;
	}
}
