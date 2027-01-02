package shortestpath.overlay;

import shortestpath.debug.DebugConfig;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import net.runelite.api.CameraFocusableEntity;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.ItemComposition;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.Scene;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetInfo;
import net.runelite.api.worldmap.WorldMap;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.util.AsyncBufferedImage;

import shortestpath.ItemVariations;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.PathfinderConfig;
import shortestpath.pathfinder.PathfinderResult;
import shortestpath.pathfinder.Targets;
import shortestpath.requirement.model.TransportItems;
import shortestpath.presentation.RoutePlan;
import shortestpath.presentation.PathAnnotator;
import shortestpath.requirement.PlayerStateSource;
import shortestpath.sailing.SailingService;
import shortestpath.sailing.SailingTestServices;
import shortestpath.sailing.SailingState;
import shortestpath.scheduler.PathRenderState;
import shortestpath.scheduler.PathScheduler;
import shortestpath.settings.Settings;
import shortestpath.settings.TestSettings;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;
import shortestpath.widgets.WidgetGeometry;
import shortestpath.widgets.WidgetTestServices;

/**
 * Golden-master transcripts over every overlay render path this phase touches:
 * the five {@code PathTileOverlay} style arms, {@code drawTransportInfo} arms,
 * {@code renderTransports}, the map/minimap/tooltip overlays, and the highlight
 * trio — each recorded through {@link RecordingGraphics2D} on the pre-change
 * tree so the consolidation proves call-for-call equality.
 * <p>
 * {@code Perspective} runs real against camera/viewport/tile-height stubs
 * (Mockito 3.4.6 cannot mock statics); the {@code @Before} calibration assert
 * guarantees a canned tile projects, so an empty transcript can never read as
 * a pass. Regenerate goldens for a deliberate draw change with
 * {@code TRANSCRIPT_REGEN=1 ./gradlew -p shortest-path test --tests '*OverlayTranscriptTest*'}
 * — see {@link TranscriptGolden}.
 */
public class OverlayTranscriptTest
{
	// Scene: base (3200,3200), 104x104 tiles. Canned path sits mid-scene.
	private static final int BASE = 3200;
	// Camera calibration (frozen — verified on-screen by the @Before assert):
	// level camera (pitch 0, yaw 0) 8 tiles south of the path start, 800 scale
	// on a 765x503 viewport puts every canned tile past the z1 >= 50 guard.
	private static final int CAM_X = (20 << 7) + 64;
	private static final int CAM_Y = ((20 << 7) + 64) - 1024;

	private static int packed(int x, int y)
	{
		return WorldPointUtil.packWorldPoint(x, y, 0);
	}

	private static PathStep step(int x, int y)
	{
		return new PathStep(packed(x, y), null);
	}

	/** The shared five-step path: three walking tiles, a jump, one more tile. */
	private static List<PathStep> defaultPath()
	{
		return List.of(step(BASE + 20, BASE + 20), step(BASE + 21, BASE + 20),
			step(BASE + 22, BASE + 20), step(BASE + 35, BASE + 22), step(BASE + 36, BASE + 22));
	}

	/**
	 * The default path with a bank visit two tiles ahead of the player, who stands on its first
	 * step: the step before the switch to banked items and the first banked step share the bank tile.
	 */
	private static List<PathStep> bankedPath()
	{
		return List.of(new PathStep(packed(BASE + 20, BASE + 20), BankVisitState.CARRIED),
			new PathStep(packed(BASE + 21, BASE + 20), BankVisitState.CARRIED),
			new PathStep(packed(BASE + 22, BASE + 20), BankVisitState.CARRIED),
			new PathStep(packed(BASE + 22, BASE + 20), BankVisitState.BANKED),
			new PathStep(packed(BASE + 35, BASE + 22), BankVisitState.BANKED),
			new PathStep(packed(BASE + 36, BASE + 22), BankVisitState.BANKED));
	}

	private Client client;
	private WorldView wv;
	private PathScheduler scheduler;
	private ActiveSearch search;
	private PathAnnotator annotator;
	private PathfinderConfig pathfinderConfig;
	private ItemManager itemManager;
	private SailingService sailing;
	private SpriteManager spriteManager;
	private WidgetGeometry geometry;
	private TestShortestPathConfig config;
	private Settings settings;
	private PathRenderState renderState;
	private Map<Integer, Widget> widgets;
	private PathTileOverlay tileOverlay;
	private Injector injector;

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		wv = mock(WorldView.class);
		Scene scene = mock(Scene.class);
		when(client.getTopLevelWorldView()).thenReturn(wv);
		when(client.getWorldView(anyInt())).thenReturn(wv);
		when(wv.getId()).thenReturn(WorldView.TOPLEVEL);
		when(wv.isTopLevel()).thenReturn(true);
		when(wv.isInstance()).thenReturn(false);
		when(wv.getPlane()).thenReturn(0);
		when(wv.getSizeX()).thenReturn(104);
		when(wv.getSizeY()).thenReturn(104);
		when(wv.getBaseX()).thenReturn(BASE);
		when(wv.getBaseY()).thenReturn(BASE);
		when(wv.getTileHeights()).thenReturn(new int[4][106][106]);
		when(wv.getTileSettings()).thenReturn(new byte[4][106][106]);
		when(wv.getScene()).thenReturn(scene);
		when(scene.getExtendedTileSettings()).thenReturn(new byte[4][184][184]);
		when(wv.getTileHeight(anyInt(), anyInt(), anyInt())).thenReturn(0);

		when(client.getScale()).thenReturn(800);
		when(client.getViewportWidth()).thenReturn(765);
		when(client.getViewportHeight()).thenReturn(503);
		when(client.getCameraX()).thenReturn(CAM_X);
		when(client.getCameraY()).thenReturn(CAM_Y);
		when(client.getCameraZ()).thenReturn(0);
		when(client.getCameraPitch()).thenReturn(0);
		when(client.getCameraYaw()).thenReturn(0);
		when(client.getMinimapZoom()).thenReturn(4.0);
		when(client.getCameraYawTarget()).thenReturn(0);
		when(client.isResized()).thenReturn(false);
		when(client.getMouseCanvasPosition()).thenReturn(new Point(-1, -1));

		CameraFocusableEntity focus = mock(CameraFocusableEntity.class);
		when(focus.getCameraFocus()).thenReturn(new LocalPoint(CAM_X, CAM_Y + 1024));
		when(client.getCameraFocusEntity()).thenReturn(focus);

		Player player = mock(Player.class);
		when(player.getLocalLocation()).thenReturn(new LocalPoint(CAM_X, CAM_Y + 1024));
		when(player.getWorldLocation()).thenReturn(new WorldPoint(BASE + 20, BASE + 20, 0));
		when(client.getLocalPlayer()).thenReturn(player);

