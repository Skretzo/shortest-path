package shortestpath.pathfinder;

import java.io.*;
import java.util.*;
import java.util.zip.*;

import lombok.*;

import static net.runelite.api.Constants.REGION_SIZE;

import shortestpath.transport.ResourceLoader;

public class SplitFlagMap
{
	// Per-tile flag layout matching the collision-map dump format: flags 0/1
	// record whether the north/south and east/west edges are open for
	// movement; flags 2/3 mark those edges as structural boundaries written
	// by walls and doors rather than object footprints or tile-level blocks.
	public static final int FLAG_NORTH = 0;
	public static final int FLAG_EAST = 1;
	public static final int FLAG_WALL_NORTH = 2;
	public static final int FLAG_WALL_EAST = 3;
	private static final int FLAG_COUNT = 4;
	private static final int BITS_PER_PLANE = REGION_SIZE * REGION_SIZE * FLAG_COUNT;
	private static final int WORDS_PER_PLANE = BITS_PER_PLANE / Long.SIZE;
	private static final int REGION_MASK = REGION_SIZE - 1;

	@Getter
	private static RegionExtent regionExtents;

	private final byte[] regionMapPlaneCounts;
	// Every region's collision bits are packed into one shared word array instead of a separate
	// FlagMap + BitSet + long[] per region. regionWordOffset gives each region's start word, or -1
	// when the region has no collision data (issue #491).
	// The only layer read at runtime
	private static final String RUNTIME_LAYER = "sailing/";

	private final long[] flags;
	private final int[] regionWordOffset;
	private final int widthInclusive;
	// The zip's other entries, the layers, by name: each in a directory, such as sea/40_47
	private final Map<String, byte[]> layers;

	public SplitFlagMap(Map<Integer, byte[]> compressedRegions, Map<String, byte[]> layers)
	{
		this.layers = Map.copyOf(layers);
		widthInclusive = regionExtents.getWidth() + 1;
		final int heightInclusive = regionExtents.getHeight() + 1;
		final int regionCount = widthInclusive * heightInclusive;
		regionMapPlaneCounts = new byte[regionCount];
		regionWordOffset = new int[regionCount];
		Arrays.fill(regionWordOffset, -1);

		// First pass: decode each region and reserve it a slice of the shared word array.
		final Map<Integer, long[]> regionWords = new HashMap<>(compressedRegions.size());
		int totalWords = 0;
		for (Map.Entry<Integer, byte[]> entry : compressedRegions.entrySet())
		{
			final int index = getIndex(unpackX(entry.getKey()), unpackY(entry.getKey()));
			final BitSet bits = BitSet.valueOf(entry.getValue());
			// Same plane-count derivation the old FlagMap used.
			final int planeCount = (bits.size() + BITS_PER_PLANE - 1) / BITS_PER_PLANE;
			regionMapPlaneCounts[index] = (byte) planeCount;
			regionWordOffset[index] = totalWords;
			regionWords.put(index, bits.toLongArray());
			totalWords += planeCount * WORDS_PER_PLANE;
		}

		// Second pass: copy each region's words into its reserved slice (trailing zero words from
		// BitSet.toLongArray are left as the zero-filled remainder of the slice).
		flags = new long[totalWords];
		for (Map.Entry<Integer, long[]> entry : regionWords.entrySet())
		{
			final long[] words = entry.getValue();
			System.arraycopy(words, 0, flags, regionWordOffset[entry.getKey()], words.length);
		}
	}

	public static int unpackX(int position)
	{
		return position & 0xFFFF;
	}

	public static int unpackY(int position)
	{
		return (position >> 16) & 0xFFFF;
	}

	public static int packPosition(int x, int y)
	{
		return (x & 0xFFFF) | ((y & 0xFFFF) << 16);
	}

	/** The plugin's collision map, keeping only the layers read at runtime: the rest are inputs to the generated data. */
	public static SplitFlagMap fromResources()
	{
		return fromZip(ResourceLoader.collisionMap(), RUNTIME_LAYER);
	}

	/**
	 * The collision map in a zip like the plugin's collision-map.zip: an entry per region, named by its region
	 * coordinates, and layers of other data per tile in directories (see {@link #layers}).
	 */
	public static SplitFlagMap fromZip(InputStream zip)
	{
		return fromZip(zip, "");
	}

	// As above, keeping only the layer entries whose names start with layerPrefix
	private static SplitFlagMap fromZip(InputStream zip, String layerPrefix)
	{
		Map<Integer, byte[]> compressedRegions = new HashMap<>();
		Map<String, byte[]> layers = new HashMap<>();
		try (ZipInputStream in = new ZipInputStream(zip))
		{
			int minX = Integer.MAX_VALUE;
			int minY = Integer.MAX_VALUE;
			int maxX = 0;
			int maxY = 0;

			ZipEntry entry;
			while ((entry = in.getNextEntry()) != null)
			{
				if (entry.isDirectory()) continue;
				if (entry.getName().indexOf('/') >= 0)
				{
					if (entry.getName().startsWith(layerPrefix)) layers.put(entry.getName(), in.readAllBytes());
					continue;
				}
				String[] n = entry.getName().split("_");
				final int x = Integer.parseInt(n[0]);
				final int y = Integer.parseInt(n[1]);
				minX = Math.min(minX, x);
				minY = Math.min(minY, y);
				maxX = Math.max(maxX, x);
				maxY = Math.max(maxY, y);

				compressedRegions.put(SplitFlagMap.packPosition(x, y), in.readAllBytes());
			}

			regionExtents = new RegionExtent(minX, minY, maxX, maxY);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}

		if (RUNTIME_LAYER.equals(layerPrefix)) openWildernessDitch(compressedRegions);
		return new SplitFlagMap(compressedRegions, layers);
	}

