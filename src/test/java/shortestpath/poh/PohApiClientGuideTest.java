package shortestpath.poh;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.Before;
import org.junit.Test;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.PluginMessage;
import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.PathStep;
import shortestpath.scheduler.PathScheduler;
import shortestpath.scheduler.RefreshCoordinator;
import shortestpath.settings.Settings;
import shortestpath.transport.ResourceLoader;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

public class PohApiClientGuideTest
{
	private static final int OUTSIDE = WorldPointUtil.packWorldPoint(3200, 3200, 0);
	private static final int LANDING = WorldPointUtil.packWorldPoint(PohService.POH_LANDING_X, PohService.POH_LANDING_Y, 0);
	private static final int IN_HOUSE = WorldPointUtil.packWorldPoint(1900, 7060, 0);
	private static final Transport BARROWS = transport(TransportType.TELEPORTATION_PORTAL_POH, "Barrows Portal", null);
	private static final Transport TREE = transport(TransportType.SPIRIT_TREE, "4: Grand Exchange", null);

	private final TestShortestPathConfig config = new TestShortestPathConfig();
	private final PathScheduler scheduler = mock(PathScheduler.class);
	private final ActiveSearch search = mock(ActiveSearch.class);
	private final List<PluginMessage> sent = new ArrayList<>();
	private PohApiClient guide;

	private static Transport transport(TransportType type, String displayInfo, String objectInfo)
	{
		return new Transport.TransportBuilder().type(type).displayInfo(displayInfo).objectInfo(objectInfo)
			.origin(LANDING).destination(OUTSIDE).build();
	}

	private static PathStep step(int location, Transport transport)
	{
		return new PathStep(location, BankVisitState.CARRIED, transport);
	}

	@Before
	public void setUp()
	{
		ClientThread clientThread = mock(ClientThread.class);
		doAnswer(i ->
		{
			((Runnable) i.getArgument(0)).run();
			return null;
		}).when(clientThread).invoke(any(Runnable.class));
		EventBus eventBus = mock(EventBus.class);
		doAnswer(i -> sent.add(i.getArgument(0))).when(eventBus).post(any());
		guide = new PohApiClient(eventBus, clientThread, Settings.wrap(config), mock(RefreshCoordinator.class), scheduler);
		when(scheduler.getActiveSearch()).thenReturn(search);
		when(search.isDone()).thenReturn(true);
		route(BARROWS);
	}

	private void route(Transport exit)
	{
		when(search.getPath()).thenReturn(List.of(step(OUTSIDE, null), step(LANDING, null), step(OUTSIDE, exit)));
	}

	private void assertLastSent(int count, String name, String target)
	{
		assertEquals(count, sent.size());
		PluginMessage last = sent.get(count - 1);
		assertEquals("poh-api", last.getNamespace());
		assertEquals(name, last.getName());
		assertEquals(target, last.getData().get("target"));
		assertEquals("shortest-path", last.getData().get("requestId"));
	}

	private void status(String status, String requestId)
	{
		guide.onPluginMessage(new PluginMessage("poh-api", "guide-status", Map.of("status", status, "requestId", requestId)));
	}

	@Test
	public void theTeleportIsShownOnlyInTheHouse()
	{
		guide.update(OUTSIDE);
		assertEquals(0, sent.size());
		guide.update(IN_HOUSE);
		guide.update(IN_HOUSE);
		assertLastSent(1, "path", "BARROWS");
		guide.update(OUTSIDE);
		guide.update(OUTSIDE);
		assertLastSent(2, "clear", null);
		guide.update(IN_HOUSE);
		assertLastSent(3, "path", "BARROWS");
	}

	@Test
	public void itFollowsTheRoute()
	{
		guide.update(IN_HOUSE);
		when(search.isDone()).thenReturn(false);
		route(TREE);
		guide.update(IN_HOUSE);
		assertEquals("kept while the route is recalculated", 1, sent.size());
		when(search.isDone()).thenReturn(true);
		guide.update(IN_HOUSE);
		assertLastSent(2, "path", "SPIRIT_TREE");
		when(scheduler.getActiveSearch()).thenReturn(null);
		guide.update(IN_HOUSE);
		assertLastSent(3, "clear", null);
	}