		widgets = new HashMap<>();
		when(client.getWidget(anyInt())).thenAnswer(inv -> widgets.get(inv.getArgument(0)));
		when(client.getWidget(any(WidgetInfo.class)))
			.thenAnswer(inv -> widgets.get(((WidgetInfo) inv.getArgument(0)).getId()));

		search = mock(ActiveSearch.class);
		when(search.getPath()).thenReturn(defaultPath());
		when(search.getTargets()).thenReturn(Targets.at(Set.of(packed(BASE + 36, BASE + 22))));
		when(search.isDone()).thenReturn(true);
		// Mock default returns null here; render() iterates it at the
		// click-points gate — the stub is mandatory.
		when(search.getClickPoints()).thenReturn(List.of());

		scheduler = mock(PathScheduler.class);
		when(scheduler.getActiveSearch()).thenReturn(search);

		sailing = mock(SailingService.class);
		when(sailing.getState()).thenReturn(SailingState.EMPTY);

		config = new TestShortestPathConfig();
		settings = TestSettings.wrap(config);
		renderState = new PathRenderState(scheduler, sailing, settings);

		annotator = mock(PathAnnotator.class);
		pathfinderConfig = mock(PathfinderConfig.class);
		when(annotator.getPathfinderConfig()).thenReturn(pathfinderConfig);
		when(pathfinderConfig.getAllDisplayTransports()).thenReturn(new PrimitiveIntHashMap<>(8));
		when(pathfinderConfig.getTransports()).thenReturn(new PrimitiveIntHashMap<>(8));
		when(annotator.nextPathStep(any(), anyInt())).thenAnswer(inv ->
		{
			List<PathStep> path = inv.getArgument(0);
			int i = inv.getArgument(1);
			return i >= 0 && i + 1 < path.size() ? path.get(i + 1) : null;
		});
		when(annotator.transportsForEdge(any(), any())).thenReturn(Set.of());