	// The x runs along y 3520-3523 where the Wilderness Ditch can be jumped
	private static final int[][] WILDERNESS_DITCH_RUNS = {{2946, 2991}, {3042, 3122}, {3136, 3326}, {3329, 3340}};

	/**
	 * The Wilderness Ditch can be jumped anywhere along it, so it is walked like a door rather than
	 * crossed by hundreds of transports. Only the moves across it open: its sides stay shut, which
	 * also keeps diagonal moves out, so routes cross it straight as the jump does.
	 */
	private static void openWildernessDitch(Map<Integer, byte[]> regions)
	{
		for (int[] run : WILDERNESS_DITCH_RUNS)
		{
			for (int x = run[0]; x <= run[1]; x++)
			{
				for (int y = 3520; y <= 3522; y++) openWalkingEdge(regions, x, y, FLAG_NORTH);
			}
		}
		// The short north-south stretch west of Edgeville, jumped east-west
		for (int y = 3530; y <= 3533; y++)
		{
			for (int x = 2995; x <= 2997; x++) openWalkingEdge(regions, x, y, FLAG_EAST);
		}
	}

	private static void openWalkingEdge(Map<Integer, byte[]> regions, int x, int y, int flag)
	{
		byte[] region = regions.get(packPosition(x / REGION_SIZE, y / REGION_SIZE));
		int bit = ((y & REGION_MASK) * REGION_SIZE + (x & REGION_MASK)) * FLAG_COUNT + flag;
		if (region == null || bit / Byte.SIZE >= region.length) throw new IllegalStateException("no collision data at " + x + "," + y);
		region[bit / Byte.SIZE] |= (byte) (1 << (bit % Byte.SIZE));
	}

	/**
	 * The layer {@code directory}: its entries' contents by the rest of their names, such as {@code 40_47} for
	 * {@code sea/40_47}; empty if the map has none.
	 */
	public Map<String, byte[]> layers(String directory)
	{
		String prefix = directory + "/";
		Map<String, byte[]> found = new HashMap<>();
		for (Map.Entry<String, byte[]> entry : layers.entrySet())
		{
			if (entry.getKey().startsWith(prefix)) found.put(entry.getKey().substring(prefix.length()), entry.getValue());
		}
		return found;
	}

	public byte getRegionPlaneCounts(int index)
	{
		return regionMapPlaneCounts[index];
	}

	/**
	 * A 64-bit digest of the collision data: the region grid width, then, for every region that has
	 * data in ascending region order, its index, plane count and flag words. It does not depend on
	 * how the regions are laid out in the shared word array, so two maps decoded from the same
	 * regions agree. It is a change detector for derived data such as the routing component layer,
	 * not a cryptographic hash.
	 */
	public long fingerprint()
	{
		long hash = mix(0x243f6a8885a308d3L, widthInclusive);
		for (int index = 0; index < regionWordOffset.length; index++)
		{
			final int wordOffset = regionWordOffset[index];
			if (wordOffset < 0)
			{
				continue;
			}
			final int words = regionMapPlaneCounts[index] * WORDS_PER_PLANE;
			hash = mix(mix(hash, index), words);
			for (int word = 0; word < words; word++)
			{
				hash = mix(hash, flags[wordOffset + word]);
			}
		}
		return hash;
	}

	private static long mix(long hash, long value)
	{
		hash = (hash ^ value) * 0x9e3779b97f4a7c15L;
		return hash ^ (hash >>> 29);
	}

	public boolean get(int x, int y, int z, int flag)
	{
		final int index = getIndex(x / REGION_SIZE, y / REGION_SIZE);
		if (index < 0 || index >= regionWordOffset.length)
		{
			return false;
		}

		final int wordOffset = regionWordOffset[index];
		if (wordOffset < 0 || z < 0 || z >= regionMapPlaneCounts[index])
		{
			return false;
		}

		// SplitFlagMap routes (x, y) to the region that contains it, so the in-region coordinates
		// are simply the low REGION_SIZE bits; this matches the old FlagMap.index arithmetic.
		final int localBit = (z * REGION_SIZE * REGION_SIZE
			+ (y & REGION_MASK) * REGION_SIZE
			+ (x & REGION_MASK)) * FLAG_COUNT + flag;
		return (flags[wordOffset + (localBit >> 6)] >>> (localBit & 63) & 1L) != 0L;
	}

	private int getIndex(int regionX, int regionY)
	{
		return regionX - regionExtents.minX + (regionY - regionExtents.minY) * widthInclusive;
	}

	@RequiredArgsConstructor
	@Getter
	public static class RegionExtent
	{
		public final int minX, minY, maxX, maxY;

		public int getWidth()
		{
			return maxX - minX;
		}

		public int getHeight()
		{
			return maxY - minY;
		}

		/** How many regions the extent spans. */
		public int count()
		{
			return (getWidth() + 1) * (getHeight() + 1);
		}

		/** The index of region (regionX, regionY) among them, a row at a time from the south-west, or -1 outside. */
		public int index(int regionX, int regionY)
		{
			return regionX < minX || regionY < minY || regionX > maxX || regionY > maxY ? -1
				: regionX - minX + (regionY - minY) * (getWidth() + 1);
		}

		/** Index of tile (x, y) among every region's tiles, a region at a time; -1 off the map. */
		public int tileIndex(int x, int y)
		{
			int region = index(x / REGION_SIZE, y / REGION_SIZE);
			return region < 0 ? -1 : (region * REGION_SIZE + (y & REGION_MASK)) * REGION_SIZE + (x & REGION_MASK);
		}
	}
}