	@Test
	public void aRouteThroughTheHouseTwiceShowsTheFirstExit()
	{
		when(search.getPath()).thenReturn(List.of(step(LANDING, null), step(OUTSIDE, BARROWS),
			step(LANDING, null), step(OUTSIDE, TREE)));
		guide.update(IN_HOUSE);
		assertLastSent(1, "path", "BARROWS");
	}

	@Test
	public void leavingByACarriedTeleportShowsNothing()
	{
		// The name of a mounted glory's teleport, but from a worn one
		route(new Transport.TransportBuilder().type(TransportType.TELEPORTATION_ITEM).displayInfo("Edgeville")
			.destination(OUTSIDE).build());
		guide.update(IN_HOUSE);
		assertEquals(0, sent.size());
	}

	@Test
	public void turnedOffItShowsNothing()
	{
		guide.update(IN_HOUSE);
		config.set("usePohApi", false);
		guide.update(IN_HOUSE);
		assertLastSent(2, "clear", null);
	}

	@Test
	public void showingFollowsPohApi()
	{
		guide.update(IN_HOUSE);
		status("waiting", "shortest-path");
		assertFalse(guide.isGuiding());
		status("shown", "another-plugin");
		assertFalse(guide.isGuiding());
		status("shown", "shortest-path");
		assertTrue(guide.isGuiding());
		status("no-path", "shortest-path");
		assertTrue(guide.isGuiding());
		status("cleared", "shortest-path");
		assertFalse(guide.isGuiding());
		status("shown", "shortest-path");
		guide.refresh();
		assertFalse("nothing answers once POH API is off", guide.isGuiding());
	}

	/** The event bus also delivers our own requests to us, after POH API has answered them. */
	@Test
	public void ourOwnRequestsAreNotTakenForAnswers()
	{
		List<Throwable> errors = new ArrayList<>();
		EventBus bus = new EventBus(errors::add);
		PohApiClient[] client = {new PohApiClient(bus, mock(ClientThread.class), Settings.wrap(config),
			mock(RefreshCoordinator.class), scheduler)};
		bus.register(PluginMessage.class, message ->
		{
			if ("path".equals(message.getName()))
			{
				bus.post(new PluginMessage("poh-api", "guide-status", Map.of("status", "shown", "requestId", "shortest-path")));
			}
		}, 1);
		bus.register(PluginMessage.class, message -> client[0].onPluginMessage(message), 0);

		client[0].update(IN_HOUSE);
		assertEquals(List.of(), errors);
		assertTrue(client[0].isGuiding());
		client[0].update(OUTSIDE);
		assertEquals(List.of(), errors);
		assertFalse(client[0].isGuiding());
	}

	@Test
	public void aDestinationIsNamedWhenThereIsAChoice()
	{
		guide.update(IN_HOUSE);
		assertFalse(sent.get(0).getData().containsKey("destination"));
		route(TREE);
		guide.update(IN_HOUSE);
		assertEquals("GRAND_EXCHANGE", sent.get(1).getData().get("destination"));
	}

	/** A new or renamed house teleport needs a row in poh-api-targets.tsv. */
	@Test
	public void everyHouseTeleportHasATarget()
	{
		Map<Integer, Set<Transport>> transports = ResourceLoader.transports();
		PohService.remapPohDestinations(transports);
		Set<String> missing = new TreeSet<>();
		int checked = 0;
		for (Set<Transport> group : transports.values())
		{
			for (Transport transport : group)
			{
				if (!PohService.isInsidePoh(transport.getOrigin()) || PohService.isInsidePoh(transport.getDestination()))
				{
					continue;
				}
				checked++;
				sent.clear();
				guide.refresh();
				sent.clear();
				route(transport);
				guide.update(IN_HOUSE);
				if (sent.isEmpty())
				{
					missing.add(transport.getDisplayInfo());
				}
			}
		}
		assertTrue("house teleports are loaded", checked > 200);
		assertEquals(Set.of(), missing);
	}
}
