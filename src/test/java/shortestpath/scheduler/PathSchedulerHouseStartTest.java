package shortestpath.scheduler;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import shortestpath.pathfinder.Targets;
import shortestpath.poh.PohService;
import shortestpath.settings.Settings;

/** Where a route starts when the player picks a target. */
public class PathSchedulerHouseStartTest
{
	private static final int TARGET = WorldPointUtil.packWorldPoint(3200, 3200, 0);

	private static int startFrom(int x, int y)
	{
		Client client = mock(Client.class);
		Player player = mock(Player.class);
		WorldView view = mock(WorldView.class);
		when(client.getLocalPlayer()).thenReturn(player);
		when(client.getWorldView(anyInt())).thenReturn(view);
		when(client.getTopLevelWorldView()).thenReturn(view);
		when(view.getId()).thenReturn(WorldView.TOPLEVEL);
		when(view.getBaseX()).thenReturn(x - 50);
		when(view.getBaseY()).thenReturn(y - 50);
		when(player.getWorldView()).thenReturn(view);
		when(player.getLocalLocation()).thenReturn(new LocalPoint(50 << 7, 50 << 7, WorldView.TOPLEVEL));
		PathScheduler scheduler = spy(new PathScheduler(client, mock(ClientThread.class),
			Settings.wrap(new TestShortestPathConfig()), mock(WorldMapPointManager.class), new DebugState()));
		doNothing().when(scheduler).restart(anyString(), anyInt(), any(Targets.class), anyBoolean());

		scheduler.setTarget(TARGET);

		ArgumentCaptor<Integer> start = ArgumentCaptor.forClass(Integer.class);
		verify(scheduler).restart(anyString(), start.capture(), any(Targets.class), anyBoolean());
		return start.getValue();
	}

	@Test
	public void aTargetPickedInTheHouseStartsWhereItsTeleportsAre()
	{
		assertEquals(WorldPointUtil.packWorldPoint(PohService.POH_LANDING_X, PohService.POH_LANDING_Y, 0),
			startFrom(1900, 7060));
	}

	@Test
	public void aTargetPickedElsewhereStartsAtThePlayer()
	{
		assertEquals(WorldPointUtil.packWorldPoint(3100, 3300, 0), startFrom(3100, 3300));
	}
}
