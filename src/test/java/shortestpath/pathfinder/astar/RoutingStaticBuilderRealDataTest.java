package shortestpath.pathfinder.astar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import org.junit.BeforeClass;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.SplitFlagMap;
import shortestpath.transport.ResourceLoader;
import shortestpath.transport.Transport;

/**
 * Real-data coverage for {@link RoutingStaticBuilder}: derivation succeeds on the committed
 * collision map, the plugin's transports and banks, and the committed {@code routing-cuts.bin},
 * and every {@link RoutingStatic} invariant holds.
 */
public class RoutingStaticBuilderRealDataTest
{
	private static CollisionMap collision;
	private static RoutingStaticBuilder.Result result;

	@BeforeClass
	public static void buildOnce() throws Exception
	{
		collision = new CollisionMap(SplitFlagMap.fromResources());
		Map<Integer, Set<Transport>> transports = ResourceLoader.transports();
		Set<Integer> banks = ResourceLoader.destinations().get("bank");
		int[] cuts = RoutingCuts.loadFromResources().pairs();
		result = RoutingStaticBuilder.build(collision, transports, banks, cuts);
		System.out.println("real-data build: " + result.diagnostics);
	}

	@Test
	public void buildsSuccessfullyWithPlausibleCounts()
	{
		RoutingStatic mine = result.routingStatic;
		// RoutingStatic.takeOwnership() already validated every structural invariant inside build().
		assertTrue("search tile count should be substantial", mine.searchTileCount() > 1_000_000);
		assertTrue("site count should be substantial", mine.siteCount() > 1_000);
		assertTrue("at least one reachable bank", mine.reachableBankCount() > 0);
		assertTrue("routing component count should exceed 1", mine.routingComponentCount() > 1);
	}

	@Test
	public void windingDungeonSitesAreJoinedByTheirWalk()
	{
		// The Ice Queen's Lair tunnel: its two ends are 30 tiles apart but about 185 on foot.
		RoutingStatic mine = result.routingStatic;
		int west = mine.siteIndex(WorldPointUtil.packWorldPoint(2827, 9909, 0));
		int east = mine.siteIndex(WorldPointUtil.packWorldPoint(2857, 9918, 0));
		assertTrue(west >= 0 && east >= 0);
		int component = mine.siteComponents(west)[0];
		assertTrue(mine.exactWalks().isExact(component));
		int[] sites = mine.componentSites(component);
		int[][] table = ExactWalks.pairDistances(mine, component);
		int walk = table[Arrays.binarySearch(sites, west)][Arrays.binarySearch(sites, east)];
		assertTrue("walk " + walk, walk > 3 * 30 && walk < CostArithmetic.INF);
		assertTrue(result.diagnostics.exactComponentCount > 500);
	}

	@Test
	public void mostCommittedCutsStillSeparateComponents()
	{
		// Cuts may lag behind collision map updates; dropped ones only cost performance.
		assertTrue(result.diagnostics.inputCutCount > 0);
		assertTrue("most cuts should still be valid separating crossings on the current map",
			result.diagnostics.crossingCount > result.diagnostics.inputCutCount / 2);
	}

	@Test
	public void reachableBankIndexesExactlyMatchTheDerivedList()
	{
		RoutingStatic mine = result.routingStatic;
		int expectedNodes = 0;
		for (int i = 0; i < mine.reachableBankCount(); i++)
		{
			int tile = mine.reachableBankTile(i);
			assertTrue(mine.isBankSite(mine.siteIndex(tile)));
			int node = mine.searchIndex(tile);
			if (node >= 0)
			{
				assertTrue(mine.isBankNode(node));
				expectedNodes++;
			}
		}
		int actualNodes = 0;
		for (int node = 0; node < mine.searchTileCount(); node++)
		{
			if (mine.isBankNode(node))
			{
				actualNodes++;
			}
		}
		int actualSites = 0;
		for (int site = 0; site < mine.siteCount(); site++)
		{
			if (mine.isBankSite(site))
			{
				actualSites++;
			}
		}
		assertEquals(expectedNodes, actualNodes);
		assertEquals(mine.reachableBankCount(), actualSites);
	}

	@Test
	public void everyWalkingStepLandsOnTheAdjacentTile()
	{
		RoutingStatic mine = result.routingStatic;
		int[] dx = {0, 1, 1, 1, 0, -1, -1, -1};
		int[] dy = {1, 1, 0, -1, -1, -1, 0, 1};
		int mismatches = 0;
		StringBuilder examples = new StringBuilder();
		for (int node = 0; node < mine.searchTileCount(); node++)
		{
			int tile = mine.searchTile(node);
			for (int bit = 0; bit < 8; bit++)
			{
				if ((mine.walkingMask(node) & (1 << bit)) == 0) continue;
				int next = mine.walkSuccessor(node, bit);
				// The search skips a step without a tile.
				if (next < 0 || next >= mine.searchTileCount()) continue;
				int expected = WorldPointUtil.packWorldPoint(WorldPointUtil.unpackWorldX(tile) + dx[bit],
					WorldPointUtil.unpackWorldY(tile) + dy[bit], WorldPointUtil.unpackWorldPlane(tile));
				if (mine.searchTile(next) != expected && mismatches++ < 3)
				{
					examples.append(' ').append(describe(tile)).append(" -> ").append(describe(mine.searchTile(next)));
				}
			}
		}
		assertEquals("steps onto another tile:" + examples, 0, mismatches);
	}

	private static String describe(int tile)
	{
		return WorldPointUtil.unpackWorldX(tile) + "/" + WorldPointUtil.unpackWorldY(tile) + "/"
			+ WorldPointUtil.unpackWorldPlane(tile);
	}

	@Test
	public void siteAttachmentsMatchCollisionDerivedAttachments()
	{
		RoutingStatic mine = result.routingStatic;
		int mismatches = 0;
		StringBuilder examples = new StringBuilder();
		for (int site = 0; site < mine.siteCount(); site++)
		{
			int[] expected = mine.siteComponents(site);
			int[] actual = mine.attachments(mine.siteTile(site), collision);
			Arrays.sort(expected);
			Arrays.sort(actual);
			if (!Arrays.equals(expected, actual) && mismatches++ < 3)
			{
				examples.append(" site ").append(site).append(" expected=").append(Arrays.toString(expected))
					.append(" actual=").append(Arrays.toString(actual));
			}
		}
		assertEquals(examples.toString(), 0, mismatches);
	}
}
