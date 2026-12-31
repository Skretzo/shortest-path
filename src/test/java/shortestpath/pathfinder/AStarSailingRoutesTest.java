package shortestpath.pathfinder;

import shortestpath.presentation.PathAnnotatorTestServices;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import org.junit.BeforeClass;
import org.junit.Test;
import shortestpath.TestShortestPathConfig;
import shortestpath.presentation.PathAnnotator;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.astar.RoutingStatic;
import shortestpath.pathfinder.sailing.SailingFleet;
import shortestpath.pathfinder.sailing.SailingMooring;
import shortestpath.pathfinder.sailing.SailingMoorings;
import shortestpath.pathfinder.sailing.SeaFlags;
import shortestpath.sailing.SeaArea;
import shortestpath.pathfinder.sailing.SailingVessel;
import shortestpath.settings.TeleportationItem;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

/**
 * Routes that sail between moorings on the real map, through {@link AStarPathfinder}: sailing is a transport from one
 * mooring's land tile to another's, taken when it is quicker and only with a boat moored where it boards.
 */
public class AStarSailingRoutesTest
{
	private static final int PORT_SARIM_DOCK = point(3050, 3193);
	private static final int DOGNOSE_MOORING = point(3060, 2639);
	// An anagram clue inland on the Great Conch, an island only a boat reaches
	private static final int GREAT_CONCH_CLUE = point(3143, 2423);
	private static final int WITCHAVEN_DOCK = point(2746, 3305);
	// Port Sarim's food shop, a short walk from the dock
	private static final int WYDINS = point(3014, 3206);
	private static final int SUMMER_SHORE = point(3174, 2368);
	// Open water in the bay south of Port Sarim
	private static final int PORT_SARIM_BAY = point(3045, 3180);
	// The Mudskipper Point dive site, a sea-charting spot
	private static final int MUDSKIPPER_DIVE = point(2979, 3085);
	private static final int PANDEMONIUM_DOCK = point(3069, 2987);
	private static final int PORT_TYRAS_DOCK = point(2144, 3121);
	// A sea-charting sealed crate off Isafdar, in crystal-flecked water
	private static final int ISAFDAR_CRATE = point(2161, 3203);
	// Off the Ruins of Unkah, and past the Elid Delta islands: a raft gets up the middle channel, a skiff doesn't
	private static final int OFF_UNKAH = point(3143, 2847);
	private static final int PAST_THE_ELID_DELTA = point(3273, 2738);
	// A sea-charting spot: document the water depth in the south of the Pearl Bank
	private static final int SOUTH_OF_THE_PEARL_BANK = point(3276, 2130);
	private static final int VARROCK = point(3213, 3424);
	// Where the slayer ring lands in Wyrmscraig Cavern, among its Slayer monsters
	private static final int CAVERN_SLAYER = point(2581, 8633);
	private static final SailingFleet ABOARD_IN_THE_BAY = new SailingFleet(List.of(),
		new SailingFleet.Aboard(PORT_SARIM_BAY, SailingVessel.of(SailingVessel.Kind.RAFT, 256)));

	private static final SailingFleet RAFT_AT_EVERY_DOCK = atEveryDock(SailingVessel.of(SailingVessel.Kind.RAFT, 256));

	private static RoutingStatic routingStatic;

	@BeforeClass
	public static void buildRoutingStatic()
	{
		routingStatic = TestWorldData.routingStatic();
	}

	@Test
	public void aRecoveryIsPaidFromTheBankWithoutVisitingIt()
	{
		// The shipwright takes the fee from the bank: no bank visit, with bank visits on or off
		SailingVessel raft = SailingVessel.of(SailingVessel.Kind.RAFT, 256);
		AStarPathfinder carried = search(recoveredFor(raft, 4125), 4125, 99, QuestState.FINISHED, false, PORT_SARIM_DOCK,
			MUDSKIPPER_DIVE);
		assertTrue(carried.getResult().isReached());
		for (boolean bankPath : new boolean[] {false, true})
		{
			AStarPathfinder banked = search(recoveredFor(raft, 4125), 0, 99, QuestState.FINISHED, bankPath, PORT_SARIM_DOCK,
				MUDSKIPPER_DIVE);
			assertTrue(banked.getPath().stream().allMatch(step -> step.getBankVisitState() == shortestpath.pathfinder.BankVisitState.CARRIED));
			assertTrue(banked.getPath().stream().anyMatch(step -> step.getTransport() != null
				&& step.getTransport().getDisplayInfo() != null && step.getTransport().getDisplayInfo().startsWith("Recover")));
			assertEquals(carried.getResult().getPathCost(), banked.getResult().getPathCost());
		}
	}

