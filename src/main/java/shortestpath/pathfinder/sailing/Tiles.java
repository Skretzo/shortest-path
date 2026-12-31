package shortestpath.pathfinder.sailing;

import java.util.Arrays;
import shortestpath.WorldPointUtil;

/** Straight-line geometry between packed tiles, as sailing measures it: tile centres, on one plane. */
final class Tiles
{
	private Tiles()
	{
	}

	/** The straight-line distance between the centres of tiles {@code a} and {@code b}, in tiles. */
	static double distance(int a, int b)
	{
		return Math.sqrt(WorldPointUtil.distanceBetween2D(a, b, WorldPointUtil.EUCLIDEAN_SQUARED_DISTANCE_METRIC));
	}

	/** The tiles on {@code centre}'s plane whose centres are within {@code radius} tiles of its centre. */
	static int[] within(int centre, double radius)
	{
		return Arrays.stream(box(centre, (int) Math.ceil(radius))).filter(tile -> distance(tile, centre) <= radius).toArray();
	}

	/** The tiles at most {@code reach} tiles from {@code centre} along each axis. */
	static int[] box(int centre, int reach)
	{
		int side = 2 * reach + 1;
		int[] tiles = new int[side * side];
		for (int i = 0; i < tiles.length; i++) tiles[i] = WorldPointUtil.dxdy(centre, i % side - reach, i / side - reach);
		return tiles;
	}
}
