package shortestpath.pathfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import org.junit.Test;
import shortestpath.pathfinder.astar.PreparedRoutingAccount;
import shortestpath.pathfinder.astar.RoutingStaticTestFixture;
import shortestpath.presentation.RouteChoices;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

public class AStarPathfinderViaTest
{
	private static final int START = RoutingStaticTestFixture.A;
	private static final int NEAR = RoutingStaticTestFixture.C;
	private static final int TARGET = RoutingStaticTestFixture.D;

	@Test
	public void selectingARouteShowsItsPathAndResult() throws Exception
	{
		AStarPathfinder search = search(global(TARGET, 2), global(NEAR, 5), local(NEAR, TARGET, 3));
		List<PathStep> first = search.getPath();
		PathfinderResult firstResult = search.getResult();
		search.findVia(List.of(global(NEAR, 5)));

		assertTrue(search.isAlternativesLoaded());
		assertEquals(1, search.getAlternatives().size());
		search.selectRoute(0);
		assertSame(first, search.getPath());

		search.selectRoute(1);
		AlternativeRoute alternative = search.getAlternatives().get(0);
		assertEquals(alternative.getPathSteps(), search.getPath());
		assertEquals(7, search.getResult().getPathCost());
		assertEquals(5, alternative.getExtraCost());
		assertEquals(TARGET, search.getPath().get(search.getPath().size() - 1).getPackedPosition());
		assertEquals(alternative.getClickPoints(), search.getClickPoints());

		search.selectRoute(0);
		assertSame(first, search.getPath());
		assertSame(firstResult, search.getResult());
	}

	@Test
	public void theSidebarListsEveryRouteWithItsJourneys() throws Exception
	{
		AStarPathfinder search = search(global(TARGET, 2), global(NEAR, 5), local(NEAR, TARGET, 3));
		assertTrue("nothing to choose yet", RouteChoices.choices(search).isEmpty());
		search.findVia(List.of(global(NEAR, 5)));
		search.selectRoute(1);

		List<RouteChoices.Choice> choices = RouteChoices.choices(search);
		assertEquals(2, choices.size());
		assertEquals("Fastest", choices.get(0).getTitle());
		assertEquals("2 ticks", choices.get(0).getTicks());
		assertEquals("teleportation minigame", choices.get(0).getJourneys());
		assertFalse(choices.get(0).isSelected());
		assertEquals("Via teleportation minigame, +5 ticks", choices.get(1).getTitle());
		assertEquals("7 ticks", choices.get(1).getTicks());
		assertTrue(choices.get(1).isSelected());
	}

	@Test
	public void aRouteOutOfRangeIsIgnored() throws Exception
	{
		AStarPathfinder search = search(global(TARGET, 2));
		search.findVia(List.of(global(NEAR, 5)));
		search.selectRoute(1);
		assertEquals(0, search.getSelectedRoute());
	}

	@Test
	public void theHotkeyMessageSaysWhatIsShowing() throws Exception
	{
		AStarPathfinder search = search(global(TARGET, 2), global(NEAR, 5), local(NEAR, TARGET, 3));
		assertEquals("No alternative routes for this path.", RouteChoices.describeSelected(search));
		search.findVia(List.of(global(NEAR, 5)));
		search.selectRoute(0);
		assertEquals("Route 1 of 2: fastest, 2 ticks.", RouteChoices.describeSelected(search));
		search.selectRoute(1);
		assertEquals("Route 2 of 2: 7 ticks, +5.", RouteChoices.describeSelected(search));

		AStarPathfinder alone = search(global(TARGET, 2));

		assertEquals("No alternative routes for this path.", RouteChoices.describeSelected(alone));
		assertFalse(alone.getAlternatives().iterator().hasNext());
	}

	@Test
	public void previewDoesNotShowOrAddARouteUntilChosen() throws Exception
	{
		Transport via = global(NEAR, 5);
		AStarPathfinder search = search(global(TARGET, 2), via, local(NEAR, TARGET, 3));
		List<PathStep> first = search.getPath();
		assertTrue("a normal search generates no alternatives", search.getAlternatives().isEmpty());

		ViaRoute preview = search.previewVia(List.of(via), () -> false);
		assertEquals(shortestpath.pathfinder.astar.ViaRoutes.Outcome.FOUND, preview.getOutcome());
		assertSame(first, search.getPath());
		assertTrue(search.getAlternatives().isEmpty());
		assertEquals(-1, preview.getRouteNumber());

		search.showVia(preview);
		assertEquals(1, search.getSelectedRoute());
		assertEquals(preview.getRoute().getPathSteps(), search.getPath());
		search.showVia(preview);
		assertEquals("another question replaces the previous via route", 1, search.getAlternatives().size());
		search.selectRoute(0);
		assertSame(first, search.getPath());
	}

	private static AStarPathfinder search(Transport... transports) throws Exception
	{
		PathfinderConfig config = mock(PathfinderConfig.class);
		CollisionMap collision = new CollisionMap(null)
		{
			@Override
			public int[] ordinaryWalkingNeighbors(int packedPoint)
			{
				return new int[0];
			}

			@Override
			public boolean isBlocked(int x, int y, int z)
			{
				return false;
			}
		};
		when(config.getMap()).thenReturn(collision);
		when(config.isTransportDestination(TARGET)).thenReturn(true);
		when(config.getCalculationCutoffMillis()).thenReturn(10_000L);
		when(config.prepareAStarRoutingAccount(eq(true), eq(false), anyInt())).thenReturn(PreparedRoutingAccount.compile(
			TransportAvailabilityFixture.of(transports), TransportAvailabilityFixture.of(), false, Set.of(), 0, java.util.Set.of(), 0, true,
			ignored -> 0));
		AStarPathfinder search = new AStarPathfinder(config, RoutingStaticTestFixture.create(), null, START,
			Set.of(TARGET), null, 1);
		search.run();
		assertTrue(search.getResult().getMessage(), search.getResult().isReached());
		return search;
	}

	private static Transport global(int destination, int duration)
	{
		return new Transport.TransportBuilder().destination(destination).type(TransportType.TELEPORTATION_MINIGAME)
			.duration(duration).maxWildernessLevel(30).build();
	}

	private static Transport local(int origin, int destination, int duration)
	{
		return new Transport.TransportBuilder().origin(origin).destination(destination)
			.type(TransportType.TRANSPORT).duration(duration).build();
	}
}
