package shortestpath.pathfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.List;
import org.junit.Test;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import shortestpath.pathfinder.astar.AStarTesting;
import shortestpath.pathfinder.astar.AStarForwardSearch;
import shortestpath.pathfinder.astar.PreparedHeuristic;
import shortestpath.pathfinder.astar.PreparedRoutingAccount;
import shortestpath.pathfinder.astar.ReverseLabelsOracle;
import shortestpath.pathfinder.astar.RoutingStatic;
import shortestpath.pathfinder.astar.RoutingStaticTestFixture;
import shortestpath.pathfinder.astar.SearchRestrictions;
import shortestpath.pathfinder.astar.SiteGraph;
import shortestpath.pathfinder.astar.TargetOverlay;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;
import static shortestpath.pathfinder.astar.AStarForwardSearch.Counter.*;

public class AStarPathfinderTest
{
	@Test
	public void blockedTargetDoesNotKeepAnUnreachableSnappedGoalHeuristicFinite() throws Exception
	{
		AStarPathfinder search = blockedTargetSearch();
		search.run();

		assertEquals(PathTerminationReason.SEARCH_EXHAUSTED, search.getResult().getTerminationReason());
		assertEquals("the disconnected snapped goal must be rejected before expanding tiles",
			0, search.getResult().getNodesChecked());
	}

	@Test
	public void blockedTransportLandingRemainsAHeuristicSeed() throws Exception
	{
		CollisionMap collision = mock(CollisionMap.class);
		when(collision.isBlocked(anyInt())).thenCallRealMethod();
		when(collision.isBlocked(anyInt(), anyInt(), anyInt())).thenReturn(true);
		when(collision.ordinaryWalkingNeighbors(anyInt())).thenReturn(new int[0]);
		PathfinderConfig config = mock(PathfinderConfig.class);
		when(config.getMap()).thenReturn(collision);
		when(config.isTransportDestination(RoutingStaticTestFixture.D)).thenReturn(true);
		when(config.prepareAStarRoutingAccount(eq(false), anyInt()))
			.thenReturn(account(global(RoutingStaticTestFixture.D, 2), new Transport[0], false));
		RoutingStatic stat = RoutingStaticTestFixture.create();
		AStarPathfinder search = new AStarPathfinder(config, () -> stat, null, RoutingStaticTestFixture.A,
			Targets.at(java.util.Set.of(RoutingStaticTestFixture.D)), null, 1, shortestpath.pathfinder.sailing.PreparedSailingCapability.NONE);
		search.run();

		assertTrue(search.getResult().getMessage(), search.getResult().isReached());
		assertEquals(RoutingStaticTestFixture.D,
			search.getPath().get(search.getPath().size() - 1).getPackedPosition());
	}

	/** The overlays and the scheduler ask from other threads, so nothing may show as done before its result is there. */
	@Test
	public void aSearchSeenAsDoneHasItsResult() throws Exception
	{
		AStarPathfinder[] searches = new AStarPathfinder[20_000];
		java.util.Arrays.setAll(searches, i -> AStarPathfinder.failed(RoutingStaticTestFixture.A,
			Targets.at(java.util.Set.of(RoutingStaticTestFixture.D)), null, new IllegalStateException("not started")));
		Thread runner = new Thread(() -> java.util.Arrays.stream(searches).forEach(AStarPathfinder::run));
		runner.start();
		int withoutResult = 0;
		for (AStarPathfinder search : searches)
		{
			while (!search.isDone()) Thread.onSpinWait();
			if (search.getResult() == null) withoutResult++;
		}
		runner.join();
		assertEquals(0, withoutResult);
	}

