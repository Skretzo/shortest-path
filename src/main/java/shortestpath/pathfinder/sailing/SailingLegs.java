package shortestpath.pathfinder.sailing;

import java.io.*;
import java.util.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.sailing.BoatSpeed;
import shortestpath.sailing.SeaArea;

/**
 * The stored legs between moorings, from the collision map's sailing layer ({@value #ENTRY}). shortest-path-tooling's
 * {@code sailingData} task sails them, steering the boat a heading a tick with its hull clear, at the fastest hull
 * speed. A slower boat follows
 * the same line, taking longer in proportion.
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
	private static final int HEADINGS = 16, HEADING_MASK = HEADINGS - 1, SLOW_BIT = 1 << 4, TICKS_SHIFT = 5;
	private static final Leg[] NONE = new Leg[0];
	// A tick weighs this many units of turning, as the search that sailed the legs weighed them
	private static final int TURNING_PER_TICK = 4;
	private static final SailingMoves FULL = SailingMoves.forSpeed(BoatSpeed.tilesPerTick(BoatSpeed.FASTEST));
	private static final SailingMoves MOVES = FULL.withSlow();

	private static Object cachedMap;
	private static SailingLegs cached;

	/** A stored leg. */
	static final class Leg
	{
		final int from, to, ticks, areas, start, heading;
		final int[] runs;
		/** Ticks and turning, weighed as the search that sailed it weighed them. */
		final int cost;

		Leg(int from, int to, int ticks, int areas, int start, int heading, int[] runs)
		{
			this.from = from;
			this.to = to;
			this.ticks = ticks;
			this.areas = areas;
			this.start = start;
			this.heading = heading;
			this.runs = runs;
			int turning = 0, facing = heading;
			for (int run : runs)
			{
				int turn = Math.abs((run & HEADING_MASK) - facing);
				turn = Math.min(turn, HEADINGS - turn);
				turning += turn * turn;
				facing = run & HEADING_MASK;
			}
			cost = ticks * TURNING_PER_TICK + turning;
		}
	}

	/** A leg replayed move by move: the boat's tile, heading and ticks sailed, at the start and after each move. */
	static final class Replay
	{
		final Leg leg;
		final int[] tiles, headings, ticks;

		Replay(Leg leg, int[] tiles, int[] headings, int[] ticks)
		{
			this.leg = leg;
			this.tiles = tiles;
			this.headings = headings;
			this.ticks = ticks;
		}
	}

	// By kind, then by mooring ids: every leg from one to the other
	private final Map<SailingVessel.Kind, Leg[][][]> legs = new EnumMap<>(SailingVessel.Kind.class);

	private SailingLegs(byte[] data, int moorings)
	{
		if (data == null) return;
		List<SailingMooring> byId = SailingMoorings.all();
		try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data)))
		{
			int kinds = in.readUnsignedByte();
			for (int k = 0; k < kinds; k++)
			{
				SailingVessel.Kind kind = SailingVessel.Kind.values()[in.readUnsignedByte()];
				Leg[][][] all = new Leg[moorings][moorings][];
				for (Leg[][] from : all) Arrays.fill(from, NONE);
				int count = in.readInt();
				for (int l = 0; l < count; l++)
				{
					int from = in.readUnsignedByte(), to = in.readUnsignedByte();
					int ticks = in.readUnsignedShort(), areas = in.readUnsignedByte();
					int berth = byId.get(from).berthTile();
					int start = WorldPointUtil.packWorldPoint(
						WorldPointUtil.unpackWorldX(berth) + in.readUnsignedByte() - SailingMooring.DOCKING_RANGE,
						WorldPointUtil.unpackWorldY(berth) + in.readUnsignedByte() - SailingMooring.DOCKING_RANGE, 0);
					int heading = in.readUnsignedByte();
					int[] runs = new int[readVarint(in)];
					for (int r = 0; r < runs.length; r++) runs[r] = readVarint(in);
					Leg[] pair = Arrays.copyOf(all[from][to], all[from][to].length + 1);
					pair[pair.length - 1] = new Leg(from, to, ticks, areas, start, heading, runs);
					all[from][to] = pair;
				}
				legs.put(kind, all);
			}
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("sailing legs are malformed", e);
		}
	}

	/** The legs of {@code map}'s sailing layer, read once per collision data. */
	public static synchronized SailingLegs of(CollisionMap map)
	{
		if (cached == null || cachedMap != map.dataIdentity())
		{
			cached = new SailingLegs(map.layers(SeaFlags.LAYER).get(ENTRY), SailingMoorings.all().size());
			cachedMap = map.dataIdentity();
		}
		return cached;
	}

	/** Whether the map has the legs. */
	public boolean present()
	{
		return !legs.isEmpty();
	}

	/** The leg {@code vessel} sails from {@code from} to {@code to}: the cheapest its parts allow; null if none. */
	Leg leg(SailingVessel vessel, SailingMooring from, SailingMooring to)
	{
		Leg[][][] all = legs.get(vessel.kind());
		if (all == null) return null;
		int parts = mask(vessel.areas());
		Leg best = null;
		for (Leg leg : all[from.id()][to.id()])
		{
			if ((leg.areas & ~parts) == 0 && (best == null || leg.cost < best.cost)) best = leg;
		}
		return best;
	}

	/** Where {@code vessel} casts off from {@code from}: the start of its first leg from there; -1 if it has none. */
	int launch(SailingVessel vessel, SailingMooring from)
	{
		for (SailingMooring to : SailingMoorings.all())
		{
			Leg leg = to == from ? null : leg(vessel, from, to);
			if (leg != null) return leg.start;
		}
		return -1;
	}

	/** The ticks {@code vessel} takes over {@code leg}: the leg's ticks scaled by the fastest speed over its own. */
	static int ticks(Leg leg, SailingVessel vessel)
	{
		return (int) Math.ceil(leg.ticks * FULL.topSpeed() / vessel.moves().topSpeed());
	}

	/** {@code leg} replayed move by move. */
	static Replay replay(Leg leg)
	{
		int count = 1;
		for (int run : leg.runs)
		{
			int moveTicks = MOVES.ticks(move(run));
			count += ((run >>> TICKS_SHIFT) + moveTicks - 1) / moveTicks;
		}
		int[] tiles = new int[count], headings = new int[count], ticks = new int[count];
		int x = WorldPointUtil.unpackWorldX(leg.start), y = WorldPointUtil.unpackWorldY(leg.start);
		tiles[0] = leg.start;
		headings[0] = leg.heading;
		int at = 1, sailed = 0;
		for (int run : leg.runs)
		{
			int move = move(run), moveTicks = MOVES.ticks(move);
			for (int t = 0; t < run >>> TICKS_SHIFT; t += moveTicks)
			{
				x += MOVES.dx(move);
				y += MOVES.dy(move);
				sailed += moveTicks;
				tiles[at] = WorldPointUtil.packWorldPoint(x, y, 0);
				headings[at] = run & HEADING_MASK;
				ticks[at++] = sailed;
			}
		}
		return new Replay(leg, tiles, headings, ticks);
	}

	/** The boat's tile where it casts off and after every move along {@code leg}. */
	static int[] tiles(Leg leg)
	{
		return replay(leg).tiles;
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

	// The move a run holds: its heading at full speed or slowed
	private static int move(int run)
	{
		int heading = run & HEADING_MASK;
		boolean slow = (run & SLOW_BIT) != 0;
		for (int m = 0; m < MOVES.size(); m++)
		{
			if (MOVES.heading(m) == heading && (m >= FULL.size()) == slow) return m;
		}
		throw new IllegalStateException("no move for run " + run);
	}

	private static int readVarint(DataInputStream in) throws IOException
	{
		int value = 0, shift = 0, b;
		do
		{
			b = in.readUnsignedByte();
			value |= (b & 0x7F) << shift;
			shift += 7;
		}
		while ((b & 0x80) != 0);
		return value;
	}
}
