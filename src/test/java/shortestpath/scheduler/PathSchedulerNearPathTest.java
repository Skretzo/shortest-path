package shortestpath.scheduler;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;
import org.junit.Before;
import org.junit.Test;
import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.PathStep;
import shortestpath.poh.PohService;
import shortestpath.settings.TestSettings;

/** Whether the player still counts as on a route that visits a bank on the way, also while that route is cleared. */
public class PathSchedulerNearPathTest
{
	private static final int GUILD = packed(1249, 3719);
	private static final int BANK = packed(1253, 3741);
	private static final int HOUSE = packed(PohService.POH_LANDING_X, PohService.POH_LANDING_Y);
	private static final int RING = packed(2412, 4434);

	private Client client;
	private PathScheduler scheduler;
	private ActiveSearch route;

	private static int packed(int x, int y)
	{
		return WorldPointUtil.packWorldPoint(x, y, 0);
	}

	@Before
	public void setUp() throws Exception
	{
		client = mock(Client.class);
		scheduler = new PathScheduler(client, mock(ClientThread.class),
			TestSettings.wrap(new TestShortestPathConfig()), mock(WorldMapPointManager.class), new DebugState());

		// Walk to the bank for a dramen staff, teleport home, then leave by the house's fairy ring
		route = mock(ActiveSearch.class);
		when(route.getPath()).thenReturn(List.of(
			new PathStep(GUILD, BankVisitState.CARRIED),
			new PathStep(BANK, BankVisitState.CARRIED),
			new PathStep(BANK, BankVisitState.BANKED),
			new PathStep(HOUSE, BankVisitState.BANKED),
			new PathStep(RING, BankVisitState.BANKED)));
		Field pathfinder = PathScheduler.class.getDeclaredField("pathfinder");
		pathfinder.setAccessible(true);
		pathfinder.set(scheduler, route);
	}

	@Test
	public void theWalkToTheBankIsOnTheRoute()
	{
		assertTrue(scheduler.isNearPath(GUILD));
		assertTrue(scheduler.isNearPath(BANK));
	}

	@Test
	public void reachingTheHouseBeforeBankingIsOffTheRoute()
	{
		assertFalse(scheduler.isNearPath(HOUSE));
	}

	@Test
	public void aRouteClearedDuringTheCheckIsCheckedToTheEnd()
	{
		// The hotkey that clears the route runs on another thread, so it can come between any two reads
		when(route.isShowingProvisionalPath()).thenAnswer(call ->
		{
			scheduler.setTarget(WorldPointUtil.UNDEFINED);
			return false;
		});

		assertFalse(scheduler.isNearPath(HOUSE));
		assertNull(scheduler.getActiveSearch());
	}

	@Test
	public void withoutARouteThePlayerIsNotOffIt()
	{
		scheduler.setTarget(WorldPointUtil.UNDEFINED);

		assertTrue(scheduler.isNearPath(HOUSE));
	}

	@Test
	public void clearingTheRouteDoesNotReadTheClient()
	{
		scheduler.setTarget(WorldPointUtil.UNDEFINED);

		assertNull(scheduler.getActiveSearch());
		// The client may only be read on its own thread, and the hotkey that clears the route is not on it
		verifyNoInteractions(client);
	}
}
