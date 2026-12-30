package shortestpath.pathfinder;

import static org.junit.Assert.assertEquals;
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
import shortestpath.pathfinder.astar.RoutingStatic;
import shortestpath.pathfinder.astar.RoutingStaticTestFixture;
import shortestpath.pathfinder.sailing.PreparedSailingCapability;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

public class AStarPathfinderAlternativesTest
{
	private static final int START = RoutingStaticTestFixture.A;
	private static final int TARGET = RoutingStaticTestFixture.D;
	private static final int NEARER = RoutingStaticTestFixture.POH_ORIGIN;
	private static final int FAR = RoutingStaticTestFixture.POH_LANDING;

	@Test
	public void showingARouteChangesWhatTheSearchGives() throws Exception
	{
		AStarPathfinder search = search(global(NEARER, 2), local(NEARER, TARGET, 1),
			global(FAR, 5), local(FAR, TARGET, 3));
		List<PathStep> path = search.getPath();
		assertEquals(List.of(), search.getRoutes());
		search.findAlternatives();
		assertSame("finding alternatives leaves the route showing", path, search.getPath());
		assertEquals(2, search.getRoutes().size());
		Route fastest = search.getRoutes().get(0), other = search.getRoutes().get(1);
		assertSame(search.getResult(), fastest.getResult());
		assertEquals(8, other.getResult().getPathCost());
		assertEquals(2, other.getJourneys().size());

		search.show(other);
		assertSame(other.getResult(), search.getResult());
		assertSame(other.getResult().getPathSteps(), search.getPath());
		assertEquals(TARGET, search.getPath().get(search.getPath().size() - 1).getPackedPosition());

		search.show(fastest);
		assertSame(path, search.getPath());
	}

	@Test
	public void showingARouteChangesEverythingKnownAboutIt() throws Exception
	{
		AStarPathfinder search = search(global(TARGET, 2));
		search.show(new Route(search.getResult(), new DrawnRoute(search.getPath(), List.of(1), List.of(0), TARGET), List.of()));
		assertEquals(List.of(1), search.getClickPoints());
		assertEquals(List.of(0), search.getKeptStepIndices());
		assertEquals(TARGET, search.getSeaTarget());
	}

	@Test
	public void aRouteWithNoAlternativeLeavesNothingToChoose() throws Exception
	{
		AStarPathfinder search = search(global(TARGET, 2));
		search.findAlternatives();
		assertEquals(List.of(), search.getRoutes());
	}

	@Test
	public void aCancelledSearchFindsNoAlternatives() throws Exception
	{
		AStarPathfinder search = search(global(NEARER, 2), local(NEARER, TARGET, 1),
			global(FAR, 5), local(FAR, TARGET, 3));
		search.cancel();
		search.findAlternatives();
		assertEquals(List.of(), search.getRoutes());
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
		when(config.prepareAStarRoutingAccount(eq(false), anyInt())).thenReturn(new PreparedRoutingAccount(
			TransportAvailabilityFixture.of(transports), TransportAvailabilityFixture.of(), false, Set.of(), 0, Set.of(), 0,
			ignored -> 0));
		RoutingStatic stat = RoutingStaticTestFixture.create();
		AStarPathfinder search = new AStarPathfinder(config, () -> stat, null, START,
			Targets.at(Set.of(TARGET)), null, 1, PreparedSailingCapability.NONE);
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
