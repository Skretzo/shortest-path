package shortestpath.presentation;

import java.util.List;
import java.util.Set;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import org.junit.Before;
import org.junit.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.BankPickupAnalysis;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.PathStep;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

public class RoutePlannerTest
{
	private PathAnnotator annotator;
	private ActiveSearch search;
	private RoutePlanner planner;

	private static int at(int x)
	{
		return WorldPointUtil.packWorldPoint(3200 + x, 3200, 0);
	}

	private static PathStep carried(int x)
	{
		return new PathStep(at(x), BankVisitState.CARRIED);
	}

	private static PathStep banked(int x)
	{
		return new PathStep(at(x), BankVisitState.BANKED);
	}

	@Before
	public void setUp()
	{
		annotator = mock(PathAnnotator.class);
		when(annotator.getPathfinderConfig()).thenReturn(mock(shortestpath.pathfinder.PathfinderConfig.class));
		when(annotator.nextPathStep(any(), anyInt())).thenAnswer(inv ->
		{
			List<PathStep> path = inv.getArgument(0);
			int i = inv.getArgument(1);
			return i + 1 < path.size() ? path.get(i + 1) : null;
		});
		when(annotator.transportsForEdge(any(), any())).thenReturn(Set.of());
		search = mock(ActiveSearch.class);
		when(search.isDone()).thenReturn(true);
		planner = new RoutePlanner(annotator);
	}

	@Test
	public void bankStopIsWhereTheRouteSwitchesToBankedItemsNotABankTileItCrosses()
	{
		// Steps 0 and 3 stand on bank tiles; only step 3 switches to banked items
		List<PathStep> path = List.of(carried(0), carried(1), carried(2), carried(3), banked(3), banked(4));
		when(search.getPath()).thenReturn(path);
		when(annotator.getBankPickup(any(), eq(3), any())).thenReturn(BankPickupRequirements.BankPickupResult.format(
			null, new BankPickupAnalysis(List.of(List.of(java.util.Map.of(4151, 1L))), Set.of(4151))));

		RoutePlan plan = planner.planFor(search);

		assertEquals(3, plan.bankStop.index);
		assertEquals(at(3), plan.bankStop.tile);
		assertEquals(Set.of(4151), plan.bankStop.bankItemIds);
		assertEquals(List.of("1 Unknown item"), plan.bankStop.pickups);
	}

	@Test
	public void aRouteThatNeverBanksHasNoBankStop()
	{
		when(search.getPath()).thenReturn(List.of(carried(0), carried(1)));
		assertNull(planner.planFor(search).bankStop);
	}

	@Test
	public void theNextHintIsTheFirstTransportAtOrAfterProgress()
	{
		List<PathStep> path = List.of(carried(0), carried(1), carried(2), carried(9), carried(10));
		when(search.getPath()).thenReturn(path);
		Transport glory = new Transport.TransportBuilder().type(TransportType.TELEPORTATION_ITEM)
			.origin(Transport.UNDEFINED_ORIGIN).destination(at(9)).displayInfo("Amulet of glory").build();
		when(annotator.transportsForEdge(path.get(2), path.get(3))).thenReturn(Set.of(glory));
		when(annotator.formatTransportDisplay(glory)).thenReturn("Amulet of glory");

		RoutePlan plan = planner.planFor(search);

		assertEquals(1, plan.hints.size());
		assertEquals(2, plan.nextHint(0).index);
		assertEquals(2, plan.nextHint(2).index);
		assertNull(plan.nextHint(3));
		assertNull(plan.nextHint(-1));
		assertEquals(List.of("Amulet of glory"), plan.nextHint(0).labels);
	}

	@Test
	public void thePlanIsKeptUntilTheRouteOrTheItemsChange()
	{
		when(search.getPath()).thenReturn(List.of(carried(0), carried(1), banked(1)));
		RoutePlan first = planner.planFor(search);
		assertSame(first, planner.planFor(search));
		verify(annotator, times(1)).getBankPickup(any(), anyInt(), any());

		when(annotator.itemStateRevision()).thenReturn(1);
		planner.planFor(search);
		verify(annotator, times(2)).getBankPickup(any(), anyInt(), any());
	}

	@Test
	public void aSearchStillRunningIsDrawnWithoutHints()
	{
		when(search.isDone()).thenReturn(false);
		when(search.getPath()).thenReturn(List.of(carried(0), carried(1), banked(1)));
		RoutePlan plan = planner.planFor(search);
		assertEquals(3, plan.path.size());
		assertNull(plan.bankStop);
	}
}
