package shortestpath.presentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;

import net.runelite.api.Client;
import net.runelite.api.FontID;
import net.runelite.api.FontTypeFace;
import net.runelite.api.ItemContainer;
import net.runelite.api.ScriptID;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;

import shortestpath.PrimitiveIntHashMap;
import shortestpath.WorldPointUtil;
import shortestpath.items.ItemStateService;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.BankPickupAnalysis;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.PathfinderConfig;
import shortestpath.poh.PohService;
import shortestpath.poh.PohTestServices;
import shortestpath.presentation.BankPickupRequirements.BankPickupResult;
import shortestpath.requirement.TransportEligibility;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

public class PathAnnotatorTest
{
	private static final int LANDING = WorldPointUtil.packWorldPoint(1858, 7051, 0);

	private PohService pohService;
	private PathAnnotator annotator;

	@Before
	public void setUp()
	{
		pohService = PohTestServices.forTesting();
		annotator = PathAnnotatorTestServices.forTesting(pohService, null);
	}

	private static Transport transport(TransportType type, String displayInfo, String objectInfo, int destination)
	{
		return new Transport.TransportBuilder()
			.type(type)
			.displayInfo(displayInfo)
			.objectInfo(objectInfo)
			.destination(destination)
			.build();
	}

	// A text widget whose text changes when set, like the client's.
	private static Widget textWidget(String text)
	{
		Widget widget = mock(Widget.class);
		AtomicReference<String> current = new AtomicReference<>(text);
		when(widget.getText()).thenAnswer(invocation -> current.get());
		doAnswer(invocation ->
		{
			current.set(invocation.getArgument(0));
			return widget;
		}).when(widget).setText(anyString());
		return widget;
	}

	@Test
	public void fairyRingJumpsOncePerOpeningEvenWhenTheListRebuilds()
	{
		Client client = mock(Client.class);
		Widget contents = mock(Widget.class);
		Widget row = mock(Widget.class);
		Widget rebuiltRow = mock(Widget.class);
		ActiveSearch search = mock(ActiveSearch.class);
		Transport ring = transport(TransportType.FAIRY_RING, "B J S", null, LANDING);
		when(search.getPath()).thenReturn(List.of(
			new PathStep(WorldPointUtil.packWorldPoint(2412, 4434, 0), BankVisitState.CARRIED),
			new PathStep(LANDING, BankVisitState.CARRIED, ring)));
		when(client.getWidget(InterfaceID.FairyringsLog.CONTENTS)).thenReturn(contents);
		when(contents.getHeight()).thenReturn(100);
		when(contents.getScrollHeight()).thenReturn(300);
		when(contents.getDynamicChildren()).thenReturn(new Widget[0], new Widget[]{row}, new Widget[]{rebuiltRow});
		when(row.getText()).thenReturn("B J S");
		when(row.getRelativeY()).thenReturn(160);
		when(rebuiltRow.getText()).thenReturn("B J S");
		when(rebuiltRow.getRelativeY()).thenReturn(160);
		annotator = PathAnnotatorTestServices.forTesting(client, pohService, null);

		annotator.widgetLoaded(InterfaceID.FAIRYRINGS_LOG);
		annotator.postClientTick(search);
		annotator.postClientTick(search);
		annotator.postClientTick(search);
		verify(row).setText("(Shortest Path) B J S");
		verify(rebuiltRow).setText("(Shortest Path) B J S");
		verify(client).runScript(ScriptID.UPDATE_SCROLLBAR, InterfaceID.FairyringsLog.SCROLLBAR,
			InterfaceID.FairyringsLog.CONTENTS, 160);

		annotator.widgetLoaded(InterfaceID.FAIRYRINGS_LOG);
		annotator.postClientTick(search);
		verify(client, times(2)).runScript(ScriptID.UPDATE_SCROLLBAR, InterfaceID.FairyringsLog.SCROLLBAR,
			InterfaceID.FairyringsLog.CONTENTS, 160);
	}

