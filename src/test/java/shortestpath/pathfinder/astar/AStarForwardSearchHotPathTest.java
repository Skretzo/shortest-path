package shortestpath.pathfinder.astar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.TransportAvailabilityFixture;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;
import static shortestpath.pathfinder.astar.AStarForwardSearch.Counter.*;

public class AStarForwardSearchHotPathTest
{
	private static final int OUTSIDE = WorldPointUtil.packWorldPoint(3200, 3520, 0);
	private static final int TARGET = WorldPointUtil.packWorldPoint(3202, 3520, 0);
	private static final int DEEP_WILDERNESS = WorldPointUtil.packWorldPoint(3200, 3760, 0);

	@Test
	public void reconstructsWalkingRouteAcrossSearchPages() throws Exception
	{
		int[] corridor = new int[600];
		int[][] edges = new int[corridor.length - 1][2];
		Set<Integer> tiles = new java.util.HashSet<>();
		for (int i = 0; i < corridor.length; i++)
		{
			int row = i / 60;
			int x = (row & 1) == 0 ? i % 60 + 1 : 60 - i % 60;
			corridor[i] = WorldPointUtil.packWorldPoint(x, row + 1, 0);
			tiles.add(corridor[i]);
			if (i > 0) edges[i - 1] = new int[] {corridor[i - 1], corridor[i]};
		}
		SyntheticCollisionMap collision = new SyntheticCollisionMap(tiles,
			SyntheticCollisionMap.symmetricAdjacency(edges), 1);
		RoutingStatic stat = RoutingStaticBuilder.build(collision, Map.of(), Set.of(), new int[0],
			corridor[0]).routingStatic;
		TargetOverlay target = AStarTesting.overlay(new SiteGraph(stat, account()), collision,
			corridor[corridor.length - 1]);
		PreparedHeuristic heuristic = PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target));

		AStarForwardSearch.Result result = AStarTesting.search(target, heuristic, corridor[0]);

		assertTrue(result.reached());
		assertEquals(corridor.length - 1, result.cost());
		assertEquals(corridor.length, result.path().size());
		for (int i = 0; i < corridor.length; i++)
			assertEquals(corridor[i], result.path().get(i).getPackedPosition());
	}

	@Test
	public void nodeStatesAndReachableBankIndexesMatchTileData() throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.createT4Walking();
		TargetOverlay target = target(stat, account(), RoutingStaticTestFixture.C);
		PreparedHeuristic heuristic = PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target));
		for (int node = 0; node < stat.searchTileCount(); node++)
		{
			assertEquals(stat.searchIndex(stat.searchTile(node)) * 2,
				SiteGraph.stateId(node, BankVisitState.CARRIED));
			assertEquals(stat.searchIndex(stat.searchTile(node)) * 2 + 1,
				SiteGraph.stateId(node, BankVisitState.BANKED));
			assertEquals(isBankTile(stat, stat.searchTile(node)), stat.isBankNode(node));
			for (BankVisitState banked : BankVisitState.values())
				assertEquals(heuristic.estimate(stat.searchTile(node), banked,
					new int[] {stat.routingComponent(node)}), heuristic.estimateBaseNode(stat.searchTile(node),
					banked, stat.routingComponent(node)));
		}
	}

	@Test
	public void walkingAndLocalTransportKeepExactStatesCostsAndRoute() throws Exception
	{
		RoutingStatic walking = RoutingStaticTestFixture.createT4Walking();
		AStarForwardSearch.Result walked = search(walking, account(), RoutingStaticTestFixture.A,
			RoutingStaticTestFixture.C);
		assertEquals(2, walked.cost());
		assertEquals(List.of(RoutingStaticTestFixture.A, RoutingStaticTestFixture.BANK,
			RoutingStaticTestFixture.C), tiles(walked.path()));
		assertTrue(walked.counters().get(WALKING_PQ_PUSHES) > 0);

		RoutingStatic transported = RoutingStaticTestFixture.create();
		AStarForwardSearch.Result moved = search(transported,
			account(local(RoutingStaticTestFixture.A, RoutingStaticTestFixture.D, 7)),
			RoutingStaticTestFixture.A, RoutingStaticTestFixture.D);
		assertEquals(7, moved.cost());
		assertEquals(List.of(RoutingStaticTestFixture.A, RoutingStaticTestFixture.D), tiles(moved.path()));
		assertEquals(1, moved.counters().get(LOCAL_TRANSPORT_PQ_PUSHES));
	}

	@Test
	public void cancelledSearchKeepsTheRouteToTheClosestPoppedTile() throws Exception
	{
		TargetOverlay target = target(RoutingStaticTestFixture.createT4Walking(), account(), RoutingStaticTestFixture.C);
		PreparedHeuristic heuristic = PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target));
		int[] checks = {0};

		AStarForwardSearch.Result result = AStarTesting.search(target, heuristic, RoutingStaticTestFixture.A,
			() -> ++checks[0] >= 3, true, 1, SearchRestrictions.none(), AStarTesting.NO_PROGRESS);

		assertFalse(result.reached());
		assertEquals(List.of(RoutingStaticTestFixture.A, RoutingStaticTestFixture.BANK), tiles(result.path()));
		assertEquals(1, result.cost());
	}

	@Test
	public void entersBlockedTransportOriginsInEachCardinalDirection() throws Exception
	{
		int start = WorldPointUtil.packWorldPoint(10, 10, 0);
		int destination = WorldPointUtil.packWorldPoint(40, 40, 0);
		int[] origins = {WorldPointUtil.packWorldPoint(9, 10, 0), WorldPointUtil.packWorldPoint(11, 10, 0),
			WorldPointUtil.packWorldPoint(10, 9, 0), WorldPointUtil.packWorldPoint(10, 11, 0)};
		for (int origin : origins)
		{
			Set<Integer> walkable = Set.of(start, destination);
			SyntheticCollisionMap collision = new SyntheticCollisionMap(walkable,
				SyntheticCollisionMap.withStubEdges(walkable, Map.of(origin, new int[] {start}), 0, 1), 1);
			Transport transport = local(origin, destination, 3);
			RoutingStatic stat = RoutingStaticBuilder.build(collision, Map.of(origin, Set.of(transport)),
				Set.of(), new int[0], start).routingStatic;
			TargetOverlay target = AStarTesting.overlay(new SiteGraph(stat, account(transport)), collision, destination);

			AStarForwardSearch.Result result = AStarTesting.search(target,
				PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target)), start);

			assertTrue(result.reached());
			assertEquals(4, result.cost());
			assertEquals(List.of(start, origin, destination), tiles(result.path()));
		}
	}

	/** A tile whose mask opens the diagonals to rows without a search tile: its node plus one must not become node 0. */
	@Test
	public void diagonalStepsOntoAMissingRowLeadNowhere() throws Exception
	{
		int first = RoutingStaticTestFixture.A, start = RoutingStaticTestFixture.C;
		for (int mask : new int[] {2, 8, 32, 128})
		{
			RoutingStatic stat = RoutingStaticTestFixture.withNetwork(new int[] {first, start}, new char[2],
				new byte[] {0, (byte) mask}, new int[] {first, start}, new int[] {0, 1, 2}, new int[] {0, 0}, 1, new int[0]);

			AStarForwardSearch.Result result = search(stat, account(), start, first);

			assertFalse("mask " + mask, result.reached());
			assertEquals(List.of(start), tiles(result.path()));
		}
	}

	@Test
	public void unreachableTargetKeepsTheRouteToTheClosestReachableTile() throws Exception
	{
		AStarForwardSearch.Result result = search(RoutingStaticTestFixture.createT4Walking(), account(),
			RoutingStaticTestFixture.A, RoutingStaticTestFixture.D);

		assertFalse(result.reached());
		assertEquals(List.of(RoutingStaticTestFixture.A, RoutingStaticTestFixture.BANK, RoutingStaticTestFixture.C),
			tiles(result.path()));
		assertEquals(2, result.cost());
	}

	@Test
	public void restrictedStartUsesCapThenNormalHeuristicAfterGlobalActivation() throws Exception
	{
		RoutingStatic stat = wildernessStatic();
		PreparedRoutingAccount account = account(local(DEEP_WILDERNESS, OUTSIDE, 5), global(TARGET, 1));
		TargetOverlay target = target(stat, account, TARGET);
		PreparedHeuristic heuristic = PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target));

		AStarForwardSearch.Result oracle = AStarTesting.search(target, heuristic, DEEP_WILDERNESS, () -> false, false, 1, SearchRestrictions.none(), AStarTesting.NO_PROGRESS);
		AStarForwardSearch.Result result = AStarTesting.search(target, heuristic, DEEP_WILDERNESS, () -> false, true, 1, SearchRestrictions.none(), AStarTesting.NO_PROGRESS);

		assertEquals(oracle.cost(), result.cost());
		assertEquals(6, result.cost());
		assertEquals(List.of(DEEP_WILDERNESS, OUTSIDE, TARGET), tiles(result.path()));
		assertEquals("OVER_30", result.counters().initialCapability());
		assertFalse(result.counters().normalHeuristicEnabledAtStart());
		assertTrue(result.counters().get(RESTRICTED_HEURISTIC_STATES) > 0);
		assertTrue(result.counters().get(NORMAL_HEURISTIC_STATES) > 0);
	}

	@Test
	public void wildernessPositionDoesNotDisableHeuristicWhenAccountHasNoGlobals() throws Exception
	{
		RoutingStatic stat = wildernessStatic();
		AStarForwardSearch.Result result = search(stat, account(local(DEEP_WILDERNESS, TARGET, 4)),
			DEEP_WILDERNESS, TARGET);

		assertEquals(4, result.cost());
		assertTrue(result.counters().normalHeuristicEnabledAtStart());
		assertEquals(0, result.counters().get(RESTRICTED_HEURISTIC_STATES));
		assertTrue(result.counters().get(NORMAL_HEURISTIC_STATES) > 0);
	}

	private static boolean isBankTile(RoutingStatic stat, int tile)
	{
		for (int i = 0; i < AStarTesting.banks(stat).length; i++)
			if (AStarTesting.banks(stat)[i] == tile) return true;
		return false;
	}

	private static List<Integer> tiles(List<PathStep> path)
	{
		return path.stream().map(PathStep::getPackedPosition).collect(java.util.stream.Collectors.toList());
	}

	private static AStarForwardSearch.Result search(RoutingStatic stat, PreparedRoutingAccount account,
		int start, int destination)
	{
		TargetOverlay target = target(stat, account, destination);
		return AStarTesting.search(target, PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target)), start);
	}

	private static TargetOverlay target(RoutingStatic stat, PreparedRoutingAccount account, int destination)
	{
		return AStarTesting.overlay(new SiteGraph(stat, account), emptyCollision(), destination);
	}

	private static PreparedRoutingAccount account(Transport... transports)
	{
		return new PreparedRoutingAccount(TransportAvailabilityFixture.of(transports),
			TransportAvailabilityFixture.of(), false, java.util.Set.of(), 0, java.util.Set.of(), 0, ignored -> 0);
	}

	private static Transport local(int origin, int destination, int cost)
	{
		return new Transport.TransportBuilder().origin(origin).destination(destination)
			.type(TransportType.TRANSPORT).duration(cost).build();
	}

	private static Transport global(int destination, int cost)
	{
		return new Transport.TransportBuilder().destination(destination)
			.type(TransportType.TELEPORTATION_ITEM).duration(cost).maxWildernessLevel(0).build();
	}

	private static RoutingStatic wildernessStatic() throws Exception
	{
		return RoutingStaticTestFixture.withNetwork(new int[0], new char[0], new byte[0],
				new int[] {OUTSIDE, TARGET, DEEP_WILDERNESS}, new int[] {0, 1, 2, 3}, new int[] {0, 0, 0}, 1, new int[0]);
	}

	private static CollisionMap emptyCollision()
	{
		return new CollisionMap(null)
		{
			@Override public int[] ordinaryWalkingNeighbors(int packedPoint)
			{ return new int[0];
			}
			@Override public boolean isBlocked(int x, int y, int z)
			{ return false;
			}
		};
	}
}
