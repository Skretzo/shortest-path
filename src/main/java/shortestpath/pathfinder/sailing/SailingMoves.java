package shortestpath.pathfinder.sailing;

import java.util.Arrays;

import net.runelite.api.Perspective;
import shortestpath.sailing.BoatSpeed;

/**
 * The moves the sailing search uses for one boat speed.
 * <p>
 * A boat sails in one of 16 headings, and each tick it moves by that heading's velocity rounded to
 * quarter tiles, so the real direction of a heading depends on the speed: at speed 2, NNE moves 3
 * quarter tiles across and 7 up per tick (23.2 degrees, not 22.5). Holding a heading for 1, 2 or 4
 * ticks always lands a whole number of tiles away, with the boat at the same spot within its tile.
 * Each move here is one heading held for the fewest such ticks, so every leg of a path is a direction
 * the boat can actually sail, and costs the ticks it takes.
 * <p>
 * The search uses the boat's base speed for the whole route, since speed boosts are random and
 * temporary; {@link #ESTIMATE} is the fallback when the base speed can't be read.
 */
public final class SailingMoves
{
	/** The headings a boat sails: a sixteenth of a turn apart. */
	static final int HEADINGS = 16;

	/**
	 * The moves at {@link BoatSpeed#ESTIMATED}, for when the boat's base speed can't be read. Straight and diagonal
	 * headings go the same way at every speed; at speed 2 the in-between headings (NNE and so on) are within a couple
	 * of degrees of their direction at the common speeds 2 to 4.
	 */
	public static final SailingMoves ESTIMATE = forSpeed(BoatSpeed.tilesPerTick(BoatSpeed.ESTIMATED));

	/**
	 * The speed a boat can always slow to, in tiles per tick: to come in to a berth, or round a bend too tight for its
	 * full speed. It turns as at full speed, a heading a tick as it moves.
	 */
	public static final double SLOW_SPEED = 1.0;
	private static final SailingMoves SLOW = forSpeed(SLOW_SPEED);
	// These moves and the slowed ones, computed on first use
	private volatile SailingMoves withSlow;

	private final int[] dx;
	private final int[] dy;
	private final int[] ticks;
	private final int[] headings;
	// The convex hull of the moves' velocities, as facets {nx, ny}: a velocity v is inside when n.v <= 1 for each
	private double[] facetX, facetY;

	private SailingMoves(int[] dx, int[] dy, int[] ticks, int[] headings)
	{
		this.dx = dx;
		this.dy = dy;
		this.ticks = ticks;
		this.headings = headings;
		buildFacets();
	}

	/**
	 * @param tilesPerTick boat speed, e.g. 1.5 or 2.0; an out-of-range value (including NaN) gives the estimate
	 */
	public static SailingMoves forSpeed(double tilesPerTick)
	{
		if (!(tilesPerTick > 0) || tilesPerTick > BoatSpeed.tilesPerTick(BoatSpeed.MAX))
		{
			return ESTIMATE;
		}
		int[] dx = new int[HEADINGS];
		int[] dy = new int[HEADINGS];
		int[] ticks = new int[HEADINGS];
		int[] headings = new int[HEADINGS];
		int count = 0;
		for (int heading = 0; heading < HEADINGS; heading++)
		{
			// Headings are 128 angle units apart: 0 is south, 512 west, 1024 north, 1536 east
			int angle = heading * 128;
			int quarterX = quarterTiles(-Perspective.SINE[angle] * tilesPerTick / 512.0);
			int quarterY = quarterTiles(-Perspective.COSINE[angle] * tilesPerTick / 512.0);
			if (quarterX == 0 && quarterY == 0)
			{
				continue;
			}
			// Fewest ticks (1, 2 or 4) after which the boat is a whole number of tiles away
			int k = 1;
			while ((k * quarterX) % 4 != 0 || (k * quarterY) % 4 != 0)
			{
				k *= 2;
			}
			dx[count] = k * quarterX / 4;
			dy[count] = k * quarterY / 4;
			ticks[count] = k;
			headings[count] = heading;
			count++;
		}
		if (count == 0)
		{
			// Below about 0.125 tiles per tick every heading rounds to no movement; a garbage or
			// stale base-speed reading must not produce a search that can never move
			return ESTIMATE;
		}
		return new SailingMoves(Arrays.copyOf(dx, count), Arrays.copyOf(dy, count),
			Arrays.copyOf(ticks, count), Arrays.copyOf(headings, count));
	}

