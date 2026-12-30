package shortestpath.pathfinder.sailing;

import java.nio.ByteBuffer;
import java.util.*;
import lombok.AllArgsConstructor;
import shortestpath.WorldPointUtil;
import shortestpath.sailing.BoatSpeed;
import shortestpath.sailing.SeaArea;

/**
 * The stored legs between moorings, from the collision map's sailing layer ({@value #ENTRY}). shortest-path-tooling's
 * {@code sailingData} task sails them, steering the boat a heading a tick with its hull clear, at the fastest hull
 * speed. A slower boat follows
 * the same line, timed by its own moves ({@link #ticks}).
 * <p>
 * A pair of moorings has a leg for each set of parts that changes the path: the leg sailed with every part, then, for
 * each smaller set, the leg sailed with only those parts, unless a leg already found keeps to the areas that set
 * allows. A boat sails the cheapest leg, in ticks and turning, whose areas its parts allow.
 * <p>
 * Format: the number of kinds; per kind its ordinal and its number of legs; per leg the moorings' ids (a byte each),
 * its ticks (a short), the restricted areas it crosses (a byte, a bit per {@link SeaArea}), where it casts off relative
 * to the berth (a byte each for x and y, offset by {@link SailingMooring#DOCKING_RANGE}), its first heading (a byte),
 * then its number of runs and each run as {@code ticks << 5 | slowed << 4 | heading}, as varints.
 */
public final class SailingLegs
{
	/** The sailing layer's entry for the legs. */
	public static final String ENTRY = "legs";
	private static final int HEADING_MASK = SailingMoves.HEADINGS - 1, SLOW_BIT = 1 << 4, TICKS_SHIFT = 5;
	// A tick weighs this many units of turning, as the search that sailed the legs weighed them
	private static final int TURNING_PER_TICK = 4;
	// The fastest boat's move on each heading, then the slowed ones: so a run's low bits are its move's index
	private static final SailingMoves MOVES = SailingMoves.forSpeed(BoatSpeed.tilesPerTick(BoatSpeed.FASTEST)).withSlow();

	/** A stored leg. */
	@AllArgsConstructor
	static final class Leg
	{
		final int ticks, areas, start, heading;
		final int[] runs;
		/** Ticks and turning, weighed as the search that sailed it weighed them. */
		final int cost;
	}

	// By kind, then by mooring ids: every leg from one to the other
	private Leg[][][][] legs = {};

	SailingLegs(byte[] data)
	{
		if (data == null) return;
		List<SailingMooring> byId = SailingMoorings.all();
		legs = new Leg[SailingVessel.Kind.values().length][byId.size()][byId.size()][0];
		ByteBuffer in = ByteBuffer.wrap(data);
		for (int kinds = unsigned(in); kinds > 0; kinds--)
		{
			Leg[][][] all = legs[unsigned(in)];
			for (int count = in.getInt(); count > 0; count--)
			{
				int from = unsigned(in), to = unsigned(in);
				int ticks = Short.toUnsignedInt(in.getShort()), areas = unsigned(in);
				int berth = byId.get(from).berthTile();
				int start = WorldPointUtil.packWorldPoint(
					WorldPointUtil.unpackWorldX(berth) + unsigned(in) - SailingMooring.DOCKING_RANGE,
					WorldPointUtil.unpackWorldY(berth) + unsigned(in) - SailingMooring.DOCKING_RANGE, 0);
				int heading = unsigned(in), facing = heading, cost = ticks * TURNING_PER_TICK;
				int[] runs = new int[readVarint(in)];
				for (int r = 0; r < runs.length; r++)
				{
					runs[r] = readVarint(in);
					int turn = Math.abs((runs[r] & HEADING_MASK) - facing);
					turn = Math.min(turn, SailingMoves.HEADINGS - turn);
					cost += turn * turn;
					facing = runs[r] & HEADING_MASK;
				}
				Leg[] pair = Arrays.copyOf(all[from][to], all[from][to].length + 1);
				pair[pair.length - 1] = new Leg(ticks, areas, start, heading, runs, cost);
				all[from][to] = pair;
			}
		}
	}

