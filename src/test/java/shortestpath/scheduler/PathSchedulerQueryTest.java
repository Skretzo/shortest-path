package shortestpath.scheduler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.Uninterruptibles;
import java.lang.reflect.Field;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import net.runelite.api.Client;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;

import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.AStarRoutingStaticProvider;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.PathfinderConfig;
import shortestpath.pathfinder.PathfinderResult;
import shortestpath.pathfinder.PathTerminationReason;
import shortestpath.pathfinder.Targets;
import shortestpath.sailing.SailingService;
import shortestpath.sailing.SailingState;
import shortestpath.pathfinder.sailing.SailingVessel;
import shortestpath.pathfinder.sailing.SailingFleet;
import shortestpath.pathfinder.sailing.PreparedSailingCapability;
import shortestpath.pathfinder.sailing.SailingTransports;
import shortestpath.settings.TestSettings;

/**
 * Pins the engine that serves plugin-message {@code query} requests and the
 * result a caller receives when the engine cannot even be constructed: an
 * external caller must never see an uncaught client-thread exception, so a
 * construction-time failure has to surface as a finished search carrying
 * {@link PathTerminationReason#BACKEND_FAILURE}.
 *
 * <p>{@link #ctorFailureAnswersBackendFailure} drives with an unstubbed
 * {@link PathfinderConfig} mock on purpose: its {@code getAStarHeuristicWeight()}
 * answers {@code 0}, which the session-aware A* constructor rejects outright — a
 * deterministic constructor failure with a still-valid target set, exactly the
 * edge the {@code failed()} arm exists for. {@link #queriesRunOnTheAStarEngine}
 * stubs just enough config to get the constructor through instead.
 */
public class PathSchedulerQueryTest
{
	private Client client;
	private PathScheduler scheduler;
	private QueryResponder responder;
	private PathfinderConfig pathfinderConfig;

	private static int packed(int x, int y)
	{
		return WorldPointUtil.packWorldPoint(x, y, 0);
	}

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		ClientThread clientThread = mock(ClientThread.class);
		// The scheduler defers query submission onto the client thread; run it inline.
		doAnswer(call ->
		{
			((Runnable) call.getArgument(0)).run();
			return null;
		}).when(clientThread).invokeLater(org.mockito.ArgumentMatchers.any(Runnable.class));