	@Test
	public void fairyRingJumpsToFavoriteWithoutRewritingItsCode()
	{
		Client client = mock(Client.class);
		Widget contents = mock(Widget.class);
		Widget favorites = mock(Widget.class);
		Widget row = mock(Widget.class);
		Widget prefix = mock(Widget.class);
		FontTypeFace font = mock(FontTypeFace.class);
		ActiveSearch search = mock(ActiveSearch.class);
		Transport ring = transport(TransportType.FAIRY_RING, "B J S", null, LANDING);
		when(search.getPath()).thenReturn(List.of(
			new PathStep(WorldPointUtil.packWorldPoint(2412, 4434, 0), BankVisitState.CARRIED),
			new PathStep(LANDING, BankVisitState.CARRIED, ring)));
		when(client.getWidget(InterfaceID.FairyringsLog.CONTENTS)).thenReturn(contents);
		when(client.getWidget(InterfaceID.FairyringsLog.FAVES)).thenReturn(favorites);
		when(contents.getHeight()).thenReturn(100);
		when(contents.getScrollHeight()).thenReturn(300);
		when(favorites.getStaticChildren()).thenReturn(new Widget[]{row});
		when(favorites.getRelativeY()).thenReturn(10);
		// The panel's created widgets each tick: none, the new prefix, then none after fairyrings_sort_update deletes it.
		when(favorites.getDynamicChildren()).thenReturn(new Widget[0], new Widget[]{prefix}, new Widget[0]);
		when(favorites.createChild(WidgetType.TEXT)).thenReturn(prefix);
		when(row.getText()).thenReturn("B J S");
		when(row.getRelativeY()).thenReturn(120);
		when(row.getFont()).thenReturn(font);
		// A favorite's x, font, y and height and the prefix's width, as measured in the live client.
		when(row.getOriginalX()).thenReturn(20);
		when(row.getFontId()).thenReturn(FontID.PLAIN_12);
		when(row.getOriginalY()).thenReturn(304);
		when(row.getOriginalHeight()).thenReturn(29);
		when(font.getTextWidth("(Shortest Path) ")).thenReturn(90);
		annotator = PathAnnotatorTestServices.forTesting(client, pohService, null);

		annotator.widgetLoaded(InterfaceID.FAIRYRINGS_LOG);
		annotator.postClientTick(search);
		annotator.postClientTick(search);
		annotator.postClientTick(search);

		// On the two ticks without a prefix, one is made and the code moves right by its width: 20 + 90.
		verify(favorites, times(2)).createChild(WidgetType.TEXT);
		verify(row, times(2)).setOriginalX(110);
		verify(prefix, times(2)).setText("(Shortest Path) ");
		verify(prefix, times(2)).setFontId(FontID.PLAIN_12);
		verify(prefix, times(2)).setOriginalX(20);
		verify(prefix, times(2)).setOriginalY(304);
		verify(prefix, times(2)).setOriginalWidth(90);
		verify(prefix, times(2)).setOriginalHeight(29);
		// The code keeps its text, which RuneLite reads as the ring's code, and is green on every tick.
		verify(row, never()).setText(anyString());
		verify(row, times(3)).setTextColor(0x00FF00);
		// The log jumps to it once, at the panel's y plus the row's: 10 + 120.
		verify(client).runScript(ScriptID.UPDATE_SCROLLBAR, InterfaceID.FairyringsLog.SCROLLBAR,
			InterfaceID.FairyringsLog.CONTENTS, 130);
	}