	private static AStarPathfinder blockedTargetSearch() throws Exception
	{
		int start = RoutingStaticTestFixture.T3_SEARCH_0;
		int snapped = RoutingStaticTestFixture.T3_SEARCH_1;
		int blocked = RoutingStaticTestFixture.T3_TARGET;
		CollisionMap collision = mock(CollisionMap.class);
		when(collision.isBlocked(anyInt())).thenCallRealMethod();
		when(collision.isBlocked(anyInt(), anyInt(), anyInt())).thenReturn(true);
		when(collision.isBlocked(1001, 1000, 0)).thenReturn(false);
		when(collision.isBlocked(1001, 1002, 0)).thenReturn(false);
		when(collision.ordinaryWalkingNeighbors(anyInt())).thenReturn(new int[0]);
		// The blocked tile attaches to both components, but neither can walk into it.
		when(collision.ordinaryWalkingNeighbors(blocked)).thenReturn(new int[] {start, snapped});
		PathfinderConfig config = mock(PathfinderConfig.class);
		when(config.getMap()).thenReturn(collision);
		when(config.isCollisionAwareBlockedTargets()).thenReturn(true);
		when(config.getUnreachableTargetDistance()).thenReturn(1);
		when(config.prepareAStarRoutingAccount(eq(false), anyInt()))
			.thenReturn(account());
		RoutingStatic stat = RoutingStaticTestFixture.createT3();
		return new AStarPathfinder(config, () -> stat, null, start, Targets.at(java.util.Set.of(blocked)), null, 1, shortestpath.pathfinder.sailing.PreparedSailingCapability.NONE);
	}

	@Test
	public void sourceGlobalReconstructsAnExactTransportPath()
		throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		PreparedRoutingAccount account = account(global(RoutingStaticTestFixture.D, 2), new Transport[0], false);
		TargetOverlay target = target(stat, account, RoutingStaticTestFixture.D);

		AStarForwardSearch.Result result = search(target, RoutingStaticTestFixture.A);