		scheduler = new PathScheduler(client, clientThread,
			TestSettings.wrap(new TestShortestPathConfig()), mock(WorldMapPointManager.class),
			new DebugState());
		responder = mock(QueryResponder.class);
		pathfinderConfig = mock(PathfinderConfig.class);
		SailingService sailing = mock(SailingService.class);
		when(sailing.getState()).thenReturn(SailingState.EMPTY);
		scheduler.attach(pathfinderConfig, sailing, responder);
	}

	@After
	public void tearDown()
	{
		scheduler.shutdown();
	}

	private void issueQuery(String id)
	{
		try
		{
			scheduler.queryPath(id, packed(3222, 3218), Targets.at(Set.of(packed(3240, 3225))));
		}
		catch (RuntimeException escaped)
		{
			// An engine constructor must never throw past the client-thread hop —
			// but if it does, the missing result is what the verifies below flag.
		}
	}

	private ActiveSearch awaitQueryResult(String id)
	{
		ArgumentCaptor<ActiveSearch> captor = ArgumentCaptor.forClass(ActiveSearch.class);
		verify(responder, timeout(5000)).postQueryResult(eq(id), captor.capture());
		return captor.getValue();
	}

	@Test
	public void ctorFailureAnswersBackendFailure()
	{
		issueQuery("q1");

		PathfinderResult result = awaitQueryResult("q1").getResult();
		assertNotNull(result);
		assertEquals(PathTerminationReason.BACKEND_FAILURE, result.getTerminationReason());
	}

	/**
	 * Replaces the scheduler's lazily-built routing-statics provider, the same
	 * private seam {@code PluginApiHarness} uses to inject the shared one.
	 */
	private void injectRoutingStatic(AStarRoutingStaticProvider provider)
	{
		try
		{
			Field field = PathScheduler.class.getDeclaredField("aStarRoutingStatic");
			field.setAccessible(true);
			field.set(scheduler, provider);
		}
		catch (ReflectiveOperationException e)
		{
			throw new AssertionError(e);
		}
	}

	@Test
	public void boardingRestartsFromTheActualBoatInsteadOfTheOldLandStart() throws Exception
	{
		int boatTile = packed(3050, 3180);
		SailingVessel skiff = SailingVessel.of(
			SailingVessel.Kind.SKIFF, 256);
		SailingFleet fleet = new SailingFleet(List.of(), new SailingFleet.Aboard(boatTile, skiff));
		when(pathfinderConfig.prepareSailingCapability()).thenReturn(
			new PreparedSailingCapability(fleet, List.of(), SailingTransports.NONE, (transport, banked) -> true));
		when(pathfinderConfig.getAStarHeuristicWeight()).thenReturn(1.0);
		when(pathfinderConfig.getMap()).thenReturn(mock(CollisionMap.class));
		Targets targets = Targets.at(Set.of(packed(3240, 3225)));
		when(pathfinderConfig.filterLocations(targets, true)).thenReturn(targets);
		injectRoutingStatic(new AStarRoutingStaticProvider(() ->
		{
			throw new IllegalStateException("no routing statics in this test");
		}));

		ActiveSearch oldRoute = mock(ActiveSearch.class);
		when(oldRoute.getTargets()).thenReturn(targets);
		when(oldRoute.getPath()).thenReturn(List.of(
			new PathStep(packed(3222, 3218), BankVisitState.CARRIED),
			new PathStep(packed(3240, 3225), BankVisitState.CARRIED)));
		Field activeSearch = PathScheduler.class.getDeclaredField("pathfinder");
		activeSearch.setAccessible(true);
		activeSearch.set(scheduler, oldRoute);

		scheduler.restart("sailing varbit", packed(3222, 3218), targets);

		assertEquals(boatTile, scheduler.getActiveSearch().getStart());
		assertFalse(scheduler.getActiveSearch().isShowingProvisionalPath());
	}

	@Test
	public void queriesRunOnTheAStarEngine()
	{
		// Just enough config for the A* constructor to run: a positive finite
		// heuristic weight and a map. A failed() stub consults neither, so the
		// verifies below separate a real engine from the stub. The statics
		// provider throws a marker error on first use so the constructed
		// search's run() fails fast — this unit test does not build world data.
		when(pathfinderConfig.getAStarHeuristicWeight()).thenReturn(1.0);
		when(pathfinderConfig.prepareSailingCapability()).thenReturn(PreparedSailingCapability.NONE);
		when(pathfinderConfig.getMap()).thenReturn(mock(CollisionMap.class));
		injectRoutingStatic(new AStarRoutingStaticProvider(() ->
		{
			throw new IllegalStateException("no routing statics in this test");
		}));

		issueQuery("q2");

		// The constructor runs inside the inline client-thread hop, so these
		// already happened: the real engine resolved goals against the map and
		// compiled the routing account — calls the failed() stub never makes.
		verify(pathfinderConfig, atLeastOnce()).getMap();
		verify(pathfinderConfig).prepareAStarRoutingAccount(eq(false), anyInt());

		// A real engine's run() reached the statics provider and folded the
		// marker into the result's "A* backend failed:" message — the failed()
		// stub reports "A* backend unavailable:" from its own ctor failure and
		// never touches the provider.
		PathfinderResult result = awaitQueryResult("q2").getResult();
		assertNotNull(result);
		assertEquals(PathTerminationReason.BACKEND_FAILURE, result.getTerminationReason());
		assertTrue(result.getMessage().contains("no routing statics in this test"));
	}

	@Test
	public void newPathCancelsTheRunningQueryAndAnswersEachQueryOnce() throws Exception
	{
		when(pathfinderConfig.getAStarHeuristicWeight()).thenReturn(1.0);
		when(pathfinderConfig.prepareSailingCapability()).thenReturn(PreparedSailingCapability.NONE);
		when(pathfinderConfig.getMap()).thenReturn(mock(CollisionMap.class));
		Targets shown = Targets.at(Set.of(packed(3200, 3200)));
		when(pathfinderConfig.filterLocations(shown, true)).thenReturn(shown);
		CountDownLatch running = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		injectRoutingStatic(new AStarRoutingStaticProvider(() ->
		{
			running.countDown();
			Uninterruptibles.awaitUninterruptibly(release);
			throw new IllegalStateException("no routing statics in this test");
		}));

		issueQuery("running");
		assertTrue(running.await(5, TimeUnit.SECONDS));
		issueQuery("queued");
		scheduler.restart("new path", packed(3222, 3218), shown);

		verify(responder).postQueryFailure("queued", "CANCELLED");
		verify(responder, never()).postQueryFailure(eq("running"), any());

		release.countDown();
		// A search that was told to stop never counts as done
		assertFalse(awaitQueryResult("running").isDone());
		// The displayed path runs last on the single search thread, so both queries are over by now
		verify(responder, timeout(5000)).postPluginMessages();
		verify(responder, times(1)).postQueryResult(any(), any());
		verify(responder, times(1)).postQueryFailure(any(), any());
	}

	/** "Find closest" always asks to add its places, also when no path is shown. */
	@Test
	public void addingTargetsWithoutAPathStartsANewOne()
	{
		WorldView world = mock(WorldView.class);
		when(world.getId()).thenReturn(WorldView.TOPLEVEL);
		when(client.getWorldView(WorldView.TOPLEVEL)).thenReturn(world);
		Player player = mock(Player.class);
		when(player.getWorldView()).thenReturn(world);
		when(player.getLocalLocation()).thenReturn(new LocalPoint(0, 0, WorldView.TOPLEVEL));
		when(client.getLocalPlayer()).thenReturn(player);
		when(pathfinderConfig.filterLocations(any(), anyBoolean())).thenAnswer(call -> call.getArgument(0));
		int bank = packed(3185, 3436);
		int altar = packed(3240, 3225);

		scheduler.setTargets(Set.of(bank), true);
		verify(pathfinderConfig).filterLocations(Targets.at(Set.of(bank)), false);

		scheduler.setTargets(Set.of(altar), true);
		verify(pathfinderConfig).filterLocations(Targets.at(Set.of(bank, altar)), true);
	}
}