	@Test
	public void fairyRingSkipsTheSameRowWhenHunterRumoursLabelsItFirst()
	{
		Client client = mock(Client.class);
		Widget contents = mock(Widget.class);
		Widget row = mock(Widget.class);
		ActiveSearch search = mock(ActiveSearch.class);
		Transport ring = transport(TransportType.FAIRY_RING, "B J S", null, LANDING);
		when(search.getPath()).thenReturn(List.of(
			new PathStep(WorldPointUtil.packWorldPoint(2412, 4434, 0), BankVisitState.CARRIED),
			new PathStep(LANDING, BankVisitState.CARRIED, ring)));
		when(client.getWidget(InterfaceID.FairyringsLog.CONTENTS)).thenReturn(contents);
		when(contents.getHeight()).thenReturn(100);
		when(contents.getScrollHeight()).thenReturn(300);
		when(contents.getDynamicChildren()).thenReturn(new Widget[]{row});
		when(row.getText()).thenReturn("(Rumour) B J S");
		annotator = PathAnnotatorTestServices.forTesting(client, pohService, null);

		annotator.widgetLoaded(InterfaceID.FAIRYRINGS_LOG);
		annotator.postClientTick(search);

		verify(row).getText();
		verify(row, never()).setText(anyString());
		verify(row, never()).setTextColor(anyInt());
		verify(client, never()).runScript(anyInt(), anyInt(), anyInt(), anyInt());
	}

	@Test
	public void fairyRingHighlightsBKSForTheZanarisOption()
	{
		Client client = mock(Client.class);
		Widget contents = mock(Widget.class);
		Widget row = mock(Widget.class);
		ActiveSearch search = mock(ActiveSearch.class);
		int zanaris = WorldPointUtil.packWorldPoint(2412, 4434, 0);
		Transport ring = transport(TransportType.FAIRY_RING, "ZANARIS", null, zanaris);
		when(search.getPath()).thenReturn(List.of(
			new PathStep(LANDING, BankVisitState.CARRIED),
			new PathStep(zanaris, BankVisitState.CARRIED, ring)));
		when(client.getWidget(InterfaceID.FairyringsLog.CONTENTS)).thenReturn(contents);
		when(contents.getDynamicChildren()).thenReturn(new Widget[]{row});
		when(row.getText()).thenReturn("B K S");
		annotator = PathAnnotatorTestServices.forTesting(client, pohService, null);

		annotator.widgetLoaded(InterfaceID.FAIRYRINGS_LOG);
		annotator.postClientTick(search);

		// The Zanaris option has no row of its own, so its route is shown on B K S, which goes to the same place.
		verify(row).setText("(Shortest Path) B K S");
		verify(row).setTextColor(0x00FF00);
	}

	@Test
	public void fairyRingHighlightsTheHideoutLine()
	{
		Client client = mock(Client.class);
		Widget contents = mock(Widget.class);
		Widget row = mock(Widget.class);
		ActiveSearch search = mock(ActiveSearch.class);
		int hideout = WorldPointUtil.packWorldPoint(2328, 4426, 0);
		Transport ring = transport(TransportType.FAIRY_RING, "A I R - D L R - D J Q - A J S", null, hideout);
		when(search.getPath()).thenReturn(List.of(
			new PathStep(LANDING, BankVisitState.CARRIED),
			new PathStep(hideout, BankVisitState.CARRIED, ring)));
		when(client.getWidget(InterfaceID.FairyringsLog.CONTENTS)).thenReturn(contents);
		when(contents.getHeight()).thenReturn(100);
		when(contents.getScrollHeight()).thenReturn(300);
		// The main list is searched first and has no row for the four codes.
		when(contents.getDynamicChildren()).thenReturn(new Widget[0]);
		when(client.getWidget(InterfaceID.FairyringsLog.HIDEOUT)).thenReturn(row);
		when(row.getId()).thenReturn(InterfaceID.FairyringsLog.HIDEOUT);
		when(row.getText()).thenReturn("<col=ffffff>AIR</col> DLR DJQ AJS<br><col=ff981f>Fairy Queen's Hideout</col>");
		when(row.getRelativeY()).thenReturn(271);
		annotator = PathAnnotatorTestServices.forTesting(client, pohService, null);

		annotator.widgetLoaded(InterfaceID.FAIRYRINGS_LOG);
		annotator.postClientTick(search);

		// A route through the four codes is shown on the hideout's line, with the label in front of the server's text.
		verify(row).setText("(Shortest Path) <col=ffffff>AIR</col> DLR DJQ AJS<br><col=ff981f>Fairy Queen's Hideout</col>");
		verify(row).setTextColor(0x00FF00);
		// The label wraps the codes onto another line, so the list grows by one 12 px line before the jump to its end.
		InOrder order = inOrder(contents, client);
		order.verify(contents).setScrollHeight(312);
		order.verify(client).runScript(ScriptID.UPDATE_SCROLLBAR, InterfaceID.FairyringsLog.SCROLLBAR,
			InterfaceID.FairyringsLog.CONTENTS, 271);
	}