	@Test
	public void aWalkCheaperThanSailingIsKept()
	{
		AStarPathfinder walking = search(SailingFleet.NONE, 99, PORT_SARIM_DOCK, WYDINS);
		AStarPathfinder sailing = search(RAFT_AT_EVERY_DOCK, 99, PORT_SARIM_DOCK, WYDINS);
		assertTrue(walking.getResult().isReached());
		assertTrue(sailing.getResult().isReached());
		assertEquals(walking.getResult().getPathCost(), sailing.getResult().getPathCost());
		assertEquals(positions(walking.getPath()), positions(sailing.getPath()));
		assertEquals(-1, lastSailing(sailing.getPath()));
	}

	@Test
	public void sailingCheaperThanWalkingIsTakenAndItsLegFilledIn()
	{
		AStarPathfinder walking = search(SailingFleet.NONE, 99, PORT_SARIM_DOCK, WITCHAVEN_DOCK);
		AStarPathfinder sailing = search(RAFT_AT_EVERY_DOCK, 99, PORT_SARIM_DOCK, WITCHAVEN_DOCK);
		assertTrue(walking.getResult().isReached());
		assertTrue(sailing.getResult().isReached());
		assertTrue(sailing.getResult().getPathCost() + " < " + walking.getResult().getPathCost(),
			sailing.getResult().getPathCost() < walking.getResult().getPathCost());
		List<PathStep> path = sailing.getPath();
		int landing = transportIndex(path);
		assertTrue("the route sails", landing > 0);
		Transport transport = path.get(landing).getTransport();
		assertEquals(TransportType.SAILING, transport.getType());
		// Before the landing: where the boat casts off, in docking range of the berth, then a point per move, the last
		// within docking range of the next berth
		int legStart = landing;
		while (legStart > 0 && path.get(legStart - 1).isSailing()) legStart--;
		assertTrue("the leg has moves", landing - legStart > 2);
		assertTrue(SailingMoorings.atLand(transport.getOrigin()).inDockingRange(path.get(legStart).getPackedPosition()));
		assertTrue(SailingMoorings.atLand(transport.getDestination()).inDockingRange(path.get(landing - 1).getPackedPosition()));
		assertEquals(transport.getOrigin(), path.get(legStart - 1).getPackedPosition());
	}

	@Test
	public void anIslandOnlyABoatReachesIsReached()
	{
		assertFalse(search(SailingFleet.NONE, 99, PORT_SARIM_DOCK, GREAT_CONCH_CLUE).getResult().isReached());
		AStarPathfinder search = search(RAFT_AT_EVERY_DOCK, 99, PORT_SARIM_DOCK, GREAT_CONCH_CLUE);
		PathfinderResult result = search.getResult();
		assertTrue(result.getMessage(), result.isReached());
		List<PathStep> path = search.getPath();
		assertEquals(GREAT_CONCH_CLUE, path.get(path.size() - 1).getPackedPosition());
		assertTrue(walked(path.get(path.size() - 1)));
		assertTrue("and walks after docking", transportIndex(path) < path.size() - 2);
	}

	@Test
	public void aBoatAtAnotherHullSpeedTakesItsOwnTimes()
	{
		// Each boat sails at its own speed
		AStarPathfinder timed = search(RAFT_AT_EVERY_DOCK, 99, PORT_SARIM_DOCK, GREAT_CONCH_CLUE);
		AStarPathfinder quicker = search(atEveryDock(SailingVessel.of(SailingVessel.Kind.RAFT, 384)), 99,
			PORT_SARIM_DOCK, GREAT_CONCH_CLUE);
		assertTrue(quicker.getResult().getMessage(), quicker.getResult().isReached());
		assertTrue(quicker.getResult().getPathCost() + " < " + timed.getResult().getPathCost(),
			quicker.getResult().getPathCost() < timed.getResult().getPathCost());
		assertLegDocksWhereItLands(quicker.getPath());
	}

	@Test
	public void aMooringAboveTheAccountsLevelIsNotDocked()
	{
		// Dognose Island's mooring needs 40 Sailing
		assertFalse(search(RAFT_AT_EVERY_DOCK, 30, PORT_SARIM_DOCK, DOGNOSE_MOORING).getResult().isReached());
		AStarPathfinder high = search(RAFT_AT_EVERY_DOCK, 40, PORT_SARIM_DOCK, DOGNOSE_MOORING);
		assertTrue(high.getResult().getMessage(), high.getResult().isReached());
	}

	@Test
	public void aMooringWhoseQuestIsNotStartedIsNotDocked()
	{
		// The Summer Shore needs Troubled Tortugans started: its progress varbit above 0
		assertFalse(docksAtSummerShore(0));
		assertTrue(docksAtSummerShore(1));
	}

