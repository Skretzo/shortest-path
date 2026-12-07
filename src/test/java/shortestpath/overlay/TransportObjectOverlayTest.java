package shortestpath.overlay;

import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.NPC;
import net.runelite.api.NPCComposition;
import net.runelite.api.ObjectComposition;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.outline.ModelOutlineRenderer;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import org.junit.Before;
import org.junit.Test;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.PathStep;
import shortestpath.sailing.SailingService;
import shortestpath.scheduler.PathRenderState;
import shortestpath.scheduler.PathScheduler;
import shortestpath.presentation.PathAnnotator;
import shortestpath.settings.Settings;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

public class TransportObjectOverlayTest
{
	private static final Transport LADDER = new Transport.TransportBuilder()
		.origin(WorldPointUtil.packWorldPoint(3001, 3000, 0))
		.destination(WorldPointUtil.packWorldPoint(3001, 3000, 1))
		.objectInfo("Climb-up Ladder 16683")
		.build();

	private static PathStep walk(int x, int y, int plane)
	{
		return new PathStep(WorldPointUtil.packWorldPoint(x, y, plane), BankVisitState.CARRIED);
	}

	private static PathStep arrive(int x, int y, int plane, Transport transport)
	{
		return new PathStep(WorldPointUtil.packWorldPoint(x, y, plane), BankVisitState.CARRIED, transport);
	}

	@Test
	public void nextTransportIsTheFirstTransportAfterThePlayer()
	{
		List<PathStep> path = Arrays.asList(walk(3000, 3000, 0), walk(3001, 3000, 0),
			arrive(3001, 3000, 1, LADDER), walk(3002, 3000, 1));
		assertSame(LADDER, TransportObjectOverlay.nextTransport(path, 0));
		assertSame(LADDER, TransportObjectOverlay.nextTransport(path, 1));
	}

	@Test
	public void noNextTransportOnceItIsUsed()
	{
		List<PathStep> path = Arrays.asList(walk(3001, 3000, 0), arrive(3001, 3000, 1, LADDER),
			walk(3002, 3000, 1));
		assertNull(TransportObjectOverlay.nextTransport(path, 1));
	}

	@Test
	public void objectIdIsTheLastWordWhenItIsANumber()
	{
		assertEquals(16683, TransportObjectOverlay.objectId("Climb-up Ladder 16683"));
		assertEquals(37321, TransportObjectOverlay.objectId("Open Door 37321"));
		assertEquals(1330, TransportObjectOverlay.objectId("Charter Trader Crewmember 1330"));
	}

	@Test
	public void noObjectIdWithoutATrailingNumber()
	{
		assertEquals(-1, TransportObjectOverlay.objectId(null));
		assertEquals(-1, TransportObjectOverlay.objectId(""));
		assertEquals(-1, TransportObjectOverlay.objectId("16683"));
		assertEquals(-1, TransportObjectOverlay.objectId("Climb-up Staircase"));
		assertEquals(-1, TransportObjectOverlay.objectId("Climb-up Ladder "));
		assertEquals(-1, TransportObjectOverlay.objectId("Enter Cave 12a"));
		assertEquals(-1, TransportObjectOverlay.objectId("Enter Cave 99999999999"));
	}

	// Object actions below are from the game cache (2740)
	@Test
	public void optionToPickWhenALeftClickPicksAnother()
	{
		assertEquals("Climb-down", TransportObjectOverlay.optionToPick("Climb-down Staircase 16672",
			new String[]{"Climb", "Climb-up", "Climb-down", null, null}, false));
		assertEquals("Jump-down", TransportObjectOverlay.optionToPick("Jump-down Railing 28374",
			new String[]{"Inspect", "Jump-down", null, null, null}, false));
	}

	@Test
	public void noOptionToPickWhenALeftClickPicksIt()
	{
		assertNull(TransportObjectOverlay.optionToPick("Climb over Broken cart 28931",
			new String[]{null, "Climb over", null, null, null}, false));
		assertNull(TransportObjectOverlay.optionToPick("Climb Staircase 16672",
			new String[]{"Climb", "Climb-up", "Climb-down", null, null}, false));
	}

	@Test
	public void leftClickOptionWhenAskedFor()
	{
		assertEquals("Climb", TransportObjectOverlay.optionToPick("Climb Staircase 16672",
			new String[]{"Climb", "Climb-up", "Climb-down", null, null}, true));
		assertEquals("Climb-down", TransportObjectOverlay.optionToPick("Climb-down Staircase 16672",
			new String[]{"Climb", "Climb-up", "Climb-down", null, null}, true));
	}

