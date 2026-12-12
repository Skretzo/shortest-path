package shortestpath.pathfinder.sailing;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static net.runelite.api.Constants.REGION_SIZE;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.*;
import shortestpath.sailing.SeaArea;

/**
 * Per-tile sailing data, from the collision map's {@value #LAYER} layer, which shortest-path-tooling's
 * {@code sailingData} task writes. The {@value #ENTRY} entry has a number per sea tile of plane 0, which packs:
 * <ul>
 * <li>bits 0-2, its area ({@link #areaCode}): 0 not sea, 1 open water, 2-6 a restricted {@link SeaArea};</li>
 * <li>bits 3-5, one per boat kind, whether a boat of that kind can be there: its hull is clear facing some heading, and
 * a boat of the kind with every part can sail there from a berth;</li>
 * <li>bits 6-8, one per kind, whether the tile is wide for it: its hull cannot touch anything from anywhere on the tile
 * or within half a tile of it, so a move whose line stays on wide tiles needs no hull check.</li>
 * </ul>
 * The sea is the sea water, by floor texture, reachable by open tile edges from the water round a berth. A route ends
 * aboard only at a target in it. Where a boat can get, and how soon at least, is worked out from these numbers as
 * needed ({@link SeaCells}). The layer's stored legs are read from it too ({@link #legs}). The {@value #INPUTS} entry fingerprints what the layer was built from.
 * <p>
 * The {@value #ENTRY} entry is the count of regions with sea, then per region its coordinates (two shorts) and one of:
 * <ul>
 * <li>{@code 0}, all its sea tiles one number: the number (an int) and a bit per tile, set where it is;</li>
 * <li>{@code 1}, a few numbers: how many (a byte), each (an int), then a byte per tile, its number's place among them
 * from 1, or 0;</li>
 * <li>{@code 2}, any: an int per tile.</li>
 * </ul>
 * It is decoded into an array per region on load, as the searches read it millions of times.
 */
public final class SeaFlags
{
	/** The collision map's sailing layer. */
	public static final String LAYER = "sailing";
	/** The layer's entries: the per-tile numbers, and the fingerprint of what they were built from. */
	public static final String ENTRY = "flags", INPUTS = "inputs";
	static final int AREA_BITS = 3, FITS_SHIFT = 3, WIDE_SHIFT = 6;

	private static final int REGION_SHIFT = Integer.numberOfTrailingZeros(REGION_SIZE);
	private static final int REGION_MASK = REGION_SIZE - 1, TILES = REGION_SIZE * REGION_SIZE;
	private static final int UNIFORM = 0, PALETTE = 1;
	private static final SeaArea[] AREAS = SeaArea.values();

	private static Object cachedMap;
	private static SeaFlags cached;

	private final boolean present;
	private final String inputs;
	// Each region's numbers, by region index; null for a region with no sea
	private final short[][] regions;
	private final SplitFlagMap.RegionExtent extent;
	// The map the flags are of, for checking a hull against it
	final CollisionMap map;
	// The legs' entry, read on first ask
	private final byte[] legData;
	private SailingLegs legs;

	private SeaFlags(CollisionMap map, byte[] data, byte[] inputs, byte[] legData)
	{
		this.map = map;
		this.legData = legData;
		this.inputs = inputs == null ? null : new String(inputs, StandardCharsets.UTF_8).trim();
		extent = map.regionExtent();
		regions = new short[extent.count()][];
		present = data != null;
		if (data == null) return;
		ByteBuffer in = ByteBuffer.wrap(data);
		for (int left = in.getInt(); left > 0; left--)
		{
			int region = extent.index(in.getShort(), in.getShort());
			short[] numbers = new short[TILES];
			int format = in.get();
			if (format == UNIFORM)
			{
				short number = (short) in.getInt();
				for (int i = 0; i < TILES; i += Byte.SIZE)
				{
					int bits = in.get();
					for (int b = 0; b < Byte.SIZE; b++) if ((bits & 1 << b) != 0) numbers[i + b] = number;
				}
			}
			else if (format == PALETTE)
			{
				int[] palette = new int[Byte.toUnsignedInt(in.get())];
				for (int p = 0; p < palette.length; p++) palette[p] = in.getInt();
				for (int i = 0; i < TILES; i++)
				{
					int place = Byte.toUnsignedInt(in.get());
					if (place != 0) numbers[i] = (short) palette[place - 1];
				}
			}
			else
			{
				for (int i = 0; i < TILES; i++) numbers[i] = (short) in.getInt();
			}
			if (region >= 0) regions[region] = numbers;
		}
	}

	/** The flags of {@code map}'s sailing layer, decoded once per collision data. */
	public static synchronized SeaFlags of(CollisionMap map)
	{
		if (cached == null || cachedMap != map.dataIdentity())
		{
			Map<String, byte[]> entries = map.layers(LAYER);
			cached = new SeaFlags(map, entries.get(ENTRY), entries.get(INPUTS), entries.get(SailingLegs.ENTRY));
			cachedMap = map.dataIdentity();
		}
		return cached;
	}