		assertTrue(result.reached());
		assertEquals(2, result.cost());
		assertEquals(2, result.path().size());
		assertEquals(RoutingStaticTestFixture.A, result.path().get(0).getPackedPosition());
		assertEquals(RoutingStaticTestFixture.D, result.path().get(1).getPackedPosition());
		assertTrue(result.counters().get(HEURISTIC_EVALUATIONS) > 0);
	}

	@Test
	public void globalsUseSearchNodesRatherThanSiteIndices()
		throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.createT3();
		PreparedRoutingAccount account = account(global(RoutingStaticTestFixture.T3_B, 2),
			new Transport[0], false);
		TargetOverlay target = target(stat, account, RoutingStaticTestFixture.T3_B);

		AStarForwardSearch.Result result = search(target, RoutingStaticTestFixture.T3_A);

		assertTrue(result.reached());
		assertEquals(2, result.cost());
		assertEquals(RoutingStaticTestFixture.T3_B,
			result.path().get(result.path().size() - 1).getPackedPosition());
	}

	@Test
	public void bankTransitionKeepsThePostBankLayerAndUsesBankedGlobal()
		throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		PreparedRoutingAccount account = account(
			local(RoutingStaticTestFixture.A, RoutingStaticTestFixture.BANK, 1),
			new Transport[] {global(RoutingStaticTestFixture.D, 3)}, true);
		TargetOverlay target = target(stat, account, RoutingStaticTestFixture.D);

		AStarForwardSearch.Result result = search(target, RoutingStaticTestFixture.A);

		assertTrue(result.reached());
		assertEquals(4, result.cost());
		assertEquals(3, result.path().size());
		assertTrue(result.path().get(2).getBankVisitState() == BankVisitState.BANKED);
		assertEquals(RoutingStaticTestFixture.D, result.path().get(2).getPackedPosition());
	}

	@Test
	public void inaccessibleBankIsNotEnteredEvenThoughTheStaticDataHasIt()
		throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		PreparedRoutingAccount account = account(
			new Transport[] {local(RoutingStaticTestFixture.A, RoutingStaticTestFixture.BANK, 1)},
			new Transport[] {global(RoutingStaticTestFixture.D, 3)}, true, java.util.Set.of());
		TargetOverlay target = target(stat, account, RoutingStaticTestFixture.D);

		AStarForwardSearch.Result result = search(target, RoutingStaticTestFixture.A);

		assertFalse("only the banked teleport reaches D, and this account cannot bank", result.reached());
		assertFalse(result.path().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
	}

	@Test
	public void bankVisitCostIsChargedAndCanMakeBankingNotWorthIt()
		throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		Transport[] carried = {local(RoutingStaticTestFixture.A, RoutingStaticTestFixture.BANK, 1),
			local(RoutingStaticTestFixture.A, RoutingStaticTestFixture.D, 10)};
		Transport[] banked = {global(RoutingStaticTestFixture.D, 3)};

		AStarForwardSearch.Result cheapVisit = search(target(stat, account(carried, banked, true,
			java.util.Set.of(RoutingStaticTestFixture.BANK), 5), RoutingStaticTestFixture.D), RoutingStaticTestFixture.A);
		AStarForwardSearch.Result dearVisit = search(target(stat, account(carried, banked, true,
			java.util.Set.of(RoutingStaticTestFixture.BANK), 20), RoutingStaticTestFixture.D), RoutingStaticTestFixture.A);

		assertEquals("walk 1 + visit 5 + banked teleport 3", 9, cheapVisit.cost());
		assertTrue(cheapVisit.path().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
		assertEquals("the direct transport beats 1 + 20 + 3", 10, dearVisit.cost());
		assertFalse(dearVisit.path().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
	}

	@Test
	public void disabledBankPathIgnoresAnAccessibleBank()
		throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		PreparedRoutingAccount account = account(
			new Transport[] {local(RoutingStaticTestFixture.A, RoutingStaticTestFixture.BANK, 1)},
			new Transport[] {global(RoutingStaticTestFixture.D, 3)}, false,
			java.util.Set.of(RoutingStaticTestFixture.BANK));
		TargetOverlay target = target(stat, account, RoutingStaticTestFixture.D);

		AStarForwardSearch.Result result = search(target, RoutingStaticTestFixture.A);

		assertTrue(account.bankAccessible(RoutingStaticTestFixture.BANK));
		assertFalse(result.reached());
		assertFalse(result.path().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
	}

	@Test
	public void cancellationDoesNotPublishACompletedAStarRoute()
		throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		PreparedRoutingAccount account = account();
		TargetOverlay target = target(stat, account, RoutingStaticTestFixture.D);

		AStarForwardSearch.Result result = AStarTesting.search(target,
			PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target)), RoutingStaticTestFixture.A, () -> true, true, 1, SearchRestrictions.none(), AStarTesting.NO_PROGRESS, (tile, banked) -> target.isTarget(tile));

		assertFalse(result.reached());
		assertEquals(1, result.path().size());
		assertEquals(RoutingStaticTestFixture.A, result.path().get(0).getPackedPosition());
	}

	@Test
	public void previousRouteIsShownUntilTheSearchCompletes()
		throws Exception
	{
		List<PathStep> previous = List.of(new PathStep(RoutingStaticTestFixture.C, BankVisitState.CARRIED),
			new PathStep(RoutingStaticTestFixture.D, BankVisitState.CARRIED));
		AStarPathfinder search = pathfinder(0);
		search.showUntilDone(previous);

		assertTrue(search.isShowingProvisionalPath());
		assertEquals(previous, search.getPath());
		search.run();

		assertFalse(search.isShowingProvisionalPath());
		assertTrue(search.getResult().isReached());
		assertEquals(RoutingStaticTestFixture.D, search.getPath().get(search.getPath().size() - 1).getPackedPosition());
		assertEquals(RoutingStaticTestFixture.A, search.getPath().get(0).getPackedPosition());
	}

	@Test
	public void cancelledSearchKeepsShowingThePreviousRoute()
		throws Exception
	{
		List<PathStep> previous = List.of(new PathStep(RoutingStaticTestFixture.C, BankVisitState.CARRIED),
			new PathStep(RoutingStaticTestFixture.D, BankVisitState.CARRIED));
		AStarPathfinder search = pathfinder(0);
		search.showUntilDone(previous);
		search.cancel();

		search.run();

		assertTrue(search.isShowingProvisionalPath());
		assertEquals(previous, search.getPath());
	}

	/** The search does not check its weight: a zero, negative or NaN one would break its priorities. */
	@Test
	public void rejectsAHeuristicWeightThatIsNotPositiveAndFinite()
	{
		PathfinderConfig config = mock(PathfinderConfig.class);
		for (double weight : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY})
		{
			try
			{
				new AStarPathfinder(config, () -> null, null, RoutingStaticTestFixture.A,
					Targets.at(java.util.Set.of(RoutingStaticTestFixture.D)), null, weight, shortestpath.pathfinder.sailing.PreparedSailingCapability.NONE);
				fail("weight " + weight);
			}
			catch (IllegalArgumentException expected)
			{
				assertTrue(expected.getMessage(), expected.getMessage().contains("heuristic weight"));
			}
		}
	}

	@Test
	public void trivialPreviousRouteIsNotShown()
		throws Exception
	{
		AStarPathfinder search = pathfinder(0);
		search.showUntilDone(List.of(new PathStep(RoutingStaticTestFixture.C, BankVisitState.CARRIED)));

		assertFalse(search.isShowingProvisionalPath());
		assertEquals(1, search.getPath().size());
	}

	private static AStarPathfinder pathfinder(long cutoffMillis) throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		PathfinderConfig config = mock(PathfinderConfig.class);
		CollisionMap collision = emptyCollision();
		when(config.getMap()).thenReturn(collision);
		when(config.prepareAStarRoutingAccount(eq(false), anyInt()))
			.thenReturn(account(global(RoutingStaticTestFixture.D, 2), new Transport[0], false));
		when(config.getCalculationCutoffMillis()).thenReturn(cutoffMillis);
		return new AStarPathfinder(config, () -> stat, null, RoutingStaticTestFixture.A,
			Targets.at(java.util.Set.of(RoutingStaticTestFixture.D)), null, 1, shortestpath.pathfinder.sailing.PreparedSailingCapability.NONE);
	}

	private static AStarForwardSearch.Result search(TargetOverlay target, int start)
	{
		return AStarTesting.search(target, PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target)), start);
	}

	private static TargetOverlay target(RoutingStatic stat, PreparedRoutingAccount account, int target)
	{
		return AStarTesting.overlay(new SiteGraph(stat, account), emptyCollision(), target);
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

	private static PreparedRoutingAccount account()
	{
		return account(new Transport[0], new Transport[0], false);
	}

	private static PreparedRoutingAccount account(Transport carried, Transport[] banked, boolean bankPath)
	{
		return account(new Transport[] {carried}, banked, bankPath);
	}

	private static PreparedRoutingAccount account(Transport[] carried, Transport[] banked, boolean bankPath)
	{
		return account(carried, banked, bankPath,
			java.util.Set.of(RoutingStaticTestFixture.BANK, RoutingStaticTestFixture.T3_B));
	}

	private static PreparedRoutingAccount account(Transport[] carried, Transport[] banked, boolean bankPath,
		java.util.Set<Integer> accessibleBanks)
	{
		return account(carried, banked, bankPath, accessibleBanks, 0);
	}

	private static PreparedRoutingAccount account(Transport[] carried, Transport[] banked, boolean bankPath,
		java.util.Set<Integer> accessibleBanks, int bankVisitCost)
	{
		return new PreparedRoutingAccount(availability(carried), availability(banked), bankPath,
			accessibleBanks, bankVisitCost, java.util.Set.of(), 0, ignored -> 0);
	}

	private static TransportAvailability availability(Transport... transports)
	{
		TransportAvailability.Builder builder = new TransportAvailability.Builder(transports.length);
		for (Transport transport : transports) builder.add(transport);
		return builder.build();
	}

	private static Transport local(int origin, int destination, int duration)
	{
		return new Transport.TransportBuilder().origin(origin).destination(destination)
			.type(TransportType.TRANSPORT).duration(duration).build();
	}

	private static Transport global(int destination, int duration)
	{
		return new Transport.TransportBuilder().destination(destination)
			.type(TransportType.TELEPORTATION_ITEM).duration(duration).maxWildernessLevel(0).build();
	}
}