	@Test
	public void fairyRingListsAnUnvisitedRingWithoutMenuOptions()
	{
		Client client = mock(Client.class);
		Widget contents = mock(Widget.class);
		Widget fave = mock(Widget.class);
		ActiveSearch search = mock(ActiveSearch.class);
		Transport ring = transport(TransportType.FAIRY_RING, "D I Q", null, LANDING);
		when(search.getPath()).thenReturn(List.of(
			new PathStep(WorldPointUtil.packWorldPoint(2412, 4434, 0), BankVisitState.CARRIED),
			new PathStep(LANDING, BankVisitState.CARRIED, ring)));
		when(client.getWidget(InterfaceID.FairyringsLog.CONTENTS)).thenReturn(contents);
		// D I Q's table row and its ring and fave widgets.
		when(client.getDBTableRows(DBTableID.Fairyring.ID)).thenReturn(List.of(DBTableID.Fairyring.Row.FAIRYRINGS_DIQ));
		when(client.getDBTableField(DBTableID.Fairyring.Row.FAIRYRINGS_DIQ, DBTableID.Fairyring.COL_CODE, 0)).thenReturn(new Object[]{"D I Q"});
		when(client.getDBTableField(DBTableID.Fairyring.Row.FAIRYRINGS_DIQ, DBTableID.Fairyring.COL_TEXT_COMPONENT, 0)).thenReturn(new Object[]{InterfaceID.FairyringsLog.DIQ});
		when(client.getDBTableField(DBTableID.Fairyring.Row.FAIRYRINGS_DIQ, DBTableID.Fairyring.COL_FAVE_ICON_COMPONENT, 0)).thenReturn(new Object[]{InterfaceID.FairyringsLog.DIQ_FAVE});
		// The server only names rings the player has visited.
		Widget ringWidget = textWidget("");
		when(client.getWidget(InterfaceID.FairyringsLog.DIQ)).thenReturn(ringWidget);
		when(client.getWidget(InterfaceID.FairyringsLog.DIQ_FAVE)).thenReturn(fave);
		// The log only lists named rings, so it has no row for this one yet.
		when(contents.getDynamicChildren()).thenReturn(new Widget[0]);
		annotator = PathAnnotatorTestServices.forTesting(client, pohService, null);

		annotator.widgetLoaded(InterfaceID.FAIRYRINGS_LOG);
		annotator.postClientTick(search);
		// The ring is named so the game lists it, without its options or heart.
		verify(ringWidget).clearActions();
		verify(ringWidget).setText("<br>Not in travel log");
		verify(fave).clearActions();
		verify(fave).setSpriteId(-1);

		// The game's next rebuild lists it, and its row gets Dial:.
		Widget row = textWidget("D I Q");
		when(contents.getDynamicChildren()).thenReturn(new Widget[]{row});
		annotator.postClientTick(search);
		verify(row).setText("(Shortest Path) Dial: D I Q");
	}

	@Test
	public void bankApproachLayerUsesRoutingDestinationsAndEligibility()
	{
		assertTrue(annotator.getBankApproachTiles().isEmpty());
		assertFalse(annotator.bankAccessible(LANDING));
		PathfinderConfig config = mock(PathfinderConfig.class);
		int bank = WorldPointUtil.packWorldPoint(3269, 3164, 0);
		int lockedBank = WorldPointUtil.packWorldPoint(1399, 2925, 0);
		when(config.getDestinations("bank")).thenReturn(Set.of(bank, lockedBank));
		when(config.bankAccessible(bank)).thenReturn(true);
		annotator.attach(config);
		assertEquals(Set.of(bank, lockedBank), annotator.getBankApproachTiles());
		assertTrue(annotator.bankAccessible(bank));
		assertFalse(annotator.bankAccessible(lockedBank));
	}