	/** The flags in {@code data}, for the data build before the layer is written. */
	static SeaFlags of(CollisionMap map, byte[] data)
	{
		return new SeaFlags(map, data, null, null);
	}

	/** The layer's stored legs between moorings. */
	public synchronized SailingLegs legs()
	{
		if (legs == null) legs = new SailingLegs(legData, SailingMoorings.all().size());
		return legs;
	}

	/** Whether the map has the layer. */
	public boolean present()
	{
		return present;
	}

	/** The fingerprint of what the layer was built from, or {@code null} without a layer. */
	public String inputs()
	{
		return inputs;
	}

	/** The area code of open water ({@code null}) or a restricted area. */
	static int areaCode(SeaArea area)
	{
		return area == null ? 1 : area.ordinal() + 2;
	}

	/** The box round every region with sea, in tiles: left, bottom, right, top. */
	int[] seaBox()
	{
		int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		for (int i = 0; i < regions.length; i++)
		{
			if (regions[i] == null) continue;
			int rx = extent.minX + i % (extent.getWidth() + 1), ry = extent.minY + i / (extent.getWidth() + 1);
			box[0] = Math.min(box[0], rx << REGION_SHIFT);
			box[1] = Math.min(box[1], ry << REGION_SHIFT);
			box[2] = Math.max(box[2], (rx << REGION_SHIFT) + REGION_MASK);
			box[3] = Math.max(box[3], (ry << REGION_SHIFT) + REGION_MASK);
		}
		return box;
	}

	/** The south-west tile of each region with sea, as {x, y}. */
	List<int[]> seaRegions()
	{
		List<int[]> bases = new ArrayList<>();
		for (int i = 0; i < regions.length; i++)
		{
			if (regions[i] == null) continue;
			int rx = extent.minX + i % (extent.getWidth() + 1), ry = extent.minY + i / (extent.getWidth() + 1);
			bases.add(new int[] {rx << REGION_SHIFT, ry << REGION_SHIFT});
		}
		return bases;
	}

	/** Whether {@code tile} is sea. */
	public boolean contains(int tile)
	{
		return number(tile) != 0;
	}

	/** The restricted area {@code tile} is in, or {@code null} for open water or land. */
	public SeaArea area(int tile)
	{
		int code = number(tile) & ((1 << AREA_BITS) - 1);
		return code < 2 ? null : AREAS[code - 2];
	}

	/**
	 * The tiles within docking range of {@code mooring}'s berth that {@code vessel} can be on. Boarding puts the boat on
	 * one of them; with none, the boat can't leave from there.
	 */
	public int[] castOff(SailingMooring mooring, SailingVessel vessel)
	{
		return Arrays.stream(mooring.dockingTiles()).filter(tile -> water(vessel, tile)).toArray();
	}

	/** Whether {@code vessel} can be on (x, y): its kind fits there and its parts allow the area. */
	boolean water(SailingVessel vessel, int x, int y)
	{
		int n = number(x, y);
		if ((n & 1 << (FITS_SHIFT + vessel.kind().ordinal())) == 0) return false;
		int code = n & ((1 << AREA_BITS) - 1);
		return code == 1 || code > 1 && vessel.canEnter(AREAS[code - 2]);
	}

	boolean water(SailingVessel vessel, int tile)
	{
		return WorldPointUtil.unpackWorldPlane(tile) == 0
			&& water(vessel, WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile));
	}

	/** Whether (x, y) is wide for {@code kind}. */
	boolean wide(SailingVessel.Kind kind, int x, int y)
	{
		return (number(x, y) & 1 << (WIDE_SHIFT + kind.ordinal())) != 0;
	}

	/** Whether every tile on the line from (x, y) by (dx, dy), sampled every half tile, is wide for {@code kind}. */
	boolean wideAlong(SailingVessel.Kind kind, int x, int y, int dx, int dy)
	{
		int samples = 2 * Math.max(Math.abs(dx), Math.abs(dy));
		for (int s = 0; s <= samples; s++)
		{
			if (!wide(kind, x + Math.round(dx * s / (float) samples), y + Math.round(dy * s / (float) samples))) return false;
		}
		return true;
	}

	private int number(int x, int y)
	{
		int region = extent.index(x >> REGION_SHIFT, y >> REGION_SHIFT);
		short[] numbers = region < 0 ? null : regions[region];
		return numbers == null ? 0 : numbers[(y & REGION_MASK) << REGION_SHIFT | (x & REGION_MASK)];
	}

	private int number(int tile)
	{
		return WorldPointUtil.unpackWorldPlane(tile) != 0 ? 0
			: number(WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile));
	}

}
