package shortestpath.pathfinder.sailing;

import java.util.*;
import shortestpath.WorldPointUtil;

/**
 * Draws a stretch at sea the way a boat sails it: runs of its own moves, each on one of its headings, over water it fits
 * ({@link SeaFlags#water}).
 */
final class SeaLines
{
	// How far one run along a heading may go, in moves
	private static final int MAX_MOVES = 40;
	// A change of heading is worth this many thousandths of a tick of progress, so runs hold their heading
	private static final int TURN = 1500;

	// Samples per tile along a line, enough not to step over a corner of land
	private static final int SAMPLES = 4;

	private SeaLines()
	{
	}

	/**
	 * The boat's tiles from {@code from} to {@code flood}'s sources along the headings it can sail: from each point, a
	 * run of the boat's own moves on one heading, as far as it gets closer to the sources over water it fits, a point
	 * per move. So a player can sail the line as drawn, as a stored leg's. The last few tiles, where no run gets
	 * closer, follow the flood.
	 */
	static int[] alongHeadings(SeaFlags flags, SailingVessel vessel, SeaFlood flood, int from)
	{
		if (flood.at(from) == SeaFlood.UNREACHED) return null;
		SailingMoves moves = vessel.moves();
		List<Integer> out = new ArrayList<>();
		out.add(from);
		int at = from, heading = -1;
		while (flood.at(at) > 0)
		{
			int x = WorldPointUtil.unpackWorldX(at), y = WorldPointUtil.unpackWorldY(at), here = flood.at(at);
			int bestMove = -1, bestCount = 0;
			long bestScore = 0;
			for (int m = 0; m < moves.size(); m++)
			{
				int dx = moves.dx(m), dy = moves.dy(m);
				if (dx == 0 && dy == 0) continue;
				for (int k = 1; k <= MAX_MOVES; k++)
				{
					int next = WorldPointUtil.packWorldPoint(x + k * dx, y + k * dy, 0);
					int prev = WorldPointUtil.packWorldPoint(x + (k - 1) * dx, y + (k - 1) * dy, 0);
					if (!flags.water(vessel, WorldPointUtil.unpackWorldX(next), WorldPointUtil.unpackWorldY(next))
						|| !clear(flags, vessel, prev, next)) break;
					int d = flood.at(next);
					if (d == SeaFlood.UNREACHED || d >= here) continue;
					long score = (long) here - d - (heading >= 0 && moves.heading(m) != heading ? TURN : 0);
					if (score > bestScore)
					{
						bestScore = score;
						bestMove = m;
						bestCount = k;
					}
				}
			}
			if (bestMove < 0)
			{
				// Too close in for a whole move: the flood's own steps
				int[] rest = flood.descend(at);
				for (int i = 1; rest != null && i < rest.length; i++) out.add(rest[i]);
				break;
			}
			for (int k = 1; k <= bestCount; k++)
				out.add(WorldPointUtil.packWorldPoint(x + k * moves.dx(bestMove), y + k * moves.dy(bestMove), 0));
			at = out.get(out.size() - 1);
			heading = moves.heading(bestMove);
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