	@Test
	public void noOptionToPickWhenTheObjectLacksIt()
	{
		assertNull(TransportObjectOverlay.optionToPick("Climb-up Ladder 16683",
			new String[]{"Open", "Close", null, null, null}, false));
		assertNull(TransportObjectOverlay.optionToPick("Climb-up Ladder 16683", null, false));
		assertNull(TransportObjectOverlay.optionToPick(null, new String[]{"Climb-up"}, false));
	}

	@Test
	public void longestOptionWinsWhenOneStartsAnother()
	{
		String[] actions = {"Climb", "Climb over", null, null, null};
		assertEquals("Climb over", TransportObjectOverlay.optionToPick("Climb over Broken cart 28931", actions, true));
		assertEquals("Climb over", TransportObjectOverlay.optionToPick("Climb over Broken cart 28931", actions, false));
		// The same holds when the longer option is listed first
		assertEquals("Climb over", TransportObjectOverlay.optionToPick("Climb over Broken cart 28931",
			new String[]{"Climb over", "Climb", null, null, null}, true));
	}

	@Test
	public void optionMatchesIgnoringCaseAndKeepsTheActionsCasing()
	{
		String[] actions = {"Climb", "Climb-up", "Climb-down", null, null};
		assertEquals("Climb-down", TransportObjectOverlay.optionToPick("climb-down Staircase 16672", actions, false));
		assertEquals("Climb-down", TransportObjectOverlay.optionToPick("CLIMB-DOWN Staircase 16672", actions, false));
		assertNull(TransportObjectOverlay.optionToPick("climb Staircase 16672", actions, false));
		assertEquals("Climb", TransportObjectOverlay.optionToPick("climb Staircase 16672", actions, true));
	}

	@Test
	public void emptyActionsAreNotTheLeftClickOption()
	{
		assertNull(TransportObjectOverlay.optionToPick("Open Door 1", new String[]{"", "Open", null, null, null}, false));
		assertEquals("Open", TransportObjectOverlay.optionToPick("Open Door 1", new String[]{"", "Open", null, null, null}, true));
		assertNull(TransportObjectOverlay.optionToPick(" Door 1", new String[]{"", "Open", null, null, null}, true));
	}

	// The overlay itself, drawn against a one-tile scene with the plugin's transcript recorder
	private static final int BASE = 3200;
	private static final int ORIGIN = WorldPointUtil.packWorldPoint(BASE + 20, BASE + 20, 0);
	private static final Rectangle CLICKBOX = new Rectangle(100, 200, 40, 30);

	private Client client;
	private Tile tile;
	private ObjectComposition composition;
	private GameObject object;
	private WorldView view;
	private TestShortestPathConfig config;
	private Settings settings;
	private TransportObjectOverlay overlay;
	private ActiveSearch search;
	private int tick;

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		view = mock(WorldView.class);
		Scene scene = mock(Scene.class);
		when(client.getTopLevelWorldView()).thenReturn(view);
		when(view.getPlane()).thenReturn(0);
		when(view.getSizeX()).thenReturn(104);
		when(view.getSizeY()).thenReturn(104);
		when(view.getBaseX()).thenReturn(BASE);
		when(view.getBaseY()).thenReturn(BASE);
		when(view.getScene()).thenReturn(scene);
		Tile[][][] tiles = new Tile[1][104][104];
		tile = mock(Tile.class);
		tiles[0][20][20] = tile;
		when(scene.getTiles()).thenReturn(tiles);
		when(tile.getGameObjects()).thenReturn(new GameObject[0]);
		doReturn(mock(IndexedObjectSet.class)).when(view).npcs();

		object = mock(GameObject.class);
		when(object.getId()).thenReturn(16672);
		when(object.getClickbox()).thenReturn(CLICKBOX);
		composition = mock(ObjectComposition.class);
		when(client.getObjectDefinition(anyInt())).thenReturn(composition);
		when(composition.getActions()).thenReturn(new String[]{"Climb", "Climb-up", "Climb-down", null, null});
		when(tile.getGameObjects()).thenReturn(new GameObject[]{object});

