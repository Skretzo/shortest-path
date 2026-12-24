package shortestpath.pathfinder.astar;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.util.stream.IntStream;
import org.junit.Test;

public class RoutingStaticOwnershipTest
{
	private static RoutingStatic of(int[] tiles, int[] sites, int[] banks)
	{
		return RoutingStaticTestFixture.withNetwork(tiles, new char[tiles.length], new byte[tiles.length], sites,
			IntStream.rangeClosed(0, sites.length).toArray(), new int[sites.length], 1, banks);
	}

	@Test
	public void componentSitesReverseTheSitesComponents()
	{
		RoutingStatic stat = of(new int[] {10, 11}, new int[] {10, 11}, new int[] {11});
		assertArrayEquals(new int[] {0}, stat.siteComponents(0));
		assertArrayEquals(new int[] {0, 1}, stat.componentSites(0));
	}

	@Test
	public void neighbourOffsetsHandleAbsentAndLargestRowDistance()
	{
		// The tiles of a full row and the one north of its first: y is bit 15 on
		RoutingStatic stat = of(IntStream.rangeClosed(0, 32768).toArray(), new int[] {0}, new int[0]);
		assertEquals(32768, stat.northNode(0));
		assertEquals(0, stat.southNode(32768));
		assertEquals(-1, stat.northNode(1));
		assertEquals(-1, stat.southNode(0));
	}

	@Test
	public void bankBitsKeepWordBoundariesAndLastPartialWord()
	{
		int[] banks = {0, 63, 64, 129};
		RoutingStatic stat = of(IntStream.range(0, 130).toArray(), banks, banks);
		for (int i = 0; i < 130; i++)
			assertEquals(i == 0 || i == 63 || i == 64 || i == 129, stat.isBankNode(i));
		assertFalse(of(new int[] {10, 11}, new int[] {10}, new int[0]).isBankNode(0));
	}
}