		itemManager = mock(ItemManager.class);
		// A real AsyncBufferedImage — a mock's null internals NPE the real
		// drawImage pipeline (BufImgSurfaceData) mid-render.
		AsyncBufferedImage img = new AsyncBufferedImage(mock(ClientThread.class), 8, 8,
			BufferedImage.TYPE_INT_ARGB);
		when(itemManager.getImage(anyInt())).thenReturn(img);
		when(itemManager.getItemOutline(anyInt(), anyInt(), any(Color.class)))
			.thenReturn(new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB));
		ItemComposition def = mock(ItemComposition.class);
		when(def.getName()).thenReturn("Rune scimitar");
		when(client.getItemDefinition(anyInt())).thenReturn(def);

		spriteManager = mock(SpriteManager.class);
		geometry = WidgetTestServices.geometry(client, spriteManager);

		injector = Guice.createInjector(new AbstractModule()
		{
			@Override
			protected void configure()
			{
				bind(Client.class).toInstance(client);
				bind(shortestpath.ShortestPathPlugin.class).toProvider(() -> mock(shortestpath.ShortestPathPlugin.class));
				bind(net.runelite.client.ui.overlay.tooltip.TooltipManager.class)
					.toProvider(() -> mock(net.runelite.client.ui.overlay.tooltip.TooltipManager.class));
				bind(Settings.class).toInstance(settings);
				bind(DebugConfig.class).toInstance(new DebugConfig()
				{
				});
				bind(PathRenderState.class).toInstance(renderState);
				bind(PathScheduler.class).toInstance(scheduler);
				bind(PathAnnotator.class).toInstance(annotator);
				bind(ItemManager.class).toInstance(itemManager);
				bind(WidgetGeometry.class).toInstance(geometry);
			}
		});
		tileOverlay = injector.getInstance(PathTileOverlay.class);

		// A canned tile must project — otherwise every transcript is empty and
		// the goldens pass trivially.
		assertNotNull("fixture calibration: canned tile must project",
			Perspective.getCanvasTilePoly(client, new LocalPoint(CAM_X, CAM_Y + 1024)));
	}

	private void override(String key, Object value)
	{
		settings.applyOverrides(Map.of(key, value));
	}

	private void check(String scenario, Overlay... overlays)
	{
		List<String> transcript = new ArrayList<>();
		BufferedImage image = new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = new RecordingGraphics2D(image.createGraphics(), transcript);
		for (Overlay overlay : overlays)
		{
			overlay.render(g);
		}
		TranscriptGolden.compareOrRegen(scenario, transcript);
	}

	private void checkTileOverlay(String scenario)
	{
		check(scenario, tileOverlay);
	}

	private static Transport transport(int origin, int destination, TransportType type, String info)
	{
		return new Transport.TransportBuilder()
			.origin(origin)
			.destination(destination)
			.type(type)
			.displayInfo(info)
			.build();
	}

	// ---------------------------------------------------------------
	// PathTileOverlay — the five style arms
	// ---------------------------------------------------------------

	@Test
	public void tilesDefault()
	{
		override("showTileCounter", "Travelled");
		checkTileOverlay("tiles-default");
	}

	@Test
	public void tilesInstanced()
	{
		// Two instance chunks mapping the same template chunk -> every canned
		// tile maps twice, pinning the all-mapped-points iteration (not the
		// first-point shortcut drawLine/tileCenter take).
		enterInstance(10, 12);

		when(search.getPath()).thenReturn(List.of(step(3300, 3300), step(3301, 3300)));
		when(search.getTargets()).thenReturn(Targets.at(Set.of(packed(3301, 3300))));
		checkTileOverlay("tiles-instanced");
	}

	/** An instance whose chunks (n, n) all show the template tiles [3296..3303]^2, plane 0, rotation 0. */
	private void enterInstance(int... chunksShown)
	{
		WorldView iwv = mock(WorldView.class);
		Scene scene = mock(Scene.class);
		int[][][] chunks = new int[4][13][13];
		for (int chunk : chunksShown)
		{
			chunks[0][chunk][chunk] = (412 << 14) | (412 << 3);
		}
		when(client.getTopLevelWorldView()).thenReturn(iwv);
		when(client.getWorldView(anyInt())).thenReturn(iwv);
		when(iwv.getId()).thenReturn(WorldView.TOPLEVEL);
		when(iwv.isTopLevel()).thenReturn(true);
		when(iwv.isInstance()).thenReturn(true);
		when(iwv.getPlane()).thenReturn(0);
		when(iwv.getSizeX()).thenReturn(104);
		when(iwv.getSizeY()).thenReturn(104);
		when(iwv.getBaseX()).thenReturn(BASE);
		when(iwv.getBaseY()).thenReturn(BASE);
		when(iwv.getTileHeights()).thenReturn(new int[4][106][106]);
		when(iwv.getTileSettings()).thenReturn(new byte[4][106][106]);
		when(iwv.getScene()).thenReturn(scene);
		when(scene.getExtendedTileSettings()).thenReturn(new byte[4][184][184]);
		when(iwv.getTileHeight(anyInt(), anyInt(), anyInt())).thenReturn(0);
		when(iwv.getInstanceTemplateChunks()).thenReturn(chunks);
	}

	@Test
	public void lines()
	{
		override("pathStyle", "Lines");
		checkTileOverlay("lines");
	}

	@Test
	public void sailingLegRunsThroughWhereTheBoatSitsInItsTile()
	{
		// A leg from tile 20,20 to 24,21 in the scene, then a walk to 26,21. The boat sits 32 units east and 64 south of
		// its tile's centre. The level camera puts a point at x = 382 + 800 * east / north, both seen from the camera:
		// the leg runs from 382 + 800 * 32 / 960 = 408 to 382 + 800 * 544 / 1088 = 782. The walk starts and ends at
		// tile centres: from 382 + 800 * 512 / 1152 = 737 to 382 + 800 * 768 / 1152 = 915.
		override("pathStyle", "Lines");
		when(scheduler.getSailingPivotX()).thenReturn(32);
		when(scheduler.getSailingPivotY()).thenReturn(-64);
		when(search.getPath()).thenReturn(List.of(
			PathStep.sailing(packed(BASE + 20, BASE + 20), BankVisitState.CARRIED),
			PathStep.sailing(packed(BASE + 24, BASE + 21), BankVisitState.CARRIED),
			new PathStep(packed(BASE + 26, BASE + 21), BankVisitState.CARRIED)));
		when(search.getTargets()).thenReturn(Targets.at(Set.of(packed(BASE + 26, BASE + 21))));
		checkTileOverlay("sailing-leg-boat-offset");
	}

	@Test
	public void arrowLine()
	{
		// ArrowHead.draw's graphics.create()/dispose() tunnel lands here.
		override("pathStyle", "Arrow line");
		checkTileOverlay("arrow-line");
	}

	@Test
	public void turnMarkers()
	{
		override("pathStyle", "Turn markers");
		checkTileOverlay("turn-markers");
	}

	@Test
	public void tracer()
	{
		// The moving marker's index is wall-clock phased: tracerWindow caps at
		// 60, so a 61-step path makes every index have a successor (the
		// arrowhead always draws), and identical steps pin its coordinates.
		override("pathStyle", "Tracer");
		when(search.getPath()).thenReturn(Collections.nCopies(61, step(BASE + 20, BASE + 20)));
		checkTileOverlay("tracer");
	}

	@Test
	public void spriteMarkers()
	{
		override("pathStyle", "Sprite markers");
		checkTileOverlay("sprite-markers");
	}

	// ---------------------------------------------------------------
	// drawTransportInfo arms
	// ---------------------------------------------------------------

	@Test
	public void infoUnreachable()
	{
		// Target far past the unreachable threshold -> the banner label draws
		// and every step's drawTransportInfo early-returns.
		when(search.getTargets()).thenReturn(Targets.at(Set.of(packed(BASE + 95, BASE + 95))));
		checkTileOverlay("info-unreachable");
	}

	@Test
	public void infoMissingItems()
	{
		when(annotator.getMissingTargetItemsText(search))
			.thenReturn("Not found in inventory or bank: Spade");
		checkTileOverlay("info-missing-items");
	}

	@Test
	public void missingItemsAreDrawnAboveTheTransportsOnThePlayersTile()
	{
		showTwoTransportsPerStep();
		assertStacked("Fairy ring: DIQ", "Spirit tree: Gnome Stronghold", MISSING);
	}

	@Test
	public void missingItemsAreDrawnAboveTheTransportsInAnInstance()
	{
		// The player's scene tile 20,20 shows the template tile 3300,3300, where the path starts
		enterInstance(2);
		when(search.getPath()).thenReturn(List.of(step(3300, 3300), step(3301, 3300)));
		when(search.getTargets()).thenReturn(Targets.at(Set.of(packed(3301, 3300))));
		showTwoTransportsPerStep();
		assertStacked("Fairy ring: DIQ", "Spirit tree: Gnome Stronghold", MISSING);
	}

	@Test
	public void missingItemsAreDrawnAboveTheHouseExit()
	{
		when(search.getPath()).thenReturn(List.of(step(1860, 7050), step(1861, 7050), step(1862, 7050)));
		when(search.getTargets()).thenReturn(Targets.at(Set.of(packed(1862, 7050))));
		when(client.getLocalPlayer().getWorldLocation()).thenReturn(new WorldPoint(1861, 7050, 0));
		when(annotator.getPohExitInfo(anyInt(), any(), anyInt())).thenReturn("Nexus: Varrock");
		assertStacked("Exit: Nexus: Varrock", MISSING);
	}

	private static final String MISSING = "Not found in inventory or bank: Spade";

	private void showTwoTransportsPerStep()
	{
		Set<Transport> transports = new LinkedHashSet<>(List.of(
			transport(packed(BASE + 20, BASE + 20), packed(BASE + 21, BASE + 20),
				TransportType.FAIRY_RING, "Fairy ring: DIQ"),
			transport(packed(BASE + 20, BASE + 20), packed(BASE + 21, BASE + 20),
				TransportType.SPIRIT_TREE, "Spirit tree: Gnome Stronghold")));
		when(annotator.transportsForEdge(any(), any())).thenReturn(transports);
		when(annotator.formatTransportDisplay(any()))
			.thenAnswer(inv -> ((Transport) inv.getArgument(0)).getDisplayInfo());
	}

	/** Checks that the labels on the player's tile sit one line above each other, the first at the bottom. */
	private void assertStacked(String... labels)
	{
		when(annotator.getMissingTargetItemsText(search)).thenReturn(MISSING);
		List<String> transcript = new ArrayList<>();
		Graphics2D graphics = new RecordingGraphics2D(
			new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB).createGraphics(), transcript);
		tileOverlay.render(graphics);

		int bottom = labelY(transcript, labels[0]);
		int lineHeight = (int) graphics.getFontMetrics().getStringBounds(MISSING, graphics).getHeight() + 3;
		for (int i = 1; i < labels.length; i++)
		{
			assertEquals(labels[i], bottom - i * lineHeight, labelY(transcript, labels[i]));
		}
		graphics.dispose();
	}

	/** The height at which the text was first drawn, for its shadow. The path starts on the player's tile, so that's there. */
	private static int labelY(List<String> transcript, String text)
	{
		String start = "drawString \"" + text + "\" @";
		String line = transcript.stream().filter(l -> l.startsWith(start)).findFirst().orElseThrow(AssertionError::new);
		return (int) Double.parseDouble(line.substring(start.length()).split("[, ]")[1]);
	}

	@Test
	public void infoPohExit()
	{
		when(search.getPath()).thenReturn(List.of(
			step(1860, 7050), step(1861, 7050), step(1862, 7050)));
		when(search.getTargets()).thenReturn(Targets.at(Set.of(packed(1862, 7050))));
		when(client.getLocalPlayer().getWorldLocation()).thenReturn(new WorldPoint(1861, 7050, 0));
		when(annotator.getPohExitInfo(anyInt(), any(), anyInt()))
			.thenReturn("Nexus: Lumbridge Home Teleport");
		checkTileOverlay("info-poh-exit");
	}

	@Test
	public void aRouteThroughTheHouseTwiceShowsOneExit()
	{
		// Through the house to a bank, then back through the house to the fairy ring.
		// The player is in the house on the first visit: they haven't banked yet
		int house = packed(1860, 7050), inside = packed(1861, 7050), bank = packed(BASE + 21, BASE + 20);
		int bankIndex = 4;
		when(search.getPath()).thenReturn(List.of(
			new PathStep(packed(BASE + 20, BASE + 20), BankVisitState.CARRIED),
			new PathStep(house, BankVisitState.CARRIED),
			new PathStep(inside, BankVisitState.CARRIED),
			new PathStep(bank, BankVisitState.CARRIED),
			new PathStep(bank, BankVisitState.BANKED),
			new PathStep(house, BankVisitState.BANKED),
			new PathStep(inside, BankVisitState.BANKED),
			new PathStep(packed(BASE + 36, BASE + 22), BankVisitState.BANKED)));
		when(search.getTargets()).thenReturn(Targets.at(Set.of(packed(BASE + 36, BASE + 22))));
		when(client.getLocalPlayer().getWorldLocation()).thenReturn(new WorldPoint(1861, 7050, 0));
		when(annotator.getPohExitInfo(anyInt(), any(), anyInt())).thenAnswer(inv ->
			(int) inv.getArgument(2) < bankIndex ? "Nexus: Varrock" : "Fairy Ring CKS");

		List<String> transcript = new ArrayList<>();
		Graphics2D graphics = new RecordingGraphics2D(
			new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB).createGraphics(), transcript);
		tileOverlay.render(graphics);
		graphics.dispose();

		List<String> exits = transcript.stream()
			.filter(line -> line.startsWith("drawString \"Exit: "))
			.map(line -> line.substring("drawString \"".length(), line.indexOf('"', "drawString \"".length())))
			.collect(Collectors.toList());
		// Each label is drawn twice, its shadow then itself
		assertEquals(List.of("Exit: Nexus: Varrock", "Exit: Nexus: Varrock"), exits);
	}

	@Test
	public void infoBankPickup()
	{
		RoutePlan.BankStop pickup = new RoutePlan.BankStop(2, packed(BASE + 22, BASE + 20), List.of("2 Rune scimitar"), Set.of(4151));
		when(search.getPath()).thenReturn(bankedPath());
		when(annotator.getBankStop(any(), eq(2), any())).thenReturn(pickup);
		checkTileOverlay("info-bank-pickup");
	}

	@Test
	public void recoveryHintForASeaTargetIsDrawnAtBoardingInEveryStyle()
	{
		int dock = packed(BASE + 20, BASE + 20);
		String hint = "Recover boat (4125 gp), then board raft";
		Transport boat = transport(dock, packed(BASE + 30, BASE + 24), TransportType.SAILING, hint);
		List<PathStep> path = List.of(step(BASE + 20, BASE + 20),
			new PathStep(packed(BASE + 21, BASE + 20), shortestpath.pathfinder.BankVisitState.CARRIED,
				boat, true),
			PathStep.sailing(packed(BASE + 30, BASE + 24), shortestpath.pathfinder.BankVisitState.CARRIED));
		when(search.getPath()).thenReturn(path);
		org.mockito.Mockito.doCallRealMethod().when(annotator).nextPathStep(any(), anyInt());
		when(annotator.transportsForEdge(any(), any())).thenCallRealMethod();
		when(annotator.formatTransportDisplay(any())).thenCallRealMethod();
		for (String style : List.of("Tiles", "Lines", "Arrow line", "Turn markers", "Tracer", "Sprite markers"))
		{
			override("pathStyle", style);
			List<String> transcript = new ArrayList<>();
			Graphics2D graphics = new RecordingGraphics2D(
				new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB).createGraphics(), transcript);
			tileOverlay.render(graphics);
			graphics.dispose();
			org.junit.Assert.assertEquals(style + ": one label plus its shadow", 2,
				transcript.stream().filter(line -> line.contains("drawString") && line.contains(hint)).count());
		}
	}

	@Test
	public void infoBankPickupDrawnOnceAtTheBankVisit()
	{
		int bank = packed(BASE + 21, BASE + 20);
		int target = packed(BASE + 22, BASE + 20);
		List<PathStep> path = List.of(new PathStep(bank, BankVisitState.CARRIED),
			new PathStep(bank, BankVisitState.BANKED), new PathStep(target, BankVisitState.BANKED));
		RoutePlan.BankStop pickup = new RoutePlan.BankStop(0, packed(BASE + 21, BASE + 20), List.of("2 Rune scimitar"), Set.of(4151));
		when(annotator.getBankStop(any(), eq(0), any())).thenReturn(pickup);

		for (List<PathStep> route : List.of(path, path.subList(0, 2)))
		{
			when(search.getPath()).thenReturn(route);
			when(search.getTargets()).thenReturn(Targets.at(Set.of(route.get(route.size() - 1).getPackedPosition())));
			List<String> transcript = new ArrayList<>();
			Graphics2D graphics = new RecordingGraphics2D(
				new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB).createGraphics(), transcript);
			tileOverlay.render(graphics);
			graphics.dispose();
			org.junit.Assert.assertEquals("One pickup label and its shadow", 2,
				transcript.stream().filter(line -> line.contains("Pick up:")).count());
		}
	}

	@Test
	public void infoTransportLabels()
	{
		showTwoTransportsPerStep();
		checkTileOverlay("info-transport-labels");
	}

	@Test
	public void infoSailingDisembark()
	{
		SailingService live = SailingTestServices.forTesting();
		PlayerStateSource source = mock(PlayerStateSource.class);
		when(source.gameState()).thenReturn(GameState.LOGGED_IN);
		when(source.varbit(VarbitID.SAILING_BOARDED_BOAT)).thenReturn(1);
		live.refresh(source);
		renderState = new PathRenderState(scheduler, live, settings);
		// PathTileOverlay's ctor is public — no rebinding needed.
		tileOverlay = new PathTileOverlay(client, itemManager, settings, renderState, scheduler, annotator, new shortestpath.presentation.RoutePlanner(annotator));

		// A route that starts aboard: every step a point of the sailing leg
		when(search.getPath()).thenReturn(defaultPath().stream()
			.map(step -> PathStep.sailing(step.getPackedPosition(), step.getBankVisitState())).collect(Collectors.toList()));
		PathfinderResult result = mock(PathfinderResult.class);
		when(result.isReached()).thenReturn(false);
		when(search.getResult()).thenReturn(result);
		checkTileOverlay("info-sailing-disembark");
	}

	@Test
	public void infoTeleportPulse()
	{
		override("showTeleportPulse", true);
		Set<Transport> teleports = Set.of(
			transport(Transport.UNDEFINED_ORIGIN, packed(BASE + 35, BASE + 22),
				TransportType.TELEPORTATION_ITEM, "Amulet of glory"));
		when(annotator.transportsForEdge(any(), any())).thenReturn(teleports);
		checkTileOverlay("info-teleport-pulse");
	}

	// ---------------------------------------------------------------
	// renderTransports + the empty probe
	// ---------------------------------------------------------------

	@Test
	public void renderTransports()
	{
		override("drawTransports", true);
		PrimitiveIntHashMap<Transport[]> all = new PrimitiveIntHashMap<>(8);
		PrimitiveIntHashMap<Transport[]> available = new PrimitiveIntHashMap<>(8);
		Transport shuttle = transport(packed(BASE + 20, BASE + 20), packed(BASE + 30, BASE + 24),
			TransportType.FAIRY_RING, "Fairy ring");
		Transport upper = transport(packed(BASE + 20, BASE + 20),
			WorldPointUtil.packWorldPoint(BASE + 30, BASE + 24, 1), TransportType.SPIRIT_TREE, "Up");
		Transport noDest = transport(packed(BASE + 20, BASE + 20), Transport.UNDEFINED_DESTINATION,
			TransportType.SHIP, "No destination");
		Transport teleport = transport(Transport.UNDEFINED_ORIGIN, packed(BASE + 30, BASE + 24),
			TransportType.TELEPORTATION_ITEM, "Teleport");
		all.put(packed(BASE + 20, BASE + 20), new Transport[]{shuttle, upper, noDest});
		all.put(Transport.UNDEFINED_ORIGIN, new Transport[]{teleport});
		available.put(packed(BASE + 20, BASE + 20), new Transport[]{shuttle});
		when(pathfinderConfig.getAllDisplayTransports()).thenReturn(all);
		when(pathfinderConfig.getTransports()).thenReturn(available);
		check("render-transports", tileOverlay, injector.getInstance(DebugSceneOverlay.class));
	}

	@Test
	public void emptyPath()
	{
		// Empty path, no targets, empty transport maps -> zero draw calls, no
		// NPE, no orphan labels.
		when(search.getPath()).thenReturn(List.of());
		when(search.getTargets()).thenReturn(Targets.NONE);
		checkTileOverlay("empty-path");
	}

	// ---------------------------------------------------------------
	// Map / minimap / tooltip overlays
	// ---------------------------------------------------------------

	private void withWorldMap()
	{
		WorldMap worldMap = mock(WorldMap.class);
		when(worldMap.getWorldMapZoom()).thenReturn(4f);
		when(worldMap.getWorldMapPosition()).thenReturn(new Point(BASE + 28, BASE + 21));
		when(client.getWorldMap()).thenReturn(worldMap);
		Widget map = mock(Widget.class);
		when(map.isHidden()).thenReturn(false);
		when(map.getBounds()).thenReturn(new Rectangle(0, 0, 500, 300));
		widgets.put(InterfaceID.Worldmap.MAP_CONTAINER, map);
	}

	@Test
	public void mapOverlay()
	{
		withWorldMap();
		check("map-overlay", injector.getInstance(PathMapOverlay.class));
	}

	@Test
	public void mapOverlayTransports()
	{
		override("drawTransports", true);
		withWorldMap();
		PrimitiveIntHashMap<Transport[]> all = new PrimitiveIntHashMap<>(8);
		PrimitiveIntHashMap<Transport[]> available = new PrimitiveIntHashMap<>(8);
		// Origin at the map-centre tile so the clip-containment gates pass.
		Transport shuttle = transport(packed(BASE + 28, BASE + 21), packed(BASE + 30, BASE + 22),
			TransportType.FAIRY_RING, "Fairy ring");
		Transport offMap = transport(packed(BASE + 28, BASE + 21), packed(BASE + 90, BASE + 90),
			TransportType.SPIRIT_TREE, "Far away");
		all.put(packed(BASE + 28, BASE + 21), new Transport[]{shuttle, offMap});
		available.put(packed(BASE + 28, BASE + 21), new Transport[]{shuttle});
		when(pathfinderConfig.getAllDisplayTransports()).thenReturn(all);
		when(pathfinderConfig.getTransports()).thenReturn(available);
		check("map-overlay-transports", injector.getInstance(PathMapOverlay.class),
			injector.getInstance(DebugMapOverlay.class));
	}

	@Test
	public void mapOverlayAbsent()
	{
		// No MAP_CONTAINER widget -> the early-return transcript.
		check("map-overlay-absent", injector.getInstance(PathMapOverlay.class));
	}

	@Test
	public void minimap()
	{
		Widget minimap = mock(Widget.class);
		when(minimap.isHidden()).thenReturn(false);
		when(minimap.getBounds()).thenReturn(new Rectangle(600, 40, 140, 140));
		when(minimap.getCanvasLocation()).thenReturn(new Point(600, 40));
		when(minimap.getWidth()).thenReturn(140);
		when(minimap.getHeight()).thenReturn(140);
		widgets.put(InterfaceID.Toplevel.MINIMAP, minimap);
		check("minimap", injector.getInstance(PathMinimapOverlay.class));
	}

	@Test
	public void mapTooltip()
	{
		withWorldMap();
		// Cursor inside the first step's map rect -> the tooltip draws with the
		// POH-exit suffix row.
		Point cursor = geometry.mapWorldPointToGraphicsPoint(packed(BASE + 20, BASE + 20));
		when(client.getMouseCanvasPosition()).thenReturn(cursor);
		Set<Transport> transports = Set.of(
			transport(packed(BASE + 20, BASE + 20), packed(BASE + 21, BASE + 20),
				TransportType.TELEPORTATION_PORTAL_POH, "Portal chamber"));
		when(annotator.transportsForEdge(any(), any())).thenReturn(transports);
		when(annotator.formatTransportDisplay(any()))
			.thenAnswer(inv -> ((Transport) inv.getArgument(0)).getDisplayInfo());
		when(annotator.getPohExitInfo(anyInt(), any(), anyInt())).thenReturn("Port Sarim");
		check("map-tooltip", injector.getInstance(PathMapTooltipOverlay.class));
	}

	@Test
	public void debugMapTransportWithRouteMapDisabled()
	{
		withWorldMap();
		settings.applyOverrides(Map.of("drawMap", false, "drawTransports", true));
		int point = packed(BASE + 20, BASE + 20);
		Transport shuttle = transport(point, packed(BASE + 22, BASE + 20), TransportType.SHIP, "Debug ship");
		PrimitiveIntHashMap<Transport[]> transports = new PrimitiveIntHashMap<>(1);
		transports.put(point, new Transport[]{shuttle});
		when(pathfinderConfig.getAllDisplayTransports()).thenReturn(transports);
		when(pathfinderConfig.getTransports()).thenReturn(transports);
		when(annotator.formatTransportDisplay(shuttle)).thenReturn("Debug ship");
		Point cursor = geometry.mapWorldPointToGraphicsPoint(point);
		when(client.getMouseCanvasPosition()).thenReturn(cursor);

		DebugMapOverlay debugMap = injector.getInstance(DebugMapOverlay.class);
		PathMapTooltipOverlay tooltip = injector.getInstance(PathMapTooltipOverlay.class);
		tooltip.setExtraMapTooltip(rows ->
		{
			rows.addAll(debugMap.getHoverRows());
			return debugMap.getHoverPoint();
		});
		List<String> transcript = new ArrayList<>();
		BufferedImage image = new BufferedImage(500, 300, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = new RecordingGraphics2D(image.createGraphics(), transcript);
		debugMap.render(graphics);
		tooltip.render(graphics);
		graphics.dispose();

		assertTrue(transcript.stream().anyMatch(row -> row.startsWith("fillOval ")));
		assertTrue(transcript.stream().anyMatch(row -> row.contains("Debug ship")));
		assertFalse(transcript.stream().anyMatch(row -> row.contains("Shortest path:")));
	}

	// ---------------------------------------------------------------
	// Highlight trio — gated (zero draw calls) + populated
	// ---------------------------------------------------------------

	@Test
	public void highlightInventoryOff()
	{
		override("highlightInventoryItems", false);
		check("highlight-inventory-off", injector.getInstance(HighlightOverlay.class));
	}

	@Test
	public void highlightInventoryOn()
	{
		// A fairy ring whose injected staff requirement rides its item
		// requirements pulls the dramen-staff ids into the highlight set; one
		// inventory child carries a matching item id.
		int dramen = ItemVariations.fromName("DRAMEN_STAFF").getIds()[0];
		Transport ring = transport(packed(BASE + 20, BASE + 20), packed(BASE + 21, BASE + 20),
			TransportType.FAIRY_RING, "Fairy ring").withItemRequirements(new TransportItems(java.util.List.of(
			new shortestpath.requirement.model.ItemRequirement(null, ItemVariations.fromName("DRAMEN_STAFF").getIds(), null, 1))));
		when(annotator.transportsForEdge(any(), any())).thenReturn(Set.of(ring));
		Widget item = mock(Widget.class);
		when(item.isHidden()).thenReturn(false);
		when(item.getItemId()).thenReturn(dramen);
		when(item.getItemQuantity()).thenReturn(1);
		when(item.getBounds()).thenReturn(new Rectangle(10, 10, 30, 30));
		Widget inventory = mock(Widget.class);
		when(inventory.isHidden()).thenReturn(false);
		when(inventory.getChildren()).thenReturn(new Widget[]{item});
		widgets.put(InterfaceID.Inventory.ITEMS, inventory);
		check("highlight-inventory-on", injector.getInstance(HighlightOverlay.class));
	}

	@Test
	public void highlightInventoryFairyRingAhead()
	{
		// The ring sits on a LATER edge — a carried staff still highlights:
		// the injected requirement rides the ring's item requirements, and a
		// staff in the bag satisfies the ring wherever it is.
		List<PathStep> path = defaultPath();
		when(search.getPath()).thenReturn(path);
		int dramen = ItemVariations.fromName("DRAMEN_STAFF").getIds()[0];
		Transport ring = transport(packed(BASE + 35, BASE + 22), packed(BASE + 36, BASE + 22),
			TransportType.FAIRY_RING, "Fairy ring").withItemRequirements(new TransportItems(java.util.List.of(
			new shortestpath.requirement.model.ItemRequirement(null, ItemVariations.fromName("DRAMEN_STAFF").getIds(), null, 1))));
		when(annotator.transportsForEdge(path.get(3), path.get(4))).thenReturn(Set.of(ring));
		Widget item = mock(Widget.class);
		when(item.isHidden()).thenReturn(false);
		when(item.getItemId()).thenReturn(dramen);
		when(item.getItemQuantity()).thenReturn(1);
		when(item.getBounds()).thenReturn(new Rectangle(10, 10, 30, 30));
		Widget inventory = mock(Widget.class);
		when(inventory.isHidden()).thenReturn(false);
		when(inventory.getChildren()).thenReturn(new Widget[]{item});
		widgets.put(InterfaceID.Inventory.ITEMS, inventory);
		check("highlight-inventory-fairy-ahead", injector.getInstance(HighlightOverlay.class));
	}

	@Test
	public void highlightInventoryWornStaffIsSkipped()
	{
		// The same ring ahead, but the staff is worn: equipment slots skip
		// the staff ids — wearing one already satisfies the ring — so no
		// outline draws.
		List<PathStep> path = defaultPath();
		when(search.getPath()).thenReturn(path);
		int dramen = ItemVariations.fromName("DRAMEN_STAFF").getIds()[0];
		Transport ring = transport(packed(BASE + 35, BASE + 22), packed(BASE + 36, BASE + 22),
			TransportType.FAIRY_RING, "Fairy ring").withItemRequirements(new TransportItems(java.util.List.of(
			new shortestpath.requirement.model.ItemRequirement(null, ItemVariations.fromName("DRAMEN_STAFF").getIds(), null, 1))));
		when(annotator.transportsForEdge(path.get(3), path.get(4))).thenReturn(Set.of(ring));
		Widget item = mock(Widget.class);
		when(item.isHidden()).thenReturn(false);
		when(item.getItemId()).thenReturn(dramen);
		Widget slot = mock(Widget.class);
		when(slot.isHidden()).thenReturn(false);
		when(slot.getChildren()).thenReturn(new Widget[]{item});
		widgets.put(InterfaceID.Wornitems.SLOT3, slot);
		check("highlight-inventory-worn-staff", injector.getInstance(HighlightOverlay.class));
	}

	@Test
	public void highlightBankOff()
	{
		override("highlightBankPickupItems", false);
		check("highlight-bank-off", injector.getInstance(HighlightOverlay.class));
	}

	@Test
	public void highlightBankOn()
	{
		RoutePlan.BankStop pickup = new RoutePlan.BankStop(2, packed(BASE + 22, BASE + 20), List.of("1 Rune scimitar"), Set.of(4151));
		// The player opens the bank from a tile other than the route's bank stop
		when(search.getPath()).thenReturn(bankedPath());
		when(annotator.getBankStop(any(), eq(2), any())).thenReturn(pickup);
		when(annotator.isBankOpen()).thenReturn(true);
		Widget item = mock(Widget.class);
		when(item.isHidden()).thenReturn(false);
		when(item.getItemId()).thenReturn(4151);
		when(item.getItemQuantity()).thenReturn(1);
		when(item.getBounds()).thenReturn(new Rectangle(20, 20, 30, 30));
		Widget bank = mock(Widget.class);
		when(bank.isHidden()).thenReturn(false);
		when(bank.getChildren()).thenReturn(new Widget[]{item});
		widgets.put(InterfaceID.Bankmain.ITEMS, bank);
		check("highlight-bank-on", injector.getInstance(HighlightOverlay.class));
	}

	@Test
	public void highlightBankIsNotDrawnOverPotionStorage()
	{
		RoutePlan.BankStop pickup = new RoutePlan.BankStop(2, packed(BASE + 22, BASE + 20), List.of("1 Rune scimitar"), Set.of(4151));
		// The player opens the bank from a tile other than the route's bank stop
		when(search.getPath()).thenReturn(bankedPath());
		when(annotator.getBankStop(any(), eq(2), any())).thenReturn(pickup);
		when(annotator.isBankOpen()).thenReturn(true);
		when(client.getVarbitValue(VarbitID.BANK_CURRENTTAB)).thenReturn(15);
		Widget item = mock(Widget.class);
		when(item.isHidden()).thenReturn(false);
		when(item.getItemId()).thenReturn(4151);
		Widget bank = mock(Widget.class);
		when(bank.isHidden()).thenReturn(false);
		when(bank.getChildren()).thenReturn(new Widget[]{item});
		widgets.put(InterfaceID.Bankmain.ITEMS, bank);
		check("highlight-bank-off", injector.getInstance(HighlightOverlay.class));
	}

	@Test
	public void highlightSpellbookOff()
	{
		override("highlightSpellbookSpells", false);
		check("highlight-spellbook-off", injector.getInstance(HighlightOverlay.class));
	}

	@Test
	public void highlightSpellbookOn()
	{
		when(annotator.transportsForEdge(any(), any())).thenReturn(Set.of(
			transport(Transport.UNDEFINED_ORIGIN, packed(BASE + 21, BASE + 20),
				TransportType.TELEPORTATION_SPELL, "Varrock Teleport")));
		Widget layer = mock(Widget.class);
		when(layer.isHidden()).thenReturn(false);
		widgets.put(InterfaceID.MagicSpellbook.SPELLLAYER, layer);
		Widget spell = mock(Widget.class);
		when(spell.isHidden()).thenReturn(false);
		when(spell.getBounds()).thenReturn(new Rectangle(30, 30, 24, 24));
		widgets.put(InterfaceID.MagicSpellbook.VARROCK_TELEPORT, spell);
		check("highlight-spellbook-on", injector.getInstance(HighlightOverlay.class));
	}

	/** A stack of {@code quantity} items showing at {@code bounds}, alone in the container {@code containerId}. */
	private void showItem(int containerId, int itemId, int quantity, Rectangle bounds)
	{
		Widget item = mock(Widget.class);
		when(item.getItemId()).thenReturn(itemId);
		when(item.getItemQuantity()).thenReturn(quantity);
		when(item.getBounds()).thenReturn(bounds);
		Widget container = mock(Widget.class);
		when(container.getChildren()).thenReturn(new Widget[]{item});
		widgets.put(containerId, container);
	}

	@Test
	public void highlightInventoryAndBankTogether()
	{
		int dramen = ItemVariations.fromName("DRAMEN_STAFF").getIds()[0];
		Transport ring = transport(packed(BASE + 20, BASE + 20), packed(BASE + 21, BASE + 20),
			TransportType.FAIRY_RING, "Fairy ring").withItemRequirements(new TransportItems(java.util.List.of(
			new shortestpath.requirement.model.ItemRequirement(null, ItemVariations.fromName("DRAMEN_STAFF").getIds(), null, 1))));
		when(annotator.transportsForEdge(any(), any())).thenReturn(Set.of(ring));
		when(search.getPath()).thenReturn(bankedPath());
		when(annotator.getBankStop(any(), eq(2), any())).thenReturn(
			new RoutePlan.BankStop(2, packed(BASE + 22, BASE + 20), List.of("1 Rune scimitar"), Set.of(4151)));
		when(annotator.isBankOpen()).thenReturn(true);
		showItem(InterfaceID.Inventory.ITEMS, dramen, 1, new Rectangle(10, 10, 30, 30));
		showItem(InterfaceID.Bankmain.ITEMS, 4151, 1, new Rectangle(120, 20, 30, 30));
		check("highlight-inventory-and-bank", injector.getInstance(HighlightOverlay.class));
	}

	@Test
	public void highlightScrollInTheOpenBook()
	{
		Transport scroll = transport(packed(BASE + 20, BASE + 20), packed(BASE + 21, BASE + 20),
			TransportType.TELEPORTATION_ITEM, "Master scroll book: Digsite teleport");
		when(annotator.transportsForEdge(any(), any())).thenReturn(Set.of(scroll));
		Widget button = mock(Widget.class);
		when(button.getBounds()).thenReturn(new Rectangle(60, 60, 20, 20));
		widgets.put(InterfaceID.Bookofscrolls.TELEPORTSCROLL_DIGSITE, button);
		check("highlight-scroll-book-closed", injector.getInstance(HighlightOverlay.class));
		widgets.put(InterfaceID.Bookofscrolls.CONTENTS, mock(Widget.class));
		check("highlight-scroll-book-open", injector.getInstance(HighlightOverlay.class));
	}

	private static final int CARRIED_ITEM = 8013;
	private static final int WORN_ITEM = 1712;
	private static final int BANK_ITEM = 4151;

	// Where showEverythingToHighlight puts each of them; a scroll's box is 2 pixels wider on every side
	private static final String SPELL = "drawRect 30,30 23x23";
	private static final String SCROLL = "drawRect 58,58 23x23";
	private static final String CARRIED = "drawImage @10,10";
	private static final String WORN = "drawImage @200,10";
	private static final String BANKED = "drawImage @120,20";

	/**
	 * A route whose next step takes a spell or a scroll that uses a carried and a worn item, and which picks up an item
	 * at a bank later, with the interfaces of all five showing.
	 */
	private void showEverythingToHighlight()
	{
		Transport spell = transport(Transport.UNDEFINED_ORIGIN, packed(BASE + 21, BASE + 20),
			TransportType.TELEPORTATION_SPELL, "Varrock Teleport");
		Transport scroll = transport(Transport.UNDEFINED_ORIGIN, packed(BASE + 21, BASE + 20),
			TransportType.TELEPORTATION_ITEM, "Master scroll book: Digsite teleport").withItemRequirements(new TransportItems(java.util.List.of(
			new shortestpath.requirement.model.ItemRequirement(new int[]{CARRIED_ITEM, WORN_ITEM}, null, null, 1))));
		when(annotator.transportsForEdge(any(), any())).thenReturn(new LinkedHashSet<>(List.of(spell, scroll)));
		when(search.getPath()).thenReturn(bankedPath());
		when(annotator.getBankStop(any(), eq(2), any())).thenReturn(
			new RoutePlan.BankStop(2, packed(BASE + 22, BASE + 20), List.of("2 Rune scimitar"), Set.of(BANK_ITEM)));
		when(annotator.isBankOpen()).thenReturn(true);

		widgets.put(InterfaceID.MagicSpellbook.SPELLLAYER, mock(Widget.class));
		showButton(InterfaceID.MagicSpellbook.VARROCK_TELEPORT, new Rectangle(30, 30, 24, 24));
		widgets.put(InterfaceID.Bookofscrolls.CONTENTS, mock(Widget.class));
		showButton(InterfaceID.Bookofscrolls.TELEPORTSCROLL_DIGSITE, new Rectangle(60, 60, 20, 20));
		showItem(InterfaceID.Inventory.ITEMS, CARRIED_ITEM, 3, new Rectangle(10, 10, 30, 30));
		showItem(InterfaceID.Wornitems.SLOT2, WORN_ITEM, 500, new Rectangle(200, 10, 30, 30));
		showItem(InterfaceID.Bankmain.ITEMS, BANK_ITEM, 2, new Rectangle(120, 20, 30, 30));
	}

	private void showButton(int widgetId, Rectangle bounds)
	{
		Widget button = mock(Widget.class);
		// Like the client, a new rectangle each time: the overlay grows the one it gets
		when(button.getBounds()).thenAnswer(inv -> new Rectangle(bounds));
		widgets.put(widgetId, button);
	}

	/** The boxes and outlines the highlight overlay draws, in drawing order. */
	private List<String> highlights()
	{
		List<String> transcript = new ArrayList<>();
		Graphics2D graphics = new RecordingGraphics2D(
			new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB).createGraphics(), transcript);
		injector.getInstance(HighlightOverlay.class).render(graphics);
		graphics.dispose();
		return transcript.stream()
			.filter(line -> line.startsWith("drawRect ") || line.startsWith("drawImage "))
			.map(line -> line.substring(0, line.indexOf(" | ")))
			.collect(Collectors.toList());
	}

	@Test
	public void eachHighlightSettingHidesOnlyItsOwnHighlights()
	{
		showEverythingToHighlight();
		assertEquals(List.of(SPELL, SCROLL, CARRIED, WORN, BANKED), highlights());

		override("highlightSpellbookSpells", false);
		assertEquals(List.of(SCROLL, CARRIED, WORN, BANKED), highlights());

		// The scroll book's pages are items too
		override("highlightInventoryItems", false);
		assertEquals(List.of(SPELL, BANKED), highlights());

		override("highlightBankPickupItems", false);
		assertEquals(List.of(SPELL, SCROLL, CARRIED, WORN), highlights());
	}

	@Test
	public void withoutARouteThePlayerIsNotLocatedForHighlights()
	{
		showEverythingToHighlight();
		when(scheduler.getActiveSearch()).thenReturn(null);

		assertEquals(List.of(), highlights());
		verify(client, never()).getLocalPlayer();
	}

	@Test
	public void bankItemsAreHighlightedOnlyWhileTheBankIsOpen()
	{
		showEverythingToHighlight();
		when(annotator.isBankOpen()).thenReturn(false);

		assertEquals(List.of(SPELL, SCROLL, CARRIED, WORN), highlights());
	}

	@Test
	public void aWornItemIsOutlinedAsOneItemAndOthersAsTheirStack()
	{
		showEverythingToHighlight();
		highlights();

		verify(itemManager).getItemOutline(eq(CARRIED_ITEM), eq(3), any());
		verify(itemManager).getItemOutline(eq(WORN_ITEM), eq(1), any());
		verify(itemManager).getItemOutline(eq(BANK_ITEM), eq(2), any());
	}

	@Test
	public void aSpellOfAnotherSpellbookHighlightsSpellbookSwap()
	{
		when(annotator.transportsForEdge(any(), any())).thenReturn(Set.of(transport(Transport.UNDEFINED_ORIGIN,
			packed(BASE + 21, BASE + 20), TransportType.TELEPORTATION_SPELL_HOME,
			"Spellbook Swap (Standard): Lumbridge Home Teleport")));
		widgets.put(InterfaceID.MagicSpellbook.SPELLLAYER, mock(Widget.class));
		showButton(InterfaceID.MagicSpellbook.TELEPORT_HOME_STANDARD, new Rectangle(90, 90, 24, 24));
		showButton(InterfaceID.MagicSpellbook.SPELLBOOK_SWAP, new Rectangle(30, 30, 24, 24));

		assertEquals(List.of(SPELL), highlights());
	}

	// ---------------------------------------------------------------
	// Registration
	// ---------------------------------------------------------------

	@Test
	public void everyOverlayIsRegisteredInDrawingOrderAndRemoved()
	{
		OverlayManager manager = mock(OverlayManager.class);
		PluginOverlays overlays = injector.getInstance(PluginOverlays.class);
		overlays.register(manager);
		overlays.unregister(manager);

		InOrder order = inOrder(manager);
		List<Class<? extends Overlay>> types = List.of(PathTileOverlay.class, PathMinimapOverlay.class,
			PathMapOverlay.class, PathMapTooltipOverlay.class, HighlightOverlay.class);
		for (Class<? extends Overlay> type : types)
		{
			order.verify(manager).add(any(type));
		}
		for (Class<? extends Overlay> type : types)
		{
			order.verify(manager).remove(any(type));
		}
		order.verifyNoMoreInteractions();
	}

	@Test
	public void highlightsAreDrawnOverTheInterfaces()
	{
		HighlightOverlay highlights = injector.getInstance(HighlightOverlay.class);

		assertEquals(OverlayLayer.ABOVE_WIDGETS, highlights.getLayer());
		assertEquals(OverlayPosition.DYNAMIC, highlights.getPosition());
		assertEquals(Overlay.PRIORITY_LOW, highlights.getPriority(), 0);
	}

	@Test
	public void theMapRouteIsDrawnRightAfterTheMap()
	{
		PathMapOverlay map = injector.getInstance(PathMapOverlay.class);

		assertEquals(OverlayLayer.MANUAL, map.getLayer());
		assertEquals(List.of(InterfaceID.Worldmap.MAP_CONTAINER), map.getDrawHooks());
	}
}