		search = mock(ActiveSearch.class);
		when(search.isDone()).thenReturn(true);
		PathScheduler scheduler = mock(PathScheduler.class);
		when(scheduler.getActiveSearch()).thenReturn(search);
		config = new TestShortestPathConfig();
		settings = Settings.wrap(config);
		overlay = new TransportObjectOverlay(client, settings, scheduler, mock(PathAnnotator.class),
			mock(ModelOutlineRenderer.class), new PathRenderState(scheduler, mock(SailingService.class), settings));
		when(client.getTickCount()).thenAnswer(inv -> tick);
	}

	private static Transport staircase(TransportType type, String objectInfo)
	{
		return new Transport.TransportBuilder().origin(ORIGIN)
			.destination(WorldPointUtil.packWorldPoint(BASE + 20, BASE + 20, 1)).type(type).objectInfo(objectInfo).build();
	}

	/** The text the overlay draws for the transport, one entry per drawString call. */
	private List<String> drawn(Transport transport)
	{
		List<String> transcript = new ArrayList<>();
		Graphics2D graphics = new RecordingGraphics2D(new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB).createGraphics(),
			transcript);
		List<PathStep> path = Arrays.asList(walk(BASE + 20, BASE + 19, 0), arrive(BASE + 20, BASE + 20, 1, transport));
		overlay.drawHighlights(graphics, path, 0, search);
		List<String> text = new ArrayList<>();
		for (String line : transcript)
		{
			if (line.startsWith("drawString"))
			{
				text.add(line.substring(line.indexOf('"'), line.lastIndexOf('"') + 1));
			}
		}
		return text;
	}

	@Test
	public void drawsTheOptionToPickAboveTheObject()
	{
		List<String> text = drawn(staircase(TransportType.TRANSPORT, "Climb-down Staircase 16672"));
		assertEquals(Arrays.asList("\"Climb-down\"", "\"Climb-down\""), text);
	}

	@Test
	public void drawsNothingWhenALeftClickPicksTheOption()
	{
		assertEquals(Arrays.asList(), drawn(staircase(TransportType.TRANSPORT, "Climb Staircase 16672")));
	}

	@Test
	public void drawsTheLeftClickOptionOnceTheSettingIsOn()
	{
		settings.applyOverrides(Map.of("showLeftClickOption", true));
		assertEquals(Arrays.asList("\"Climb\"", "\"Climb\""), drawn(staircase(TransportType.TRANSPORT, "Climb Staircase 16672")));
	}

	@Test
	public void drawsNothingForFairyRingsWhateverTheSetting()
	{
		Transport ring = staircase(TransportType.FAIRY_RING, "Climb-down Staircase 16672");
		assertEquals(Arrays.asList(), drawn(ring));
		tick++;
		settings.applyOverrides(Map.of("showLeftClickOption", true));
		assertEquals(Arrays.asList(), drawn(ring));
	}

	@Test
	public void readsTheActionsOfTheFormTheObjectIsIn()
	{
		ObjectComposition form = mock(ObjectComposition.class);
		when(form.getActions()).thenReturn(new String[]{"Open", "Climb-down", null, null, null});
		when(composition.getImpostorIds()).thenReturn(new int[]{1, 2});
		when(composition.getImpostor()).thenReturn(form);
		when(composition.getActions()).thenReturn(new String[]{"Climb-down", "Open", null, null, null});
		assertEquals(2, drawn(staircase(TransportType.TRANSPORT, "Climb-down Staircase 16672")).size());
	}

	@Test
	public void drawsNothingWithoutAClickbox()
	{
		when(object.getClickbox()).thenReturn(null);
		assertEquals(Arrays.asList(), drawn(staircase(TransportType.TRANSPORT, "Climb-down Staircase 16672")));
	}

	@Test
	public void drawsAboveAnNpcsConvexHull()
	{
		when(tile.getGameObjects()).thenReturn(new GameObject[0]);
		NPC npc = mock(NPC.class);
		NPCComposition npcComposition = mock(NPCComposition.class);
		when(npc.getId()).thenReturn(16672);
		when(npc.getLocalLocation()).thenReturn(new LocalPoint((20 << 7) + 64, (20 << 7) + 64));
		when(npc.getWorldLocation()).thenReturn(new WorldPoint(BASE + 20, BASE + 20, 0));
		when(npc.getTransformedComposition()).thenReturn(npcComposition);
		when(npcComposition.getActions()).thenReturn(new String[]{"Talk-to", "Travel", null, null, null});
		when(npc.getConvexHull()).thenReturn(new Polygon(new int[]{10, 50, 30}, new int[]{300, 300, 340}, 3));
		IndexedObjectSet<NPC> npcs = mock(IndexedObjectSet.class);
		when(npcs.iterator()).thenAnswer(inv -> Arrays.asList(npc).iterator());
		doReturn(npcs).when(view).npcs();
		List<String> text = drawn(staircase(TransportType.TRANSPORT, "Travel Captain 16672"));
		assertEquals(Arrays.asList("\"Travel\"", "\"Travel\""), text);
	}
}