	// Whether the Summer Shore is a mooring the account may dock at, with varbits checked and Troubled Tortugans' at value
	private static boolean docksAtSummerShore(int value)
	{
		Client client = mock(Client.class);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getClientThread()).thenReturn(Thread.currentThread());
		when(client.getDBTableRows(DBTableID.Quest.ID)).thenReturn(List.of());
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(99);
		when(client.getRealSkillLevel(any(Skill.class))).thenReturn(99);
		when(client.getVarbitValue(net.runelite.api.gameval.VarbitID.TT)).thenReturn(value);
		PathfinderConfig config = new TestPathfinderConfig(client, new TestShortestPathConfig(), QuestState.FINISHED, false, true)
		{
			@Override
			protected SailingFleet sailingFleet()
			{
				return RAFT_AT_EVERY_DOCK;
			}
		};
		config.refresh();
		return config.prepareSailingCapability().moorings().stream().anyMatch(m -> m.name().equals("The Summer Shore"));
	}

	@Test
	public void noBoatAtAnyMooringRoutesAsWithoutBoats()
	{
		SailingFleet unknown = nowhere(SailingVessel.of(SailingVessel.Kind.RAFT, 256));
		AStarPathfinder search = search(unknown, 99, PORT_SARIM_DOCK, WITCHAVEN_DOCK);
		AStarPathfinder none = search(SailingFleet.NONE, 99, PORT_SARIM_DOCK, WITCHAVEN_DOCK);
		assertEquals(none.getResult().getPathCost(), search.getResult().getPathCost());
		assertEquals(positions(none.getPath()), positions(search.getPath()));
	}

	@Test
	public void onlyTheKindOfBoatTheAccountHasIsSailed()
	{
		SailingFleet sloop = atEveryDock(SailingVessel.of(SailingVessel.Kind.SLOOP, 256));
		AStarPathfinder search = search(sloop, 99, PORT_SARIM_DOCK, WITCHAVEN_DOCK);
		int landing = transportIndex(search.getPath());
		assertTrue(landing > 0);
		assertNotNull(search.debugStats().get("Sea"));
	}

	@Test
	public void recoveryHintForASeaTargetIsAttachedAtTheDock()
	{
		SailingVessel raft = SailingVessel.of(SailingVessel.Kind.RAFT, 256);
		AStarPathfinder sailing = search(recoveredFor(raft, 4125), 4125, 99, QuestState.FINISHED, false, PORT_SARIM_DOCK,
			MUDSKIPPER_DIVE);
		assertTrue(sailing.getResult().isReached());
		List<PathStep> path = sailing.getPath();
		int boarding = transportIndex(path);
		assertTrue(boarding > 0);
		Transport transport = path.get(boarding).getTransport();
		assertEquals(path.get(boarding - 1).getPackedPosition(), transport.getOrigin());
		assertTrue(path.get(boarding).isSailing());
		assertEquals("Recover raft (4,125 gp), then sail to the target", transport.getDisplayInfo());
		assertEquals(4125, transport.getItemRequirements().getRequirements().get(0).getBranches().get(0).getQuantity());
		PathAnnotator annotator = PathAnnotatorTestServices.forTesting();
		PathfinderConfig empty = org.mockito.Mockito.mock(PathfinderConfig.class);
		org.mockito.Mockito.when(empty.getTransportsPacked(org.mockito.ArgumentMatchers.any()))
			.thenReturn(new shortestpath.PrimitiveIntHashMap<>(1));
		org.mockito.Mockito.when(empty.getUsableTeleports(org.mockito.ArgumentMatchers.any()))
			.thenReturn(new Transport[0]);
		annotator.setPathfinderConfig(empty);
		assertEquals(Set.of(transport), annotator.transportsForEdge(path.get(boarding - 1),
			annotator.nextPathStep(path, boarding - 1)));
		assertTrue(annotator.transportsForEdge(path.get(path.size() - 2),
			annotator.nextPathStep(path, path.size() - 2)).isEmpty());
	}

	@Test
	public void landToATargetAtSeaBoardsAndSailsThere()
	{
		AStarPathfinder walking = search(SailingFleet.NONE, 99, PORT_SARIM_DOCK, MUDSKIPPER_DIVE);
		assertFalse("walking alone cannot reach the sea", walking.getResult().isReached());
		AStarPathfinder sailing = search(RAFT_AT_EVERY_DOCK, 99, PORT_SARIM_DOCK, MUDSKIPPER_DIVE);
		PathfinderResult result = sailing.getResult();
		assertTrue(result.getMessage(), result.isReached());
		assertEquals("the requested target, not the boat's tile", MUDSKIPPER_DIVE, result.getTarget());
		assertEquals(MUDSKIPPER_DIVE, sailing.getSeaTarget());
		List<PathStep> path = sailing.getPath();
		assertEquals(PORT_SARIM_DOCK, path.get(0).getPackedPosition());
		assertTrue(path.get(path.size() - 1).isSailing());
		assertNotNull(sailing.debugStats().get("Sea"));
	}

	@Test
	public void aBlockedTargetInTheSeaIsSailedAlongside()
	{
		// A rock in the Bay of Sarim, as sea charting asks for: blocked, not sea itself, no land beside it
		int rock = point(3079, 3231);
		assertFalse("walking alone cannot reach it", search(SailingFleet.NONE, 99, PORT_SARIM_DOCK, rock)
			.getResult().isReached());
		AStarPathfinder sailing = search(RAFT_AT_EVERY_DOCK, 99, PORT_SARIM_DOCK, rock);
		PathfinderResult result = sailing.getResult();
		assertTrue(result.getMessage(), result.isReached());
		assertEquals("the requested target, not the boat's tile", rock, result.getTarget());
		assertEquals(rock, sailing.getSeaTarget());
		List<PathStep> path = sailing.getPath();
		PathStep last = path.get(path.size() - 1);
		assertTrue(last.isSailing());
		assertEquals("the boat stops beside the rock", 1, WorldPointUtil.distanceBetween(rock, last.getPackedPosition()));
	}

	@Test
	public void aboardToABlockedTargetInTheSeaSailsAlongside()
	{
		// The Crunch Poster, a sea-charting spot, from a raft close by (#1119)
		int boat = point(2934, 3130), poster = point(2944, 3138);
		AStarPathfinder search = search(aboard(boat, SailingVessel.Kind.RAFT), 99, boat, poster);
		PathfinderResult result = search.getResult();
		assertTrue(result.getMessage(), result.isReached());
		assertEquals(poster, result.getTarget());
		assertEquals(poster, search.getSeaTarget());
		assertEquals(7, result.getPathCost());
		List<PathStep> path = search.getPath();
		for (PathStep step : path) assertTrue(step.isSailing());
		int end = path.get(path.size() - 1).getPackedPosition();
		assertEquals(point(2943, 3137), end);
		assertEquals("the boat has arrived there", poster, search.sailingArrivedTarget(end));
	}

	@Test
	public void aboardToATargetAtSeaSailsStraightThere()
	{
		AStarPathfinder search = search(ABOARD_IN_THE_BAY, 99, PORT_SARIM_BAY, MUDSKIPPER_DIVE);
		PathfinderResult result = search.getResult();
		assertTrue(result.getMessage(), result.isReached());
		List<PathStep> path = search.getPath();
		assertEquals(PORT_SARIM_BAY, path.get(0).getPackedPosition());
		// No walking from the boat's tile: the route is the leg alone
		for (PathStep step : path) assertTrue(step.isSailing());
		assertEquals(MUDSKIPPER_DIVE, search.getSeaTarget());
	}

	@Test
	public void aboardToLandDocksAndWalks()
	{
		AStarPathfinder search = search(ABOARD_IN_THE_BAY, 99, PORT_SARIM_BAY, WYDINS);
		PathfinderResult result = search.getResult();
		assertTrue(result.getMessage(), result.isReached());
		List<PathStep> path = search.getPath();
		assertEquals(PORT_SARIM_BAY, path.get(0).getPackedPosition());
		assertEquals(WYDINS, path.get(path.size() - 1).getPackedPosition());
		int lastSailing = lastSailing(path);
		assertTrue("docks, then walks", lastSailing > 0 && lastSailing < path.size() - 1);
		assertTrue(walked(path.get(path.size() - 1)));
		// Docking is a transport onto the mooring's land tile, drawn as a jump ashore; the walk carries on from there
		PathStep docking = path.get(lastSailing + 1);
		assertTrue(!docking.isSailing() && docking.getTransport() != null);
		int ashore = docking.getPackedPosition();
		assertTrue(shortestpath.pathfinder.sailing.SailingMoorings.all().stream()
			.anyMatch(mooring -> mooring.landTile() == ashore));
	}

	@Test
	public void aRouteFromAshoreWhileAboardWalks()
	{
		// Another plugin asks for a route from the dock while the player is out in the bay: it starts on foot
		AStarPathfinder search = search(ABOARD_IN_THE_BAY, 99, PORT_SARIM_DOCK, WYDINS);
		PathfinderResult result = search.getResult();
		assertTrue(result.getMessage(), result.isReached());
		List<PathStep> path = search.getPath();
		assertEquals(PORT_SARIM_DOCK, path.get(0).getPackedPosition());
		for (PathStep step : path) assertTrue(!step.isSailing());
	}

	@Test
	public void aboardSailsToAFarMooringNearTheTargetRatherThanOnlyTheNearest()
	{
		// Aboard west of Dognose Island, to the Onyx Crest, an island 200 tiles south whose mooring is not among the
		// nearest the boat: the boat sails there and docks, with no other boat to board on the way
		int offDognose = point(2975, 2485), onyxCrest = point(2994, 2279);
		AStarPathfinder search = search(aboard(offDognose, SailingVessel.Kind.SKIFF), 99, offDognose, onyxCrest);
		assertTrue(search.getResult().getMessage(), search.getResult().isReached());
		List<PathStep> path = search.getPath();
		int lastSailing = lastSailing(path);
		for (int i = 0; i < lastSailing; i++) assertTrue("one stretch at sea, from the start", path.get(i).isSailing());
	}

	@Test
	public void aMooringWithoutABoatIsNotBoardedForATargetAtSea()
	{
		SailingFleet unknown = nowhere(SailingVessel.of(SailingVessel.Kind.RAFT, 256));
		assertFalse(search(unknown, 99, PORT_SARIM_DOCK, MUDSKIPPER_DIVE).getResult().isReached());
	}

	@Test
	public void theWalksEitherSideOfASailingLegAreRewrittenAndTheLegKept()
	{
		// Walk to Port Sarim's dock, sail, then walk from the berth on the far side; and from aboard, dock and walk
		for (AStarPathfinder search : List.of(search(RAFT_AT_EVERY_DOCK, 99, WYDINS, GREAT_CONCH_CLUE),
			search(ABOARD_IN_THE_BAY, 99, PORT_SARIM_BAY, WYDINS),
			search(RAFT_AT_EVERY_DOCK, 99, WYDINS, MUDSKIPPER_DIVE)))
		{
			assertTrue(search.getResult().getMessage(), search.getResult().isReached());
			List<PathStep> path = search.getPath();
			assertFalse("the walks become clicks", search.getClickPoints().isEmpty());
			int sailing = 0;
			for (int i = 1; i < path.size(); i++)
			{
				PathStep from = path.get(i - 1), to = path.get(i);
				if (to.isSailing()) sailing++;
				// A walking step is one tile from the last: the rewrite never walks across the sea
				if (walked(to) && walked(from))
					assertTrue(i + ": " + from.getPackedPosition() + " -> " + to.getPackedPosition(),
						WorldPointUtil.distanceBetween(from.getPackedPosition(), to.getPackedPosition()) <= 1);
			}
			// The boat in the bay is two moves from docking range, so its stretch may be that short
			assertTrue("the leg is kept", sailing >= 2);
			for (int kept : search.getKeptStepIndices())
				assertTrue(walked(path.get(kept)));
		}
	}

	@Test
	public void aTargetInRestrictedWaterIsReachedOnlyWithThePart()
	{
		SailingVessel skiff = SailingVessel.of(SailingVessel.Kind.SKIFF, 256);
		AStarPathfinder without = search(atEveryDock(skiff), 99, PORT_TYRAS_DOCK, ISAFDAR_CRATE);
		assertFalse(without.getResult().isReached());
		AStarPathfinder with = search(atEveryDock(skiff.withAreas(Set.of(SeaArea.CRYSTALLINE))), 99, PORT_TYRAS_DOCK,
			ISAFDAR_CRATE);
		assertTrue(with.getResult().getMessage(), with.getResult().isReached());
		assertEquals(ISAFDAR_CRATE, with.getSeaTarget());
	}

	@Test
	public void aLegThroughRestrictedWaterIsSailedOnlyWithThePart()
	{
		// Straight through Tempor Tantrum with a stormy mast, round it without
		SailingVessel raft = SailingVessel.of(SailingVessel.Kind.RAFT, 256);
		AStarPathfinder round = search(atEveryDock(raft), 99, PANDEMONIUM_DOCK, DOGNOSE_MOORING);
		AStarPathfinder through = search(atEveryDock(raft.withAreas(Set.of(SeaArea.TEMPOR_TANTRUM))), 99,
			PANDEMONIUM_DOCK, DOGNOSE_MOORING);
		assertTrue(round.getResult().isReached());
		assertTrue(through.getResult().isReached());
		assertTrue(through.getResult().getPathCost() + " < " + round.getResult().getPathCost(),
			through.getResult().getPathCost() < round.getResult().getPathCost());
		// The filled-in leg sails through the storm with the part, and keeps out of it without
		CollisionMap map = new CollisionMap(TestWorldData.map());
		SeaFlags sea = SeaFlags.of(map);
		assertTrue(through.getPath().stream().anyMatch(step -> step.isSailing()
			&& sea.area(step.getPackedPosition()) == SeaArea.TEMPOR_TANTRUM));
		for (PathStep step : round.getPath())
		{
			if (step.isSailing()) assertNull(sea.area(step.getPackedPosition()));
		}
	}

	@Test
	public void waterTheHullCannotGetThroughIsKnownOutOfReachWithoutSailing()
	{
		AStarPathfinder sloop = search(aboard(OFF_UNKAH, SailingVessel.Kind.SLOOP), 99, OFF_UNKAH, PAST_THE_ELID_DELTA);
		assertFalse(sloop.getResult().isReached());
		AStarPathfinder raft = search(aboard(OFF_UNKAH, SailingVessel.Kind.RAFT), 99, OFF_UNKAH, PAST_THE_ELID_DELTA);
		assertTrue(raft.getResult().getMessage(), raft.getResult().isReached());
	}

	@Test
	public void aSkiffSailsUpTheElidDelta()
	{
		// As in game, though only with the sandbar at the top of the delta's neck opened (#1046)
		AStarPathfinder skiff = search(aboard(OFF_UNKAH, SailingVessel.Kind.SKIFF), 99, OFF_UNKAH, PAST_THE_ELID_DELTA);
		assertTrue(skiff.getResult().getMessage(), skiff.getResult().isReached());
	}

	@Test
	public void aBoatDockedInWyrmscraigCavernIsTeleportedTo()
	{
		// Players dock in the cavern for its Slayer monsters. No boat sails in or out, as the cave mouth isn't
		// modelled, but Teleport to Boat lands at the cavern's mooring
		SailingMooring cavern = SailingMoorings.all().stream().filter(m -> m.name().equals("Wyrmscraig Cavern")).findFirst().orElseThrow();
		SailingVessel skiff = SailingVessel.of(SailingVessel.Kind.SKIFF, 256);
		Item[] runes = {new Item(ItemID.EARTHRUNE, 2), new Item(ItemID.WATERRUNE, 2), new Item(ItemID.LAWRUNE, 2)};
		// Fallen From Grace done, as docking in the cavern needs it started
		Map<Integer, Integer> varbits = Map.of(net.runelite.api.gameval.VarbitID.FFG, 16);
		SailingFleet docked = new SailingFleet(List.of(SailingFleet.Boat.at(skiff, cavern.dock(), SailingFleet.UNAVAILABLE,
			shortestpath.sailing.SailingBoat.GREATER_FOCUS)), null);
		AStarPathfinder search = search(config(docked, 99, QuestState.FINISHED, false, varbits, runes), VARROCK, CAVERN_SLAYER);
		assertTrue(search.getResult().getMessage(), search.getResult().isReached());
		assertTrue(search.getPath().stream().anyMatch(step -> step.getTransport() != null
			&& "Teleport to Boat".equals(step.getTransport().getDisplayInfo())
			&& step.getTransport().getDestination() == cavern.landTile()));
		assertTrue("no boat sails", search.getPath().stream().noneMatch(PathStep::isSailing));

		// Moored at Catherby instead, the teleport lands there
		SailingMooring catherby = SailingMoorings.all().stream().filter(m -> m.name().equals("Catherby")).findFirst().orElseThrow();
		SailingFleet elsewhere = new SailingFleet(List.of(SailingFleet.Boat.at(skiff, catherby.dock(), SailingFleet.UNAVAILABLE,
			shortestpath.sailing.SailingBoat.GREATER_FOCUS)), null);
		AStarPathfinder away = search(config(elsewhere, 99, QuestState.FINISHED, false, varbits, runes), VARROCK, CAVERN_SLAYER);
		assertTrue(away.getPath().stream().noneMatch(step -> step.getTransport() != null
			&& step.getTransport().getDestination() == cavern.landTile()));
	}

	// One of each of the boats moored at every dock
	private static SailingFleet atEveryDock(SailingVessel... vessels)
	{
		List<SailingFleet.Boat> boats = new ArrayList<>();
		for (SailingVessel vessel : vessels)
			for (SailingMooring mooring : SailingMoorings.all())
				if (mooring.dock() >= 0) boats.add(SailingFleet.Boat.at(vessel, mooring.dock(), SailingFleet.UNAVAILABLE, 0));
		return new SailingFleet(boats, null);
	}

	// The boat moored at no known mooring: it can't be boarded anywhere
	private static SailingFleet nowhere(SailingVessel vessel)
	{
		return new SailingFleet(List.of(SailingFleet.Boat.at(vessel, -1, SailingFleet.UNAVAILABLE, 0)), null);
	}

	// The boat moored at no known mooring, which a shipwright brings for cost coins
	private static SailingFleet recoveredFor(SailingVessel vessel, int cost)
	{
		return new SailingFleet(List.of(SailingFleet.Boat.at(vessel, -1, cost, 0)), null);
	}

	// Aboard a boat with every part, as the plugin takes the boat the player is on to be: only its hull limits it
	private static SailingFleet aboard(int tile, SailingVessel.Kind kind)
	{
		return new SailingFleet(List.of(), new SailingFleet.Aboard(tile, SailingVessel.of(kind, 256).withAreas(SeaArea.ALL)));
	}

	@Test
	public void aboardWithNoWayToATargetAtSeaIsUnreachable()
	{
		// Aboard a raft, which takes no part for fetid water, with no other boat: nothing sails to the target in it,
		// so the search has no target at all, and finds no route rather than failing
		AStarPathfinder search = search(aboard(point(2392, 2749), SailingVessel.Kind.RAFT), 99, point(2392, 2749),
			point(2397, 2768));
		assertFalse(search.getResult().isReached());
		assertEquals(PathTerminationReason.SEARCH_EXHAUSTED, search.getResult().getTerminationReason());
	}

	@Test
	public void aSlowBoatSailsStraightToATargetAtSeaRatherThanByALegAndBoardingAgain()
	{
		// From Void Knights' Outpost to the south of the Pearl Bank, a raft at 1.5 tiles a tick takes 586 ticks straight
		// there. The stored leg to The Onyx Crest, timed as the fastest boat's scaled by top speed, looked 22 ticks quicker
		// than the raft really sails it, so docking there and boarding again looked quicker too
		SailingMooring outpost = SailingMoorings.all().stream().filter(m -> m.name().equals("Void Knights' Outpost")).findFirst().orElseThrow();
		SailingVessel raft = SailingVessel.of(SailingVessel.Kind.RAFT, 192).withAreas(Set.of(SeaArea.TEMPOR_TANTRUM));
		AStarPathfinder search = search(atEveryDock(raft), 99, QuestState.NOT_STARTED, outpost.landTile(), SOUTH_OF_THE_PEARL_BANK);
		assertTrue(search.getResult().getMessage(), search.getResult().isReached());
		List<Integer> boarded = search.getPath().stream().map(PathStep::getTransport)
			.filter(transport -> transport != null && transport.getType() == shortestpath.transport.TransportType.SAILING)
			.map(Transport::getOrigin).collect(Collectors.toList());
		assertEquals("one trip, boarded at the outpost", List.of(outpost.landTile()), boarded);
	}

	@Test
	public void theBoatThatGetsThereFirstIsTheOneSailed()
	{
		// Two rafts at every dock: only one has the part to sail straight through Tempor Tantrum
		SailingVessel raft = SailingVessel.of(SailingVessel.Kind.RAFT, 256);
		SailingVessel fitted = raft.withAreas(Set.of(SeaArea.TEMPOR_TANTRUM));
		AStarPathfinder alone = search(atEveryDock(fitted), 99, PANDEMONIUM_DOCK, DOGNOSE_MOORING);
		AStarPathfinder both = search(atEveryDock(raft, fitted), 99, PANDEMONIUM_DOCK, DOGNOSE_MOORING);
		assertEquals(alone.getResult().getPathCost(), both.getResult().getPathCost());
		// Only the fitted raft may sail into the storm
		SeaFlags sea = SeaFlags.of(new CollisionMap(TestWorldData.map()));
		assertTrue(both.getPath().stream().anyMatch(step -> step.isSailing()
			&& sea.area(step.getPackedPosition()) == SeaArea.TEMPOR_TANTRUM));
	}

	@Test
	public void aBoatAboardArrivesWhenItsHullCoversTheTargetLive()
	{
		AStarPathfinder search = search(ABOARD_IN_THE_BAY, 99, PORT_SARIM_BAY, MUDSKIPPER_DIVE);
		assertTrue(search.getResult().isReached());
		assertEquals(MUDSKIPPER_DIVE, search.sailingArrivedTarget(MUDSKIPPER_DIVE));
		assertEquals(WorldPointUtil.UNDEFINED, search.sailingArrivedTarget(PORT_SARIM_BAY));
	}

	@Test
	public void aBoatAboardWithTheTargetUnderItsHullHasArrived()
	{
		AStarPathfinder search = search(ABOARD_IN_THE_BAY, 99, PORT_SARIM_BAY, PORT_SARIM_BAY);
		assertTrue(search.getResult().isReached());
		assertEquals(0, search.getResult().getPathCost());
	}

	@Test
	public void aRouteFromAboardCannotLandAtAMooringItsRequirementsBar()
	{
		// With no levels the moorings needing them aren't docked at, and the boat is only left where it can be
		AStarPathfinder search = search(ABOARD_IN_THE_BAY, 1, PORT_SARIM_BAY, GREAT_CONCH_CLUE);
		assertFalse(search.getResult().isReached());
	}

	@Test
	public void aLegThatNeedsRoomToTurnIsStillSailed()
	{
		// The sloop's way from Vatrachos Island to Minotaurs' Rest turns where the graph's runs are close to land: the
		// drawing sails it rather than joining the graph's nodes in straight lines across land
		SailingMooring vatrachos = SailingMoorings.all().stream().filter(m -> m.name().equals("Vatrachos Island")).findFirst().orElseThrow();
		SailingMooring minotaurs = SailingMoorings.all().stream().filter(m -> m.name().equals("Minotaurs' Rest")).findFirst().orElseThrow();
		AStarPathfinder search = search(atEveryDock(SailingVessel.of(SailingVessel.Kind.SLOOP, 384).withAreas(SeaArea.ALL)), 99,
			vatrachos.landTile(), minotaurs.landTile());
		assertTrue(search.getResult().isReached());
		List<PathStep> path = search.getPath();
		assertTrue("the route sails", transportIndex(path) > 0);
		for (int i = 1; i < path.size(); i++)
		{
			if (!PathStep.sailedInto(path, i) || path.get(i).getTransport() != null) continue;
			int from = path.get(i - 1).getPackedPosition(), to = path.get(i).getPackedPosition();
			double length = Math.hypot(WorldPointUtil.unpackWorldX(to) - WorldPointUtil.unpackWorldX(from),
				WorldPointUtil.unpackWorldY(to) - WorldPointUtil.unpackWorldY(from));
			// The longest move at this speed is four ticks on an in-between heading, about 12 tiles
			assertTrue("a move of " + length + " tiles at step " + i, length < 13);
		}
	}

	// The filled-in leg docks at the mooring the transport lands at
	private static void assertLegDocksWhereItLands(List<PathStep> path)
	{
		int landing = transportIndex(path);
		SailingMooring docked = SailingMoorings.atLand(path.get(landing).getTransport().getDestination());
		assertTrue(path.get(landing - 1).isSailing());
		assertTrue(docked.inDockingRange(path.get(landing - 1).getPackedPosition()));
	}

	private static List<Integer> positions(List<PathStep> path)
	{
		return path.stream().map(PathStep::getPackedPosition).collect(Collectors.toList());
	}

	private static int transportIndex(List<PathStep> path)
	{
		for (int i = 0; i < path.size(); i++)
		{
			Transport transport = path.get(i).getTransport();
			if (transport != null && transport.getType() == shortestpath.transport.TransportType.SAILING) return i;
		}
		return -1;
	}

	// A step reached by walking: neither sailed nor by a transport
	private static boolean walked(PathStep step)
	{
		return !step.isSailing() && step.getTransport() == null;
	}

	private static int lastSailing(List<PathStep> path)
	{
		for (int i = path.size() - 1; i >= 0; i--) if (path.get(i).isSailing()) return i;
		return -1;
	}

	private static AStarPathfinder search(SailingFleet fleet, int levels, int start, int target)
	{
		return search(fleet, levels, QuestState.FINISHED, start, target);
	}

	private static AStarPathfinder search(SailingFleet fleet, int levels, QuestState quests, int start, int target)
	{
		return search(fleet, levels, quests, false, start, target);
	}

	private static AStarPathfinder search(SailingFleet fleet, int levels, QuestState quests, boolean bankPath, int start,
		int target)
	{
		return search(fleet, 0, levels, quests, bankPath, start, target);
	}

	// With carried coins in the inventory, and a recovery's 4125 in the bank
	private static AStarPathfinder search(SailingFleet fleet, int carried, int levels, QuestState quests, boolean bankPath,
		int start, int target)
	{
		return search(config(fleet, levels, quests, bankPath, Map.of(), new Item(ItemID.COINS, carried)), start, target);
	}

	private static AStarPathfinder search(PathfinderConfig config, int start, int target)
	{
		AStarPathfinder search = new AStarPathfinder(config, () -> routingStatic, null, start,
			Targets.at(Set.of(target)), null, 1, config.prepareSailingCapability());
		search.run();
		assertNotEquals(PathTerminationReason.CUTOFF_REACHED, search.getResult().getTerminationReason());
		return search;
	}

	// Carrying the items, with varbits at the values given
	private static PathfinderConfig config(SailingFleet fleet, int levels, QuestState quests, boolean bankPath,
		Map<Integer, Integer> varbits, Item... carried)
	{
		Client client = mock(Client.class);
		ItemContainer inventory = mock(ItemContainer.class), bank = mock(ItemContainer.class);
		when(inventory.getItems()).thenReturn(carried);
		varbits.forEach((varbit, value) -> when(client.getVarbitValue(varbit)).thenReturn(value));
		when(bank.getItems()).thenReturn(new Item[] {new Item(ItemID.COINS, 4125)});
		when(client.getItemContainer(InventoryID.INV)).thenReturn(inventory);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getClientThread()).thenReturn(Thread.currentThread());
		when(client.getDBTableRows(DBTableID.Quest.ID)).thenReturn(List.of());
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(levels);
		when(client.getRealSkillLevel(any(Skill.class))).thenReturn(levels);
		TestShortestPathConfig settings = new TestShortestPathConfig();
		// Bank visits pay with what the bank has only in a mode that counts it, as for any transport's items
		settings.setUseTeleportationItemsValue(bankPath ? TeleportationItem.INVENTORY_AND_BANK : TeleportationItem.NONE);
		settings.setCalculationCutoffValue(100);
		PathfinderConfig config = new TestPathfinderConfig(client, settings, quests, true, true)
		{
			@Override
			protected SailingFleet sailingFleet()
			{
				return fleet;
			}
		};
		shortestpath.items.ItemStateService itemState = shortestpath.items.ItemStateTestServices.forTesting();
		config.setItemStateService(itemState);
		itemState.onContainerChanged(InventoryID.BANK, bank);
		config.refresh();
		return config;
	}

	private static int point(int x, int y)
	{
		return WorldPointUtil.packWorldPoint(x, y, 0);
	}
}
