package shortestpath.scheduler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.PathfinderConfig;
import shortestpath.pathfinder.Target;
import shortestpath.pathfinder.Targets;
import shortestpath.requirement.model.ItemRequirement;
import shortestpath.requirement.model.TransportItems;
import shortestpath.sailing.SailingService;
import shortestpath.settings.Effect;
import shortestpath.settings.Settings;
import shortestpath.spirittree.TestTreeChange;

/**
 * Restarts asked for in one game tick. They wait in the client thread's queue, which RuneLite only runs once every
 * plugin has handled the tick ({@code Hooks.tick}), so another plugin's path or clear can come in between.
 */
public class PathSchedulerRestartTest
{
	private static final int START = WorldPointUtil.packWorldPoint(3164, 3483, 0);
	private static final int BANK = WorldPointUtil.packWorldPoint(3185, 3436, 0);
	private static final int LUMBRIDGE = WorldPointUtil.packWorldPoint(3222, 3218, 0);
	private static final int FALADOR = WorldPointUtil.packWorldPoint(2964, 3378, 0);

	private final Queue<Runnable> clientThreadQueue = new ArrayDeque<>();
	private final DebugState debugState = new DebugState();
	// Otherwise unstubbed, so every search fails to build and none loads the world data; it keeps its start and targets
	private final PathfinderConfig pathfinderConfig = mock(PathfinderConfig.class);
	private PathScheduler scheduler;
	private RefreshCoordinator coordinator;

	@Before
	public void showAPathToLumbridge()
	{
		ClientThread clientThread = mock(ClientThread.class);
		doAnswer(call -> clientThreadQueue.add(call.getArgument(0))).when(clientThread).invokeLater(any(Runnable.class));
		Settings settings = Settings.wrap(new TestShortestPathConfig());
		scheduler = new PathScheduler(mock(Client.class), clientThread, settings, mock(WorldMapPointManager.class), debugState);
		when(pathfinderConfig.filterLocations(any(), anyBoolean())).thenAnswer(call -> Targets.NONE.plus(call.getArgument(0)));
		scheduler.attach(pathfinderConfig, mock(SailingService.class), mock(QueryResponder.class));
		coordinator = new RefreshCoordinator(scheduler, settings);

		newPath(LUMBRIDGE);
		endTick();
		clearInvocations(pathfinderConfig);
	}

	@After
	public void shutDown()
	{
		scheduler.shutdown();
	}

	private static Targets at(Integer... targets)
	{
		return Targets.at(Set.of(targets));
	}

	private void newPath(int target)
	{
		coordinator.targetRequest(START, at(target));
	}

	/** Opening the bank plans the shown path again, from the player's tile. */
	private void openBank()
	{
		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		coordinator.offRouteTick(BANK, false, WorldPointUtil.UNDEFINED);
	}

	private void endTick()
	{
		while (!clientThreadQueue.isEmpty())
		{
			clientThreadQueue.remove().run();
		}
	}

	@Test
	public void aNewPathStaysWhenTheBankOpensInTheSameTick()
	{
		newPath(FALADOR);
		openBank();
		endTick();

		assertEquals(at(FALADOR), scheduler.getActiveSearch().getTargets());
		// Only the search for Falador read the bank and settings; the one for Lumbridge stopped before that
		verify(pathfinderConfig).refresh();
	}

	@Test
	public void newRequiredItemsForTheShownPlaceStayWhenTheBankOpensInTheSameTick()
	{
		TransportItems spade = new TransportItems(List.of(new ItemRequirement(new int[]{ItemID.SPADE}, new int[0], new int[0], 1)));
		Targets lumbridgeWithSpade = Targets.of(List.of(Target.requiring(LUMBRIDGE, spade)));
		coordinator.targetRequest(START, lumbridgeWithSpade);
		openBank();
		endTick();

		assertEquals(lumbridgeWithSpade, scheduler.getActiveSearch().getTargets());
	}

	@Test
	public void aClearedPathStaysClearedWhenTheBankOpensInTheSameTick()
	{
		openBank();
		scheduler.setTarget(WorldPointUtil.UNDEFINED);
		endTick();

		assertNull(scheduler.getActiveSearch());
		assertNotEquals("pending", debugState.getRestart().outcome);
	}

	@Test
	public void aNewPathClearedInTheSameTickIsNotShown()
	{
		newPath(FALADOR);
		scheduler.clear();
		assertNull(scheduler.getActiveSearch());
		endTick();

		assertNull(scheduler.getActiveSearch());
	}

	@Test
	public void aNewPathStaysWhenThePlayerArrivesInTheSameTick()
	{
		newPath(FALADOR);
		coordinator.offRouteTick(LUMBRIDGE, false, WorldPointUtil.UNDEFINED);
		endTick();

		assertEquals(at(FALADOR), scheduler.getActiveSearch().getTargets());
	}

	@Test
	public void theLaterOfTwoNewPathsIsShown()
	{
		newPath(BANK);
		newPath(FALADOR);
		endTick();

		assertEquals(at(FALADOR), scheduler.getActiveSearch().getTargets());
	}

	@Test
	public void theLaterOfTwoReplansPicksTheStart()
	{
		coordinator.treeSetChanged(TestTreeChange.of("menu", Set.of(Effect.ROUTE_INVALIDATING)));
		openBank();
		endTick();

		assertEquals(BANK, scheduler.getActiveSearch().getStart());
	}

	@Test
	public void anAddedTargetJoinsTheShownOne()
	{
		scheduler.setStart(START);
		endTick();
		scheduler.setTarget(FALADOR, true);
		endTick();

		assertEquals(at(LUMBRIDGE, FALADOR), scheduler.getActiveSearch().getTargets());
	}

	@Test
	public void aTargetAddedWithNoPathShownStartsOne()
	{
		scheduler.setTarget(WorldPointUtil.UNDEFINED);
		scheduler.restart("add target", START, at(FALADOR), true);
		endTick();

		assertEquals(at(FALADOR), scheduler.getActiveSearch().getTargets());
	}
}
