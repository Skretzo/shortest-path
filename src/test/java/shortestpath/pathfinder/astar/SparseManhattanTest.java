package shortestpath.pathfinder.astar;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.TransportAvailabilityFixture;

public class SparseManhattanTest
{
	private static final int A = WorldPointUtil.packWorldPoint(1000, 1000, 0);
	private static final int B = WorldPointUtil.packWorldPoint(1003, 1000, 0);
	private static final int C = WorldPointUtil.packWorldPoint(1003, 1004, 0);
	private static final int OTHER_PLANE = WorldPointUtil.packWorldPoint(1000, 1000, 1);
	private static final int TARGET = WorldPointUtil.packWorldPoint(1001, 1001, 0);

	@Test
	public void sparseSteinerLabelsMatchCliqueForSyntheticTarget() throws Exception
	{
		RoutingStatic stat = syntheticSparse();
		TargetOverlay target = AStarTesting.overlay(new SiteGraph(stat, emptyAccount()),
			attachments(A, OTHER_PLANE), TARGET);
		ReverseLabels sparse = ReverseLabels.computeSparse(target);
		ReverseLabels clique = ReverseLabelsOracle.computeClique(target);
		assertArrayEquals(ReverseLabelsOracle.labels(clique), ReverseLabelsOracle.labels(sparse));
		assertEquals(0, sparse.label(sparse.overlay().targetNode(0), BankVisitState.CARRIED));
	}

	@Test
	public void reducedGeneratorsMatchRawSeedsAndRetainOracle() throws Exception
	{
		RoutingStatic stat = syntheticSparse();
		TargetOverlay target = AStarTesting.overlay(new SiteGraph(stat, emptyAccount()),
			attachments(A, OTHER_PLANE), TARGET);
		ReverseLabels reverse = ReverseLabelsOracle.compute(target);
		PreparedHeuristic heuristic = PreparedHeuristic.prepare(target, reverse);
		for (int packed : new int[] {A, B, C, TARGET, OTHER_PLANE,
			WorldPointUtil.packWorldPoint(1002, 1002, 0)})
		{
			assertEquals(ReverseLabelsOracle.estimateRaw(heuristic, packed, BankVisitState.CARRIED, new int[] {0}),
				heuristic.estimate(packed, BankVisitState.CARRIED, new int[] {0}));
			assertEquals(ReverseLabelsOracle.estimateRaw(heuristic, packed, BankVisitState.BANKED, new int[] {0}),
				heuristic.estimate(packed, BankVisitState.BANKED, new int[] {0}));
		}
		assertEquals(4, ReverseLabelsOracle.generatorCount(heuristic));
	}

	@Test
	public void asymmetricTerminalLayersPreserveSteinerLabelsAndGeneratorProvenance() throws Exception
	{
		RoutingStatic stat = syntheticSparse();
		for (int[] masks : new int[][] {{2}, {2, 3}, {1, 2}})
		{
			int[] tiles = masks.length == 1 ? new int[] {TARGET} : new int[] {TARGET, C};
			TargetOverlay overlay = AStarTesting.overlay(new SiteGraph(stat, emptyAccount()),
				attachments(A, OTHER_PLANE), tiles, masks);
			ReverseLabels sparse = ReverseLabels.computeSparse(overlay);
			assertArrayEquals(ReverseLabelsOracle.labels(ReverseLabelsOracle.computeClique(overlay)), ReverseLabelsOracle.labels(sparse));
			PreparedHeuristic heuristic = PreparedHeuristic.prepare(overlay, sparse);
			for (int packed : new int[] {A, B, C, TARGET, OTHER_PLANE})
			{
				for (BankVisitState layer : BankVisitState.values())
				{
					for (int[] components : new int[][] {{0}, {1}, {0, 1}})
						assertEquals(ReverseLabelsOracle.estimateRaw(heuristic, packed, layer, components),
							heuristic.estimate(packed, layer, components));
				}
			}
		}
	}

	@Test
	public void emptyComponentsStayUnreachableBeforeAndAfterBanking() throws Exception
	{
		TargetOverlay target = AStarTesting.overlay(new SiteGraph(syntheticSparse(), emptyAccount()),
			attachments(A), TARGET);
		PreparedHeuristic heuristic = PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target));

		for (BankVisitState banked : BankVisitState.values())
		{
			assertNull(heuristic.generators[SiteGraph.stateId(1, banked)]);
			assertEquals(CostArithmetic.INF, heuristic.estimate(OTHER_PLANE, banked, new int[] {1}));
			assertEquals(1, heuristic.estimate(A, banked, new int[] {0}));
			assertEquals(0, heuristic.estimate(TARGET, banked, new int[] {0}));
		}
	}

	private static RoutingStatic syntheticSparse() throws Exception
	{
		int[] sites = {A, B, C, OTHER_PLANE};
		int[] offsets = {0, 1, 2, 3, 4}, components = {0, 0, 0, 1};
		SparseWalkingNetworkBuilder.Result network = SparseWalkingNetworkBuilder.build(sites, offsets, components);
		return RoutingStatic.takeOwnership(new int[] {A, OTHER_PLANE}, RoutingStaticTestFixture.components(0, 1), new byte[] {0, 0},
			new char[2], new char[2], sites, offsets, components, 2, new int[] {0, 3, 4},
			new int[] {0, 1, 2, 3}, new int[0], new int[0], new int[0], new int[0], network.originalCount,
			network.vertexCount, network.steinerCount, network.undirectedEdgeCount, network.adjacencyCount(),
			network.offsets, network.destinations, network.weights);
	}

	private static CollisionMap attachments(int... sites)
	{
		return new CollisionMap(null)
		{
			@Override public int[] ordinaryWalkingNeighbors(int packedPoint)
			{
				return sites.clone();
			}

			@Override public boolean isBlocked(int x, int y, int z)
			{
				return false;
			}
		};
	}

	private static PreparedRoutingAccount emptyAccount()
	{
		return PreparedRoutingAccount.compile(TransportAvailabilityFixture.of(), TransportAvailabilityFixture.of(),
			false, java.util.Set.of(), 0, java.util.Set.of(), 0, true, ignored -> 0);
	}
}