	@Test
	public void sailingHintIsShownAtBoardingInsteadOfLanding()
	{
		int dock = WorldPointUtil.packWorldPoint(3050, 3193, 0);
		Transport boat = new Transport.TransportBuilder().origin(dock).destination(LANDING)
			.type(TransportType.SAILING).displayInfo("Recover boat (4125 gp), then sail").build();
		for (BankVisitState state : BankVisitState.values())
		{
			List<PathStep> path = List.of(new PathStep(dock, state),
				PathStep.sailing(dock - 1, state), PathStep.sailing(LANDING - 1, state),
				new PathStep(LANDING, state, boat));
			assertSame(path.get(3), annotator.nextPathStep(path, 0));
			assertEquals(Set.of(boat), annotator.transportsForEdge(path.get(0), annotator.nextPathStep(path, 0)));
			assertNull(annotator.nextPathStep(path, 2));
			assertNull(annotator.nextPathStep(path, 3));
			assertSame(boat, path.get(3).getTransport());
		}
	}

	@Test
	public void sailingWithoutALandingTransportDoesNotBorrowALaterHint()
	{
		List<PathStep> path = List.of(new PathStep(1, BankVisitState.CARRIED),
			PathStep.sailing(2, BankVisitState.CARRIED), PathStep.sailing(3, BankVisitState.CARRIED));
		assertSame(path.get(1), annotator.nextPathStep(path, 0));
	}

	@Test
	public void testFormatTransportDisplay()
	{
		pohService.putFromDialogLine("3: Lumbridge");

		Transport portal = transport(TransportType.TELEPORTATION_PORTAL_POH, "Lumbridge Portal", null, 0);
		assertEquals("3: Lumbridge Portal", annotator.formatTransportDisplay(portal));

		// Non-portal transports pass through untouched, keybinds or not.
		Transport ring = transport(TransportType.FAIRY_RING, "DIQ", null, 0);
		assertEquals("DIQ", annotator.formatTransportDisplay(ring));

		Transport unnamed = transport(TransportType.FAIRY_RING, null, null, 0);
		assertNull(annotator.formatTransportDisplay(unnamed));
	}

	@Test
	public void testFormatTransportDisplayUsesShownJewelleryBoxKey()
	{
		Transport box = transport(TransportType.TELEPORTATION_BOX, "J: Farming Guild",
			"Teleport Menu Fancy Jewellery Box 37501", 0);
		assertEquals("J: Farming Guild", annotator.formatTransportDisplay(box));

		pohService.gameLine("<col=735a28>J</col>: Farming Guild");
		pohService.putJewelleryBoxLine("<col=735a28>Shift+F</col>: Farming Guild");
		assertEquals("Shift+F: Farming Guild", annotator.formatTransportDisplay(box));

		// A mounted item's label carries no key and is left alone.
		Transport glory = transport(TransportType.TELEPORTATION_BOX, "Edgeville", "Mounted Amulet of Glory", 0);
		assertEquals("Edgeville", annotator.formatTransportDisplay(glory));
	}

	@Test
	public void testGetPohExitInfo()
	{
		int inside1 = WorldPointUtil.packWorldPoint(1900, 7060, 0);
		int inside2 = WorldPointUtil.packWorldPoint(1901, 7060, 0);
		int outside = WorldPointUtil.packWorldPoint(3000, 3300, 0);

		// The exit step records the transport the search used, which is what
		// transportsForEdge resolves for the boundary edge — no engine config
		// needed.
		Transport portal = transport(TransportType.TELEPORTATION_PORTAL_POH, "Lumbridge Portal", null, 0);
		List<PathStep> path = List.of(
			new PathStep(outside, BankVisitState.CARRIED),
			new PathStep(inside1, BankVisitState.CARRIED),
			new PathStep(inside2, BankVisitState.CARRIED),
			new PathStep(outside, BankVisitState.CARRIED, portal));
		assertEquals("Nexus: Lumbridge Portal",
			annotator.getPohExitInfo(LANDING, path, 0));

		Transport glory = transport(TransportType.TELEPORTATION_BOX, "Edgeville", "Mounted Amulet of Glory", 0);
		List<PathStep> gloryPath = List.of(
			new PathStep(outside, BankVisitState.CARRIED),
			new PathStep(inside1, BankVisitState.CARRIED),
			new PathStep(inside2, BankVisitState.CARRIED),
			new PathStep(outside, BankVisitState.CARRIED, glory));
		assertEquals("Mounted Glory: Edgeville",
			annotator.getPohExitInfo(LANDING, gloryPath, 0));
	}

