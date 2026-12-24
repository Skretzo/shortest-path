package shortestpath.pathfinder.astar;

import java.io.IOException;
import shortestpath.WorldPointUtil;
import shortestpath.poh.PohService;

/** Tiny valid static routing data for account/site-graph tests. */
public final class RoutingStaticTestFixture
{
	public static final int A = WorldPointUtil.packWorldPoint(1000, 1000, 0);
	public static final int BANK = WorldPointUtil.packWorldPoint(1001, 1000, 0);
	public static final int C = WorldPointUtil.packWorldPoint(1002, 1000, 0);
	public static final int D = WorldPointUtil.packWorldPoint(1003, 1000, 0);
	public static final int POH_ORIGIN = WorldPointUtil.packWorldPoint(1900, 7048, 0);
	public static final int POH_LANDING = WorldPointUtil.packWorldPoint(PohService.POH_LANDING_X, PohService.POH_LANDING_Y, 0);
	public static final int T3_A = WorldPointUtil.packWorldPoint(1000, 1000, 0);
	public static final int T3_B = WorldPointUtil.packWorldPoint(1002, 1000, 0);
	public static final int T3_E = WorldPointUtil.packWorldPoint(1004, 1000, 0);
	public static final int T3_F = WorldPointUtil.packWorldPoint(1006, 1000, 0);
	public static final int T3_C = WorldPointUtil.packWorldPoint(1000, 1002, 0);
	public static final int T3_D = WorldPointUtil.packWorldPoint(1000, 1000, 1);
	public static final int T3_G = WorldPointUtil.packWorldPoint(1002, 1002, 0);
	public static final int T3_TARGET = WorldPointUtil.packWorldPoint(1001, 1001, 0);
	public static final int T3_SEARCH_0 = WorldPointUtil.packWorldPoint(1001, 1000, 0);
	public static final int T3_SEARCH_1 = WorldPointUtil.packWorldPoint(1001, 1002, 0);

	private RoutingStaticTestFixture()
	{
	}

	static char[] components(int... ids)
	{
		char[] components = new char[ids.length];
		for (int i = 0; i < ids.length; i++) components[i] = (char) ids[i];
		return components;
	}

	public static RoutingStatic create() throws Exception
	{
		int[] sites = {A, BANK, C, D, POH_ORIGIN, POH_LANDING};
		return withNetwork(new int[0], new char[0], new byte[0],
				sites, new int[] {0, 1, 2, 3, 4, 5, 6}, new int[] {0, 0, 0, 0, 0, 0}, 1, new int[] {BANK}, 0, 2);
	}

	public static RoutingStatic createT3() throws Exception
	{
		int[] sites = {T3_A, T3_B, T3_E, T3_F, T3_C, T3_G, T3_D};
		return withNetwork(new int[] {T3_SEARCH_0, T3_SEARCH_1}, RoutingStaticTestFixture.components(0, 1), new byte[] {0, 0},
				sites, new int[] {0, 1, 3, 4, 5, 6, 7, 8}, new int[] {0, 1, 2, 1, 2, 0, 0, 3}, 4, new int[] {T3_B});
	}

	public static RoutingStatic createT4Walking() throws Exception
	{
		int[] sites = {A, BANK, C, D};
		return withNetwork(new int[] {A, BANK, C}, RoutingStaticTestFixture.components(0, 0, 0), new byte[] {4, 68, 64},
				sites, new int[] {0, 1, 2, 3, 4}, new int[] {0, 0, 0, 0}, 1, new int[] {BANK});
	}

	/** Sites by their component offsets and ids, joined by the network without exact walks. */
	static RoutingStatic withNetwork(int[] searchTiles, char[] searchComponents, byte[] walkingMasks, int[] siteTiles,
		int[] siteComponentOffsets, int[] siteComponentIds, int routingComponentCount, int[] bankTiles, int... crossings)
	{
		RoutingStatic stat = new RoutingStatic(searchTiles, searchComponents, walkingMasks, routingComponentCount, siteTiles,
			split(siteComponentOffsets, siteComponentIds), bankTiles, crossings);
		stat.sparse = SparseWalkingNetworkBuilder.build(siteTiles, stat.componentSites, new int[routingComponentCount][]);
		return stat;
	}

	/** The network over sites given by their component offsets and ids, without exact walks. */
	static ReverseEdges network(int[] siteTiles, int[] siteComponentOffsets, int[] siteComponentIds)
	{
		return withNetwork(new int[0], new char[0], new byte[0], siteTiles, siteComponentOffsets, siteComponentIds, 2,
			new int[0]).sparse;
	}

	private static int[][] split(int[] offsets, int[] ids)
	{
		int[][] result = new int[offsets.length - 1][];
		for (int i = 0; i < result.length; i++) result[i] = java.util.Arrays.copyOfRange(ids, offsets[i], offsets[i + 1]);
		return result;
	}
}
