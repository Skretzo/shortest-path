package shortestpath.pathfinder.sailing;

import java.nio.charset.StandardCharsets;
import java.util.*;
import static net.runelite.api.Constants.REGION_SIZE;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.*;
import shortestpath.sailing.SeaArea;

/**
 * Per-tile sailing data, from the collision map's {@value #LAYER} layer, which shortest-path-tooling's
 * {@code sailingData} task writes. The {@value #ENTRY} entry is a {@link TileLayer} whose number for a tile packs:
 * <ul>
 * <li>bits 0-2, its area ({@link #areaCode}): 0 not sea, 1 open water, 2-6 a restricted {@link SeaArea};</li>
 * <li>bits 3-5, one per boat kind, whether a boat of that kind can be there: its hull is clear facing some heading, and
 * a boat of the kind with every part can sail there from a berth;</li>
 * <li>bits 6-8, one per kind, whether the tile is wide for it: its hull cannot touch anything from anywhere on the tile
 * or within half a tile of it, so a move whose line stays on wide tiles needs no hull check.</li>
 * </ul>
 * The sea is the sea water, by floor texture, reachable by open tile edges from the water round a berth. A route ends
 * aboard only at a target in it. The {@value #INPUTS} entry fingerprints what the layer was built from.
 * <p>
 * The layer is decoded into an array per region on load, as the searches read it millions of times.
 */
public final class SeaFlags
{
	/** The collision map's sailing layer. */
	public static final String LAYER = "sailing";
	/** The layer's entries: the per-tile numbers, and the fingerprint of what they were built from. */
	public static final String ENTRY = "flags", INPUTS = "inputs";
	public static final int AREA_BITS = 3, FITS_SHIFT = 3, WIDE_SHIFT = 6;

	private static final int REGION_SHIFT = Integer.numberOfTrailingZeros(REGION_SIZE);
	private static final int REGION_MASK = REGION_SIZE - 1;
	private static final SeaArea[] AREAS = SeaArea.values();

	private static Object cachedMap;
	private static SeaFlags cached;

	private final boolean present;
	private final String inputs;
	// Each region's numbers, by region index; null for a region with no sea
	private final short[][] regions;
	private final int minRegionX, minRegionY, regionsAcross, regionsDown;

	private SeaFlags(CollisionMap map, byte[] data, byte[] inputs)
	{
		this.inputs = inputs == null ? null : new String(inputs, StandardCharsets.UTF_8).trim();
		SplitFlagMap.RegionExtent extent = map.regionExtent();
		minRegionX = extent.getMinX();
		minRegionY = extent.getMinY();
		regionsAcross = extent.getWidth() + 1;
		regionsDown = extent.getHeight() + 1;
		int count = regionsAcross * regionsDown;
		regions = new short[count][];
		present = data != null;
		if (data == null) return;
		TileLayer layer = new TileLayer(data, 0, count, this::regionIndex);
		for (int region = 0; region < count; region++)
		{
			if (!layer.has(region)) continue;
			short[] numbers = new short[REGION_SIZE * REGION_SIZE];
			for (int i = 0; i < numbers.length; i++) numbers[i] = (short) layer.get(region, i);
			regions[region] = numbers;
		}
	}

	/** The flags of {@code map}'s sailing layer, decoded once per collision data. */
	public static synchronized SeaFlags of(CollisionMap map)
	{
		if (cached == null || cachedMap != map.dataIdentity())
		{
			Map<String, byte[]> entries = map.layers(LAYER);
			cached = new SeaFlags(map, entries.get(ENTRY), entries.get(INPUTS));
			cachedMap = map.dataIdentity();
		}
		return cached;
	}

	/** The flags in {@code data}, for the data build before the layer is written. */
	static SeaFlags of(CollisionMap map, byte[] data)
	{
		return new SeaFlags(map, data, null);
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
	public static int areaCode(SeaArea area)
	{
		return area == null ? 1 : area.ordinal() + 2;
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
		int rx = (x >> REGION_SHIFT) - minRegionX, ry = (y >> REGION_SHIFT) - minRegionY;
		if (rx < 0 || ry < 0 || rx >= regionsAcross || ry >= regionsDown) return 0;
		short[] numbers = regions[rx + ry * regionsAcross];
		return numbers == null ? 0 : numbers[(y & REGION_MASK) << REGION_SHIFT | (x & REGION_MASK)];
	}

	private int number(int tile)
	{
		return WorldPointUtil.unpackWorldPlane(tile) != 0 ? 0
			: number(WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile));
	}

	private int regionIndex(int regionX, int regionY)
	{
		int rx = regionX - minRegionX, ry = regionY - minRegionY;
		return rx < 0 || ry < 0 || rx >= regionsAcross || ry >= regionsDown ? -1 : rx + ry * regionsAcross;
	}
}