	@Test
	public void testGetPohExitInfoFirstEdgeTeleport()
	{
		int outside = WorldPointUtil.packWorldPoint(3000, 3300, 0);

		// A route that leaves the POH on its first edge arrives here with
		// currentIndex = -1: the overlay passes pathIndex - 1 so the scan
		// starts at the current edge, and global teleports are always
		// first-edge exits because their abstract node hangs off the start
		// tile. The guard must admit exactly -1.
		Transport pod = transport(TransportType.TELEPORTATION_ITEM, "Grand seed pod", null, 0);
		List<PathStep> path = List.of(
			new PathStep(LANDING, BankVisitState.CARRIED),
			new PathStep(outside, BankVisitState.CARRIED, pod));
		assertEquals("Grand seed pod",
			annotator.getPohExitInfo(LANDING, path, -1));
	}

	@Test
	public void testGetPohExitInfoFirstEdgePortal()
	{
		int outside = WorldPointUtil.packWorldPoint(3000, 3300, 0);

		Transport portal = transport(TransportType.TELEPORTATION_PORTAL_POH, "Lumbridge Portal", null, 0);
		List<PathStep> path = List.of(
			new PathStep(LANDING, BankVisitState.CARRIED),
			new PathStep(outside, BankVisitState.CARRIED, portal));
		assertEquals("Nexus: Lumbridge Portal",
			annotator.getPohExitInfo(LANDING, path, -1));
	}

	@Test
	public void testGetPohExitInfoRejectedInputs()
	{
		int inside1 = WorldPointUtil.packWorldPoint(1900, 7060, 0);
		int inside2 = WorldPointUtil.packWorldPoint(1901, 7060, 0);
		int outside = WorldPointUtil.packWorldPoint(3000, 3300, 0);
		Transport portal = transport(TransportType.TELEPORTATION_PORTAL_POH, "Lumbridge Portal", null, 0);

		// A non-POH destination produces no exit info.
		List<PathStep> path = List.of(
			new PathStep(inside1, BankVisitState.CARRIED),
			new PathStep(inside2, BankVisitState.CARRIED),
			new PathStep(outside, BankVisitState.CARRIED, portal));
		assertNull(annotator.getPohExitInfo(outside, path, 0));

		assertNull(annotator.getPohExitInfo(LANDING, null, 0));
		// -1 is admitted (scan from the first edge); only values below it
		// are rejected.
		assertNull(annotator.getPohExitInfo(LANDING, path, -2));

		// A path that never crosses the boundary produces no exit info.
		List<PathStep> allInside = List.of(
			new PathStep(inside1, BankVisitState.CARRIED),
			new PathStep(inside2, BankVisitState.CARRIED),
			new PathStep(inside1, BankVisitState.CARRIED));
		assertNull(annotator.getPohExitInfo(LANDING, allInside, 0));
	}

	// ---------------------------------------------------------------
	// POH exit label tables — every table entry is pinned literally so
	// the table conversion provably preserves the chain's output.
	// ---------------------------------------------------------------

	@Test
	public void objInfoLabelTablePinsEveryPairInFirstMatchOrder()
	{
		// Order is load-bearing: the first objInfo.contains(match) wins.
		assertEquals(4, PathAnnotator.OBJINFO_LABELS.size());
		assertEquals(List.of("Amulet of Glory", "Mounted Glory: "),
			PathAnnotator.OBJINFO_LABELS.get(0));
		assertEquals(List.of("Mythical cape", "Mythical Cape: "),
			PathAnnotator.OBJINFO_LABELS.get(1));
		assertEquals(List.of("Xeric's Talisman", "Xeric's Talisman: "),
			PathAnnotator.OBJINFO_LABELS.get(2));
		assertEquals(List.of("Digsite", "Digsite Pendant: "),
			PathAnnotator.OBJINFO_LABELS.get(3));
		assertEquals("Jewelry Box: ", PathAnnotator.OBJINFO_FALLBACK_LABEL);
	}

