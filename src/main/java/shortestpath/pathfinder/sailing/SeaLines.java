package shortestpath.pathfinder.sailing;

import java.util.*;
import shortestpath.WorldPointUtil;

/**
 * Draws a stretch at sea the way a boat sails it: runs of its own moves, each on one of its headings, over water it fits
 * ({@link SeaFlags#water}).
 */
final class SeaLines
{
	// A line within this many radians of a heading is sailed as one run on it
	private static final double ALIGNED = Math.toRadians(4);
	// How many times a line is halved to find runs that are clear
	private static final int MAX_SPLITS = 3;
	// The most tiles between points along a run
	private static final int MAX_RUN = 12;

	// Samples per tile along a line, enough not to step over a corner of land
	private static final int SAMPLES = 4;

	private SeaLines()
	{
	}

	/**
	 * The boat's tiles from {@code from} to {@code flood}'s sources along the headings it can sail. The flood's path
	 * is straightened into a few long lines over water the boat fits, then each line is sailed as at most two runs on
	 * the two headings either side of it. So the drawing keeps close to the straight line and can be sailed as drawn,
	 * as a stored leg can.
	 */
	static int[] alongHeadings(SeaFlags flags, SailingVessel vessel, SeaFlood flood, int from)
	{
		int[] path = flood.descend(from);
		if (path == null) return null;
		double[] headings = headingAngles(vessel.moves());
		List<Integer> corners = corners(flags, vessel, path);
		List<Integer> out = new ArrayList<>();
		int at = corners.get(0);
		out.add(at);
		for (int i = 1; i < corners.size(); i++)
		{
			out.addAll(dogleg(flags, vessel, headings, at, corners.get(i), 0));
			at = out.get(out.size() - 1);
		}
		return out.stream().mapToInt(Integer::intValue).toArray();
	}

	// From each corner, the furthest tile further on the path a straight line over water the boat fits reaches
	private static List<Integer> corners(SeaFlags flags, SailingVessel vessel, int[] path)
	{
		List<Integer> corners = new ArrayList<>();
		corners.add(path[0]);
		int at = 0;
		while (at < path.length - 1)
		{
			int next = at + 1;
			for (int k = path.length - 1; k > at + 1; k--)
			{
				if (clear(flags, vessel, path[at], path[k]))
				{
					next = k;
					break;
				}
			}
			corners.add(path[next]);
			at = next;
		}
		return corners;
	}

	/**
	 * Points from {@code a} to {@code b}, a straight line over water the boat fits, as at most two runs on the two
	 * {@code headings} (the boat's, in radians from east, smallest first) either side of it, a point every few tiles; a line within a few degrees of a heading is one run. Where
	 * neither order of the two runs is clear, each half of the line is tried, and in the end the line itself is kept.
	 */
	private static List<Integer> dogleg(SeaFlags flags, SailingVessel vessel, double[] headings, int a, int b, int depth)
	{
		int ax = WorldPointUtil.unpackWorldX(a), ay = WorldPointUtil.unpackWorldY(a);
		int dx = WorldPointUtil.unpackWorldX(b) - ax, dy = WorldPointUtil.unpackWorldY(b) - ay;
		double angle = Math.atan2(dy, dx);
		// The headings either side of the line, and how far it is from the nearer
		int below = 0;
		for (int h = 0; h < headings.length; h++) if (headings[h] <= angle) below = h;
		if (angle < headings[0]) below = headings.length - 1;
		int above = (below + 1) % headings.length;
		double u = headings[below], v = headings[above];
		if (Math.min(gap(angle, u), gap(angle, v)) <= ALIGNED) return run(ax, ay, dx, dy);
		// a = p (cos u, sin u) + q (cos v, sin v), p and q not negative
		double det = Math.cos(u) * Math.sin(v) - Math.sin(u) * Math.cos(v);
		double p = (dx * Math.sin(v) - dy * Math.cos(v)) / det, q = (Math.cos(u) * dy - Math.sin(u) * dx) / det;
		for (int order = 0; order < 2; order++)
		{
			double first = order == 0 ? u : v, length = order == 0 ? p : q;
			int bx = ax + (int) Math.round(length * Math.cos(first)), by = ay + (int) Math.round(length * Math.sin(first));
			int bend = WorldPointUtil.packWorldPoint(bx, by, 0);
			if (!flags.water(vessel, bx, by) || !clear(flags, vessel, a, bend) || !clear(flags, vessel, bend, b)) continue;
			List<Integer> points = run(ax, ay, bx - ax, by - ay);
			points.addAll(run(bx, by, ax + dx - bx, ay + dy - by));
			return points;
		}
		if (depth < MAX_SPLITS)
		{
			int mid = WorldPointUtil.packWorldPoint(ax + dx / 2, ay + dy / 2, 0);
			List<Integer> points = dogleg(flags, vessel, headings, a, mid, depth + 1);
			points.addAll(dogleg(flags, vessel, headings, mid, b, depth + 1));
			return points;
		}
		return run(ax, ay, dx, dy);
	}

	// A straight run of dx, dy from x, y: a point every few tiles, ending on its end
	private static List<Integer> run(int x, int y, int dx, int dy)
	{
		List<Integer> points = new ArrayList<>();
		if (dx == 0 && dy == 0) return points;
		int parts = (int) Math.ceil(Math.hypot(dx, dy) / MAX_RUN);
		for (int p = 1; p <= parts; p++)
			points.add(WorldPointUtil.packWorldPoint(x + Math.round(dx * p / (float) parts), y + Math.round(dy * p / (float) parts), 0));
		return points;
	}

	// The direction of each of the boat's headings, in radians from east, smallest first
	private static double[] headingAngles(SailingMoves moves)
	{
		TreeSet<Double> angles = new TreeSet<>();
		for (int m = 0; m < moves.size(); m++)
		{
			if (moves.dx(m) != 0 || moves.dy(m) != 0) angles.add(Math.atan2(moves.dy(m), moves.dx(m)));
		}
		return angles.stream().mapToDouble(Double::doubleValue).toArray();
	}

	private static double gap(double a, double b)
	{
		double d = Math.abs(a - b) % (2 * Math.PI);
		return Math.min(d, 2 * Math.PI - d);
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
