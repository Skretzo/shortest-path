package shortestpath.overlay;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.List;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import org.junit.Before;
import org.junit.Test;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.PathStep;
import shortestpath.presentation.PathAnnotator;
import shortestpath.scheduler.PathScheduler;
import shortestpath.settings.ConfigKey;
import shortestpath.settings.Settings;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class MinigameSpellbookHighlightTest
{
	private Client client;
	private Settings settings;
	private Graphics2D graphics;
	private TestOverlay overlay;

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		settings = mock(Settings.class);
		PathScheduler scheduler = mock(PathScheduler.class);
		ActiveSearch search = mock(ActiveSearch.class);
		PathAnnotator annotator = mock(PathAnnotator.class);
		when(scheduler.getActiveSearch()).thenReturn(search);
		when(search.getPath()).thenReturn(List.of(new PathStep(1, null), new PathStep(2, null)));
		when(annotator.transportsForEdge(any(), any())).thenReturn(Set.of(minigameTransport()));

		Widget spellLayer = mock(Widget.class);
		Widget teleport = mock(Widget.class);
		when(client.getWidget(anyInt())).thenAnswer(invocation ->
		{
			int id = invocation.getArgument(0);
			if (id == InterfaceID.MagicSpellbook.SPELLLAYER)
			{
				return spellLayer;
			}
			return id == InterfaceID.MagicSpellbook.TELEPORT_MINIGAME_STANDARD ? teleport : null;
		});
		when(spellLayer.isHidden()).thenReturn(false);
		when(teleport.isHidden()).thenReturn(false);
		when(teleport.getBounds()).thenReturn(new Rectangle(50, 60, 20, 25));

		when(settings.bool(ConfigKey.HIGHLIGHT_SPELLBOOK_SPELLS)).thenReturn(false);
		when(settings.bool(ConfigKey.HIGHLIGHT_MINIGAME_TELEPORTS)).thenReturn(true);
		when(settings.get(ConfigKey.COLOUR_BANK_PICKUP_HIGHLIGHT)).thenReturn(Color.YELLOW);

		graphics = mock(Graphics2D.class);
		when(graphics.getStroke()).thenReturn(new BasicStroke());
		overlay = new TestOverlay(client, settings, scheduler, annotator);
	}

	@Test
	public void highlightsMinigameTeleportSpellUsingItsDedicatedSetting()
	{
		assertNull(overlay.render(graphics));

		verify(graphics).drawRect(50, 60, 19, 24);
	}

	@Test
	public void doesNotHighlightMinigameSpellWhenItsSettingIsDisabled()
	{
		when(settings.bool(ConfigKey.HIGHLIGHT_MINIGAME_TELEPORTS)).thenReturn(false);

		overlay.render(graphics);

		verify(graphics, never()).drawRect(anyInt(), anyInt(), anyInt(), anyInt());
	}

	private static Transport minigameTransport()
	{
		return new Transport.TransportBuilder()
			.type(TransportType.TELEPORTATION_MINIGAME)
			.displayInfo("Castle Wars Minigame Teleport")
			.build();
	}

	private static class TestOverlay extends SpellbookHighlightOverlay
	{
		TestOverlay(Client client, Settings settings, PathScheduler scheduler, PathAnnotator annotator)
		{
			super(client, settings, scheduler, annotator);
		}

		@Override
		protected int getPlayerPathIndex(List<PathStep> path)
		{
			return 0;
		}
	}
}