	@Test
	public void exitPrefixTablePinsEveryTypeAndThePassthrough()
	{
		assertEquals("Nexus: ",
			PathAnnotator.EXIT_PREFIX.get(TransportType.TELEPORTATION_PORTAL_POH));
		// The missing colon is upstream display text, not a typo — pinned
		// literally so it cannot be normalized to "Fairy Ring: ".
		assertEquals("Fairy Ring ",
			PathAnnotator.EXIT_PREFIX.get(TransportType.FAIRY_RING));
		assertEquals("Spirit Tree: ",
			PathAnnotator.EXIT_PREFIX.get(TransportType.SPIRIT_TREE));
		assertEquals("Obelisk: ",
			PathAnnotator.EXIT_PREFIX.get(TransportType.WILDERNESS_OBELISK));
		// The teleportation box takes the objInfo arm, not this table.
		assertNull(PathAnnotator.EXIT_PREFIX.get(TransportType.TELEPORTATION_BOX));
		// Unlisted types pass the exit info through unprefixed.
		assertNull(PathAnnotator.EXIT_PREFIX.get(TransportType.TELEPORTATION_ITEM));
	}

	@Test
	public void testGetPohExitInfoLabelArms()
	{
		// Every objInfo pair plus the null/unmatched fallback, end to end.
		assertEquals("Mythical Cape: Falador", annotator.getPohExitInfo(LANDING,
			pohExitPath(transport(TransportType.TELEPORTATION_BOX,
				"Falador", "Mounted Mythical cape", 0)), 0));
		assertEquals("Xeric's Talisman: Xeric's Heart", annotator.getPohExitInfo(LANDING,
			pohExitPath(transport(TransportType.TELEPORTATION_BOX,
				"Xeric's Heart", "Xeric's Talisman", 0)), 0));
		assertEquals("Digsite Pendant: Digsite", annotator.getPohExitInfo(LANDING,
			pohExitPath(transport(TransportType.TELEPORTATION_BOX,
				"Digsite", "Digsite pendant", 0)), 0));
		assertEquals("Jewelry Box: Al Kharid", annotator.getPohExitInfo(LANDING,
			pohExitPath(transport(TransportType.TELEPORTATION_BOX,
				"Al Kharid", "Basic Jewellery Box 37492", 0)), 0));
		assertEquals("Jewelry Box: Home", annotator.getPohExitInfo(LANDING,
			pohExitPath(transport(TransportType.TELEPORTATION_BOX,
				"Home", null, 0)), 0));

		// First-match order: an objInfo matching two pairs takes the earlier.
		assertEquals("Mounted Glory: Edgeville", annotator.getPohExitInfo(LANDING,
			pohExitPath(transport(TransportType.TELEPORTATION_BOX,
				"Edgeville", "Amulet of Glory Digsite", 0)), 0));

		// Every exitType pair plus the passthrough arm, end to end.
		assertEquals("Fairy Ring DIQ", annotator.getPohExitInfo(LANDING,
			pohExitPath(transport(TransportType.FAIRY_RING, "DIQ", null, 0)), 0));
		assertEquals("Spirit Tree: Tree Gnome Village", annotator.getPohExitInfo(LANDING,
			pohExitPath(transport(TransportType.SPIRIT_TREE,
				"Tree Gnome Village", null, 0)), 0));
		assertEquals("Obelisk: Level 44", annotator.getPohExitInfo(LANDING,
			pohExitPath(transport(TransportType.WILDERNESS_OBELISK,
				"Level 44", null, 0)), 0));
		assertEquals("Grand seed pod", annotator.getPohExitInfo(LANDING,
			pohExitPath(transport(TransportType.TELEPORTATION_ITEM,
				"Grand seed pod", null, 0)), 0));
	}

