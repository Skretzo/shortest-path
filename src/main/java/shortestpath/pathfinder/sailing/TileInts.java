package shortestpath.pathfinder.sailing;

import java.util.Arrays;
import static net.runelite.api.Constants.REGION_SIZE;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.SplitFlagMap;

/** A number per tile of the map's plane 0, made a region at a time as tiles are written, for one search's costs. */
final class TileInts
{
	private static final int REGION_SHIFT = Integer.numberOfTrailingZeros(REGION_SIZE);
	private static final int REGION_MASK = REGION_SIZE - 1;

	private final SplitFlagMap.RegionExtent extent;
	private final int unset, offMap;
	private final int[][] pages;

	/**
	 * @param unset  what a tile holds until it is written
	 * @param offMap what a tile off the map, or off plane 0, always holds
	 */
	TileInts(SplitFlagMap.RegionExtent extent, int unset, int offMap)
	{
		this.extent = extent;
		this.unset = unset;
		this.offMap = offMap;
		pages = new int[(extent.getWidth() + 1) * (extent.getHeight() + 1)][];
	}

	int get(int tile)
	{
		return WorldPointUtil.unpackWorldPlane(tile) != 0 ? offMap
			: get(WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile));
	}

	/** Writes {@code tile}; a tile off the map or off plane 0 keeps holding what it holds. */
	void set(int tile, int value)
	{
		if (WorldPointUtil.unpackWorldPlane(tile) == 0)
			set(WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile), value);
	}

	/** {@link #get(int)} for tile (x, y) on plane 0. */
	int get(int x, int y)
	{
		int region = region(x, y);
		if (region < 0) return offMap;
		int[] page = pages[region];
		return page == null ? unset : page[index(x, y)];
	}

	/** {@link #set(int, int)} for tile (x, y) on plane 0. */
	void set(int x, int y, int value)
	{
		int region = region(x, y);
		if (region < 0) return;
		int[] page = pages[region];
		if (page == null)
		{
			page = new int[REGION_SIZE * REGION_SIZE];
			Arrays.fill(page, unset);
			pages[region] = page;
		}
		page[index(x, y)] = value;
	}

	// The page of (x, y), or -1 off the map
	private int region(int x, int y)
	{
		int regionX = (x >> REGION_SHIFT) - extent.getMinX(), regionY = (y >> REGION_SHIFT) - extent.getMinY();
		if (regionX < 0 || regionY < 0 || regionX > extent.getWidth() || regionY > extent.getHeight()) return -1;
		return regionX + regionY * (extent.getWidth() + 1);
	}

	private static int index(int x, int y)
	{
		return (y & REGION_MASK) << REGION_SHIFT | (x & REGION_MASK);
	}
}
