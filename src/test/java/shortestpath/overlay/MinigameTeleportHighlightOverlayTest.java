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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

public class MinigameTeleportHighlightOverlayTest
{
	private Client client;
	private Settings settings;
	private PathAnnotator annotator;
	private Graphics2D graphics;
	private Widget minigames;
	private Widget content;
	private Widget row;
	private TestOverlay overlay;

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		settings = mock(Settings.class);
		annotator = mock(PathAnnotator.class);
		PathScheduler scheduler = mock(PathScheduler.class);
		ActiveSearch search = mock(ActiveSearch.class);
		when(scheduler.getActiveSearch()).thenReturn(search);
		when(search.getPath()).thenReturn(List.of(new PathStep(1, null), new PathStep(2, null)));

		minigames = mock(Widget.class);
		content = mock(Widget.class);
		row = mock(Widget.class);
		when(client.getWidget(anyInt())).thenAnswer(invocation ->
		{
			int id = invocation.getArgument(0);
			if (id == InterfaceID.Minigames.UNIVERSE)
			{
				return minigames;
			}
			if (id == InterfaceID.Minigames.CONTENT)
			{
				return content;
			}
			return id == InterfaceID.Minigames.MINIGAME_1 ? row : null;
		});
		when(minigames.isHidden()).thenReturn(false);
		when(content.isHidden()).thenReturn(false);
		when(content.getBounds()).thenReturn(new Rectangle(0, 0, 25, 30));
		when(row.isHidden()).thenReturn(false);
		when(row.getText()).thenReturn(null);
		when(row.getStaticChildren()).thenReturn(new Widget[0]);
		when(row.getDynamicChildren()).thenReturn(new Widget[0]);
		when(row.getNestedChildren()).thenReturn(new Widget[0]);
		when(row.getBounds()).thenReturn(new Rectangle(10, 20, 30, 40));

		when(settings.bool(ConfigKey.HIGHLIGHT_MINIGAME_TELEPORTS)).thenReturn(true);
		when(settings.get(ConfigKey.COLOUR_BANK_PICKUP_HIGHLIGHT)).thenReturn(Color.YELLOW);
		when(annotator.transportsForEdge(org.mockito.ArgumentMatchers.any(),
			org.mockito.ArgumentMatchers.any())).thenReturn(Set.of(minigameTransport()));

		graphics = mock(Graphics2D.class);
		when(graphics.getStroke()).thenReturn(new BasicStroke());
		overlay = new TestOverlay(client, settings, scheduler, annotator);
	}

	@Test
	public void highlightsMatchingMinigameTextInRowChildren()
	{
		Widget title = mock(Widget.class);
		when(title.getText()).thenReturn("  Castle   Wars ");
		when(title.isHidden()).thenReturn(false);
		when(title.getStaticChildren()).thenReturn(new Widget[0]);
		when(title.getDynamicChildren()).thenReturn(new Widget[0]);
		when(title.getNestedChildren()).thenReturn(new Widget[0]);
		when(row.getNestedChildren()).thenReturn(new Widget[]{title});

		assertNull(overlay.render(graphics));

		verify(graphics).drawRect(8, 18, 33, 43);
		verify(graphics).clip(new Rectangle(0, 0, 25, 30));
	}

	@Test
	public void doesNotHighlightAnUnrelatedMinigame()
	{
		Widget title = mock(Widget.class);
		when(title.getText()).thenReturn("Nightmare Zone");
		when(title.isHidden()).thenReturn(false);
		when(title.getStaticChildren()).thenReturn(new Widget[0]);
		when(title.getDynamicChildren()).thenReturn(new Widget[0]);
		when(title.getNestedChildren()).thenReturn(new Widget[0]);
		when(row.getNestedChildren()).thenReturn(new Widget[]{title});

		overlay.render(graphics);

		verify(graphics, never()).drawRect(anyInt(), anyInt(), anyInt(), anyInt());
	}

	@Test
	public void matchesMinigameNameBeforeTransportQualifier()
	{
		when(annotator.transportsForEdge(org.mockito.ArgumentMatchers.any(),
			org.mockito.ArgumentMatchers.any())).thenReturn(Set.of(transport(
				"Rat Pits Minigame Teleport: 1. Ardougne")));
		Widget title = mock(Widget.class);
		when(title.getText()).thenReturn("Rat Pits");
		when(title.isHidden()).thenReturn(false);
		when(title.getStaticChildren()).thenReturn(new Widget[0]);
		when(title.getDynamicChildren()).thenReturn(new Widget[0]);
		when(title.getNestedChildren()).thenReturn(new Widget[0]);
		when(row.getNestedChildren()).thenReturn(new Widget[]{title});

		overlay.render(graphics);

		verify(graphics).drawRect(8, 18, 33, 43);
	}

	private static Transport minigameTransport()
	{
		return transport("Castle Wars Minigame Teleport");
	}

	private static Transport transport(String displayInfo)
	{
		return new Transport.TransportBuilder()
			.type(TransportType.TELEPORTATION_MINIGAME)
			.displayInfo(displayInfo)
			.build();
	}

	private static class TestOverlay extends MinigameTeleportHighlightOverlay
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