	/**
	 * These moves and those at {@link #SLOW_SPEED}: what a boat can sail, slowing where it must. A slow move going as
	 * far as one of these is left out, being slower.
	 */
	public SailingMoves withSlow()
	{
		SailingMoves both = withSlow;
		if (both != null) return both;
		int n = dx.length;
		int[] bx = Arrays.copyOf(dx, n + SLOW.size()), by = Arrays.copyOf(dy, n + SLOW.size());
		int[] bt = Arrays.copyOf(ticks, n + SLOW.size()), bh = Arrays.copyOf(headings, n + SLOW.size());
		int count = n;
		for (int move = 0; move < SLOW.size(); move++)
		{
			if (indexOf(SLOW.dx[move], SLOW.dy[move]) >= 0) continue;
			bx[count] = SLOW.dx[move];
			by[count] = SLOW.dy[move];
			bt[count] = SLOW.ticks[move];
			bh[count++] = SLOW.headings[move];
		}
		both = new SailingMoves(Arrays.copyOf(bx, count), Arrays.copyOf(by, count), Arrays.copyOf(bt, count),
			Arrays.copyOf(bh, count));
		withSlow = both;
		return both;
	}

	// The game's velocity along one axis: rounded to local units (128 per tile), then to quarter tiles (32 each)
	private static int quarterTiles(double localUnits)
	{
		double local = Math.signum(localUnits) * Math.round(Math.abs(localUnits));
		return (int) (Math.signum(local) * Math.round(Math.abs(local) / 32.0));
	}

	// Wraps the velocities anticlockwise from the leftmost: each next corner has none of the others to its right
	private void buildFacets()
	{
		int n = dx.length, at = 0, corners = 0;
		double[] vx = new double[n], vy = new double[n];
		for (int i = 0; i < n; i++)
		{
			vx[i] = (double) dx[i] / ticks[i];
			vy[i] = (double) dy[i] / ticks[i];
			if (vx[i] < vx[at] || vx[i] == vx[at] && vy[i] < vy[at]) at = i;
		}
		facetX = new double[n];
		facetY = new double[n];
		int first = at;
		do
		{
			int next = at;
			for (int i = 0; i < n; i++)
			{
				double left = (vx[next] - vx[at]) * (vy[i] - vy[at]) - (vy[next] - vy[at]) * (vx[i] - vx[at]);
				if (left < 0 || left == 0 && Math.hypot(vx[i] - vx[at], vy[i] - vy[at])
					> Math.hypot(vx[next] - vx[at], vy[next] - vy[at])) next = i;
			}
			double nx = vy[next] - vy[at], ny = vx[at] - vx[next];
			double scale = nx * vx[at] + ny * vy[at];
			facetX[corners] = nx / scale;
			facetY[corners++] = ny / scale;
			at = next;
		}
		while (at != first);
		facetX = Arrays.copyOf(facetX, corners);
		facetY = Arrays.copyOf(facetY, corners);
	}

	/** The fewest ticks a tile of sailing takes by these moves, along the heading they go farthest on in a tick. */
	public double ticksPerTile()
	{
		double fastest = 0;
		for (int m = 0; m < dx.length; m++) fastest = Math.max(fastest, Math.hypot(dx[m], dy[m]) / ticks[m]);
		return 1 / fastest;
	}

	/** A lower bound on the ticks to sail (x, y) tiles by these moves, however they are combined. */
	public double openWaterTicks(double x, double y)
	{
		double most = 0;
		for (int i = 0; i < facetX.length; i++) most = Math.max(most, facetX[i] * x + facetY[i] * y);
		return most;
	}

	public int size()
	{
		return dx.length;
	}

	public int dx(int move)
	{
		return dx[move];
	}

	public int dy(int move)
	{
		return dy[move];
	}

	public int ticks(int move)
	{
		return ticks[move];
	}

	/**
	 * The heading the move holds: 0 is south, 4 west, 8 north and 12 east, like the game's orientation divided by 128.
	 */
	public int heading(int move)
	{
		return headings[move];
	}

	/**
	 * Index of the move that goes (dx, dy) tiles, or -1 if there is none.
	 */
	public int indexOf(int dx, int dy)
	{
		for (int i = 0; i < this.dx.length; i++)
		{
			if (this.dx[i] == dx && this.dy[i] == dy)
			{
				return i;
			}
		}
		return -1;
	}
}