	/** Whether the map has the legs. */
	public boolean present()
	{
		return legs.length != 0;
	}

	/** The leg {@code vessel} sails from {@code from} to {@code to}: the cheapest its parts allow; null if none. */
	Leg leg(SailingVessel vessel, SailingMooring from, SailingMooring to)
	{
		int parts = mask(vessel.areas());
		Leg best = null;
		for (Leg leg : legs[vessel.kind().ordinal()][from.id()][to.id()])
		{
			if ((leg.areas & ~parts) == 0 && (best == null || leg.cost < best.cost)) best = leg;
		}
		return best;
	}

	/** Whether {@code vessel} has a leg from {@code from} to any other mooring. */
	boolean hasLegs(SailingVessel vessel, SailingMooring from)
	{
		for (SailingMooring to : SailingMoorings.all())
		{
			if (to != from && leg(vessel, from, to) != null) return true;
		}
		return false;
	}

	/**
	 * The ticks {@code vessel} takes over {@code leg}: the line the fastest boat sailed, timed again by this boat's own
	 * moves. A run at full speed takes the least its moves take to go as far in open water, which for a slower boat is
	 * not in proportion to its top speed, as its headings round to different steps. A slowed run takes what it took, at
	 * the speed every boat slows to.
	 */
	static int ticks(Leg leg, SailingVessel vessel)
	{
		SailingMoves own = vessel.moves();
		double ticks = 0;
		for (int run : leg.runs)
		{
			int held = run >>> TICKS_SHIFT;
			if ((run & SLOW_BIT) != 0)
			{
				ticks += held;
				continue;
			}
			int move = move(run), steps = moves(run);
			ticks += own.openWaterTicks(steps * MOVES.dx(move), steps * MOVES.dy(move));
		}
		return (int) Math.ceil(ticks - 1e-9);
	}

	/** The boat's tile where it casts off and after every move along {@code leg}. */
	static int[] tiles(Leg leg)
	{
		int count = 1;
		for (int run : leg.runs) count += moves(run);
		int[] tiles = new int[count];
		int x = WorldPointUtil.unpackWorldX(leg.start), y = WorldPointUtil.unpackWorldY(leg.start);
		tiles[0] = leg.start;
		int at = 1;
		for (int run : leg.runs)
		{
			int move = move(run);
			for (int k = moves(run); k > 0; k--)
			{
				x += MOVES.dx(move);
				y += MOVES.dy(move);
				tiles[at++] = WorldPointUtil.packWorldPoint(x, y, 0);
			}
		}
		return tiles;
	}

	/** A run, as the legs store it. */
	public static int run(int heading, boolean slow, int ticks)
	{
		return ticks << TICKS_SHIFT | (slow ? SLOW_BIT : 0) | heading;
	}

	/** {@code areas} as a bit per {@link SeaArea}. */
	static int mask(Set<SeaArea> areas)
	{
		int mask = 0;
		for (SeaArea area : areas) mask |= 1 << area.ordinal();
		return mask;
	}

	// How many times a run makes its move
	private static int moves(int run)
	{
		int moveTicks = MOVES.ticks(move(run));
		return ((run >>> TICKS_SHIFT) + moveTicks - 1) / moveTicks;
	}

	// The move a run holds: its heading at full speed or slowed
	private static int move(int run)
	{
		return run & (SLOW_BIT | HEADING_MASK);
	}

	private static int unsigned(ByteBuffer in)
	{
		return Byte.toUnsignedInt(in.get());
	}

	private static int readVarint(ByteBuffer in)
	{
		int value = 0, shift = 0, b;
		do
		{
			b = unsigned(in);
			value |= (b & 0x7F) << shift;
			shift += 7;
		}
		while ((b & 0x80) != 0);
		return value;
	}
}