	private static List<PathStep> pohExitPath(Transport exitTransport)
	{
		int inside1 = WorldPointUtil.packWorldPoint(1900, 7060, 0);
		int inside2 = WorldPointUtil.packWorldPoint(1901, 7060, 0);
		int outside = WorldPointUtil.packWorldPoint(3000, 3300, 0);
		return List.of(
			new PathStep(outside, BankVisitState.CARRIED),
			new PathStep(inside1, BankVisitState.CARRIED),
			new PathStep(inside2, BankVisitState.CARRIED),
			new PathStep(outside, BankVisitState.CARRIED, exitTransport));
	}

	// ---------------------------------------------------------------
	// Display facades — detached arm and attached delegation
	// ---------------------------------------------------------------

	@Test
	public void detachedAnnotatorAnswersEveryDisplayReadWithTheEmptyArm()
	{
		PathAnnotator detached = PathAnnotatorTestServices.forTesting();

		assertNull(detached.getMap());
		assertNull(detached.getTransports());
		assertNull(detached.getAllDisplayTransports());
		assertNull(detached.getEligibility());
		assertNull(detached.getDestinations("fairy_ring"));
		assertFalse(detached.hasDestination("fairy_ring"));
		assertFalse(detached.isBankOpen());
		assertNull(detached.getBankPickup(List.of(), 0, null));
	}

	@Test
	public void displayFacadesDelegateToTheAttachedConfig()
	{
		PathfinderConfig config = mock(PathfinderConfig.class);
		CollisionMap map = mock(CollisionMap.class);
		PrimitiveIntHashMap<Transport[]> transports = new PrimitiveIntHashMap<>(4);
		PrimitiveIntHashMap<Transport[]> allTransports = new PrimitiveIntHashMap<>(4);
		// TransportEligibility is a final value type — a real empty snapshot
		// proves the pass-through just as well as a mock would.
		TransportEligibility eligibility =
			TransportEligibility.forPlayerAndBank(Map.of(), Map.of(), 0, Map.of());
		Set<Integer> destinations = Set.of(1, 2);
		when(config.getMap()).thenReturn(map);
		when(config.getTransports()).thenReturn(transports);
		when(config.getAllDisplayTransports()).thenReturn(allTransports);
		when(config.getEligibility()).thenReturn(eligibility);
		when(config.getDestinations("fairy_ring")).thenReturn(destinations);
		when(config.hasDestination("fairy_ring")).thenReturn(true);

		annotator.attach(config);

		assertSame(map, annotator.getMap());
		assertSame(transports, annotator.getTransports());
		assertSame(allTransports, annotator.getAllDisplayTransports());
		assertSame(eligibility, annotator.getEligibility());
		assertSame(destinations, annotator.getDestinations("fairy_ring"));
		assertTrue(annotator.hasDestination("fairy_ring"));
	}

	@Test
	public void isBankOpenReadsItemStateAndBankPickupReadsConfig()
	{
		ItemStateService itemState = mock(ItemStateService.class);
		PathfinderConfig config = mock(PathfinderConfig.class);
		PathAnnotator wired = PathAnnotatorTestServices.forTesting(pohService, itemState);
		wired.attach(config);

		assertFalse(wired.isBankOpen());

		ItemContainer bank = mock(ItemContainer.class);
		when(itemState.getBank()).thenReturn(bank);
		assertTrue(wired.isBankOpen());

		List<PathStep> path = List.of(new PathStep(LANDING, BankVisitState.CARRIED));
		BankPickupAnalysis analysis = new BankPickupAnalysis(
			List.of(List.of(Map.of(954, 1L))), Set.of(954));
		when(config.getBankPickup(path, 0, null)).thenReturn(analysis);

		BankPickupResult result = wired.getBankPickup(path, 0, null);
		assertNotNull(result);
		assertEquals(Set.of(954), result.bankItemIds);
		assertEquals("the raw pickup map is formatted into a phrase",
			List.of("1 Unknown item"), result.phrases);
	}
}
