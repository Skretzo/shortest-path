package shortestpath.pathfinder.sailing;

import shortestpath.WorldPointUtil;
import shortestpath.sailing.SailingTestServices;
import shortestpath.items.ItemStateTestServices;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Skill;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.mockito.ArgumentMatchers.any;
import org.mockito.Mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import org.mockito.junit.MockitoJUnitRunner;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.TestShortestPathConfig;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.PathfinderConfig;
import shortestpath.pathfinder.TestPathfinderConfig;
import shortestpath.pathfinder.astar.PreparedRoutingAccount;
import shortestpath.sailing.SeaArea;
import shortestpath.items.ItemStateService;
import shortestpath.settings.TeleportationItem;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

/** The boats the player owns, read from their slots, as sailing transports from the moorings they are at. */
@RunWith(MockitoJUnitRunner.Silent.class)
public class OwnedBoatsTest
{
	// The game's dock ids (moorings.tsv's Dock column)
	private static final int CATHERBY = 6, PORT_ROBERTS = 21;

	@Mock
	Client client;
	private final TestShortestPathConfig config = new TestShortestPathConfig();
	private PathfinderConfig pathfinderConfig;

	@Before
	public void before()
	{
		config.set("calculationCutoff", 30);
		config.set("currencyThreshold", 10000000);
		config.set("useTeleportationItems", TeleportationItem.NONE);
		when(client.getDBTableRows(DBTableID.Quest.ID)).thenReturn(List.of());
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getClientThread()).thenReturn(Thread.currentThread());
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(99);
		pathfinderConfig = new TestPathfinderConfig(client, config);
	}

	@Test
	public void manualStartPreservesRecoveryFees()
	{
		SailingVessel vessel = SailingVessel.of(SailingVessel.Kind.RAFT, 128);
		SailingMooring mooring = mooring("Catherby");
		SailingFleet fleet = new SailingFleet(List.of(SailingFleet.Boat.at(vessel, -1, 4125, 0)),
			new SailingFleet.Aboard(0, vessel));
		PreparedSailingCapability onFoot = new PreparedSailingCapability(fleet, List.of(mooring), SailingTransports.NONE,
			(transport, banked) -> true).onFoot();

		assertTrue(onFoot.fleet().aboard() == null);
		assertEquals(4125, onFoot.fleet().boats().get(0).boardingCost(mooring));
	}

	@Test
	public void noBoatsNoSailing()
	{
		pathfinderConfig.refresh();
		assertTrue(boardedAt(BankVisitState.CARRIED).isEmpty());
	}

	@Test
	public void aMooredBoatSailsFromItsMooringOnly()
	{
		// A skiff in slot 1, moored at Catherby, with a camphor hull (2.5 tiles a tick)
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_OWNED)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_TYPE)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_PORT)).thenReturn(CATHERBY);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_HULL)).thenReturn(4);
		pathfinderConfig.refresh();

		assertEquals(Set.of("Catherby"), new HashSet<>(boardedAt(BankVisitState.CARRIED)));
	}

	@Test
	public void eachBoatEntersOnlyTheWaterItsOwnPartsAllow()
	{
		// Two sloops: slot 1 at Port Roberts with no parts, slot 2 at Catherby with an adamant keel
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_OWNED)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_TYPE)).thenReturn(2);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_PORT)).thenReturn(PORT_ROBERTS);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_OWNED)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_TYPE)).thenReturn(2);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_PORT)).thenReturn(CATHERBY);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_KEEL)).thenReturn(4);
		pathfinderConfig.refresh();

		SailingFleet fleet = pathfinderConfig.prepareSailingCapability().fleet();
		assertEquals(2, fleet.boats().size());
		SailingMooring roberts = mooring("Port Roberts"), catherby = mooring("Catherby");
		for (SailingFleet.Boat boat : fleet.boats())
		{
			boolean keeled = boat.vessel().canEnter(SeaArea.CRYSTALLINE);
			assertEquals(keeled, boat.boardingCost(catherby) == 0);
			assertEquals(!keeled, boat.boardingCost(roberts) == 0);
			assertFalse(boat.vessel().canEnter(SeaArea.KELP));
		}
	}

	@Test
	public void theBoatAboardIsNotAtItsDock()
	{
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_OWNED)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_TYPE)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_PORT)).thenReturn(CATHERBY);
		when(client.getVarbitValue(VarbitID.SAILING_BOARDED_BOAT)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED)).thenReturn(1);
		pathfinderConfig.refresh();

		assertTrue(pathfinderConfig.prepareSailingCapability().fleet().boats().isEmpty());
	}

	@Test
	public void sailOnBoatsOffLeavesTheBoatsMoored()
	{
		config.set("useSailingMoves", false);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_OWNED)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_TYPE)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_PORT)).thenReturn(CATHERBY);
		pathfinderConfig.refresh();

		assertTrue(boardedAt(BankVisitState.CARRIED).isEmpty());
	}

	@Test
	public void recoveryUsesAnInclusiveGpLimitAndOnlyShipwrightPorts()
	{
		recoverableSkiff(4125);
		config.set("boatRecoveryThreshold", 4124);
		pathfinderConfig.refresh();
		assertFalse(canBoardAt("Port Roberts"));
		assertTrue(canBoardAt("Catherby"));

		config.set("boatRecoveryThreshold", 4125);
		pathfinderConfig.refresh();
		assertTrue(canBoardAt("Port Roberts"));
		assertFalse(canBoardAt("Dognose Island"));
		assertTrue(boardedAt(BankVisitState.CARRIED).contains("Port Roberts"));

		config.set("boatRecoveryThreshold", 0);
		pathfinderConfig.refresh();
		assertFalse(canBoardAt("Port Roberts"));
	}

	/**
	 * Each refresh makes the sailing transports, and the fairy rings that need a staff, anew. The account must stay equal
	 * all the same, or every query would build its graph again.
	 */
	@Test
	public void anUnchangedPlayerKeepsAnEqualAccount()
	{
		recoverableSkiff(4125);
		config.set("boatRecoveryThreshold", 4125);
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		ItemContainer inventory = mock(ItemContainer.class);
		when(inventory.getItems()).thenReturn(new Item[]{new Item(ItemID.COINS, 4125), new Item(ItemID.DRAMEN_STAFF, 1)});
		when(client.getItemContainer(InventoryID.INV)).thenReturn(inventory);
		pathfinderConfig.refresh();
		PreparedRoutingAccount account = pathfinderConfig.prepareAStarRoutingAccount(false, WorldPointUtil.UNDEFINED);
		Set<Transport> before = rebuilt();
		pathfinderConfig.refresh();
		Set<Transport> after = rebuilt();

		assertEquals(Set.of(TransportType.SAILING, TransportType.FAIRY_RING),
			after.stream().map(Transport::getType).collect(Collectors.toSet()));
		assertTrue(Collections.disjoint(before, after));
		assertTrue(boardedAt(BankVisitState.CARRIED).contains("Port Roberts"));
		assertEquals(account, pathfinderConfig.prepareAStarRoutingAccount(false, WorldPointUtil.UNDEFINED));
	}

	@Test
	public void recoveryRequiresEnoughCoinsAndAKnownFee()
	{
		// A fee the coins carried don't cover is like any transport's items: not offered
		recoverableSkiff(4124);
		config.set("boatRecoveryThreshold", 4125);
		pathfinderConfig.refresh();
		assertFalse(boardedAt(BankVisitState.CARRIED).contains("Port Roberts"));
		assertFalse(boardedAt(BankVisitState.BANKED).contains("Port Roberts"));

		when(client.getDBTableField(DBTableID.SailingBoat.Row.SAILING_BOAT_SKIFF,
			DBTableID.SailingBoat.COL_RETRIEVAL_COST, 0)).thenReturn(null);
		coins(100000);
		pathfinderConfig.refresh();
		assertFalse(canBoardAt("Port Roberts"));
		assertTrue(canBoardAt("Catherby"));
	}

	@Test
	public void theShipwrightTakesCoinsCarriedOrInTheBank()
	{
		// The shipwright takes the fee from the bank, so no bank visit is needed, whatever the bank settings
		recoverableSkiff(1000);
		config.set("boatRecoveryThreshold", 4125);
		ItemContainer bank = mock(ItemContainer.class);
		when(bank.getItems()).thenReturn(new Item[]{new Item(ItemID.COINS, 3125)});
		ItemStateService items = ItemStateTestServices.forTesting();
		items.onContainerChanged(InventoryID.BANK, bank);
		pathfinderConfig.setItemStateService(items);
		pathfinderConfig.refresh();
		assertFalse("a recovery turns no bank visits on", pathfinderConfig.prepareAStarRoutingAccount(false, WorldPointUtil.UNDEFINED).bankPathEnabled());
		assertTrue(boardedAt(BankVisitState.CARRIED).contains("Port Roberts"));
		Transport recovery = sailing(BankVisitState.CARRIED).stream()
			.filter(t -> t.getDisplayInfo() != null && t.getDisplayInfo().startsWith("Recover")).findFirst().get();
		assertTrue("nothing to withdraw", pathfinderConfig.getEligibility().bankPickupPlan(recovery).items.isEmpty());

		coins(999);
		pathfinderConfig.refresh();
		assertFalse(boardedAt(BankVisitState.CARRIED).contains("Port Roberts"));
		assertFalse(boardedAt(BankVisitState.BANKED).contains("Port Roberts"));
	}

	@Test
	public void aBoatAlreadyAtTheDockIsPreferredToPayingRecovery()
	{
		recoverableSkiff(4125);
		config.set("boatRecoveryThreshold", 4125);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_OWNED)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_TYPE)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_PORT)).thenReturn(PORT_ROBERTS);
		coins(0);
		pathfinderConfig.refresh();
		// The skiff moored there is free to board, so needs no coins carried
		assertTrue(boardedAt(BankVisitState.CARRIED).contains("Port Roberts"));
	}

	@Test
	public void theEstimateTakesTheFasterOfTwoBoats()
	{
		// Skiffs at Catherby: a wooden hull with a brazier, and a rosewood hull. Neither is better for every leg
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_OWNED)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_TYPE)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_PORT)).thenReturn(CATHERBY);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_BRAZIER)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_OWNED)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_TYPE)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_PORT)).thenReturn(CATHERBY);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_HULL)).thenReturn(6);
		pathfinderConfig.refresh();

		// Each boat's bound counts: the rosewood hull's is the lower where both go, the brazier's reaches the icy seas
		Map<Long, Integer> both = bounds(BankVisitState.CARRIED);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_2_OWNED)).thenReturn(0);
		pathfinderConfig.refresh();
		Map<Long, Integer> wooden = bounds(BankVisitState.CARRIED);
		assertTrue(both.keySet().containsAll(wooden.keySet()));
		assertTrue(wooden.entrySet().stream().allMatch(edge -> both.get(edge.getKey()) <= edge.getValue()));
		assertTrue(wooden.entrySet().stream().anyMatch(edge -> both.get(edge.getKey()) < edge.getValue()));
	}

	@Test
	public void identicalBoatsAreBoardedWhereCheapest()
	{
		SailingVessel skiff = SailingVessel.of(SailingVessel.Kind.SKIFF, 256);
		SailingMooring catherby = mooring("Catherby");
		SailingFleet fleet = new SailingFleet(List.of(SailingFleet.Boat.at(skiff, -1, 500, 0),
			SailingFleet.Boat.at(skiff, catherby.dock(), 500, 0), SailingFleet.Boat.at(skiff, -1, 100, 0)), null);
		pathfinderConfig.refresh();
		// The skiff moored at Catherby is boarded there for free, whatever the others cost to bring
		boolean freeFromCatherby = false;
		for (Transport transport : SailingTransports.of(fleet, SailingMoorings.all(), SeaFlags.of(pathfinderConfig.getMap()).legs(), transport -> false).all())
			freeFromCatherby |= transport.getOrigin() == catherby.landTile() && !transport.getDisplayInfo().startsWith("Recover");
		assertTrue(freeFromCatherby);
	}

	@Test
	public void aBoatWithAFocusIsSummonedToOtherMoorings()
	{
		SailingVessel skiff = SailingVessel.of(SailingVessel.Kind.SKIFF, 256);
		SailingMooring catherby = mooring("Catherby"), portSarim = mooring("Port Sarim");
		List<Transport> summoned = new ArrayList<>(), unsummoned = new ArrayList<>();
		pathfinderConfig.refresh();
		SailingLegs legs = SeaFlags.of(pathfinderConfig.getMap()).legs();
		SailingFleet fleet = new SailingFleet(List.of(SailingFleet.Boat.at(skiff, catherby.dock(), SailingFleet.UNAVAILABLE,
			shortestpath.sailing.SailingBoat.BASIC_FOCUS)), null);
		summoned.addAll(SailingTransports.of(fleet, SailingMoorings.all(), legs, transport -> true).all());
		unsummoned.addAll(SailingTransports.of(fleet, SailingMoorings.all(), legs, transport -> false).all());

		// Summoned to Port Sarim, it needs the spell's runes; at Catherby, where it is moored, it is boarded as it is
		assertTrue(summoned.stream().anyMatch(transport -> transport.getOrigin() == portSarim.landTile()
			&& transport.getDisplayInfo().startsWith("Summon skiff, then sail to")
			&& transport.getItemRequirements() != null));
		assertTrue(summoned.stream().noneMatch(transport -> transport.getOrigin() == catherby.landTile()
			&& transport.getDisplayInfo().startsWith("Summon")));
		// Without the spell, or with a basic focus only, it is boarded only where it is moored, and never teleported to
		assertTrue(unsummoned.stream().allMatch(transport -> transport.getOrigin() == catherby.landTile()));
		assertTrue(summoned.stream().noneMatch(transport -> transport.getType() != TransportType.SAILING));
	}

	@Test
	public void aBoatWithAGreaterFocusIsTeleportedTo()
	{
		SailingVessel skiff = SailingVessel.of(SailingVessel.Kind.SKIFF, 256);
		SailingMooring catherby = mooring("Catherby");
		pathfinderConfig.refresh();
		SailingFleet fleet = new SailingFleet(List.of(SailingFleet.Boat.at(skiff, catherby.dock(), SailingFleet.UNAVAILABLE,
			shortestpath.sailing.SailingBoat.GREATER_FOCUS)), null);
		Set<String> teleports = new HashSet<>();
		for (Transport transport : SailingTransports.of(fleet, SailingMoorings.all(),
			SeaFlags.of(pathfinderConfig.getMap()).legs(), transport -> true).all())
		{
			if (transport.getType() == TransportType.SAILING) continue;
			assertEquals(catherby.landTile(), transport.getDestination());
			teleports.add(transport.getDisplayInfo());
		}
		assertEquals(Set.of("Teleport to Boat", "Spellbook Swap (Standard): Teleport to Boat", "Tablet: Teleport to Boat",
			"Sailing cape: Teleport to Boat", "Max cape: Teleport to Boat", "Boat Portal"), teleports);
	}

	@Test
	public void aLunarCasterSummonsAndTeleportsThroughSpellbookSwap()
	{
		Map<String, Integer> standard = boatSpells(0, true), lunar = boatSpells(2, true);
		String summon = "Summon skiff, then sail to X", swap = "Spellbook Swap (Standard): ";
		// On the Standard spellbook the spells are cast as they are; on Lunar only through Spellbook Swap
		assertEquals(Set.of(summon, "Teleport to Boat"), standard.keySet());
		assertEquals(Set.of(swap + summon, swap + "Teleport to Boat"), lunar.keySet());
		// The swap is cast first: 4 ticks more
		assertEquals(standard.get(summon) + 4, (int) lunar.get(swap + summon));
		assertEquals(standard.get("Teleport to Boat") + 4, (int) lunar.get(swap + "Teleport to Boat"));
	}

	@Test
	public void aLunarCasterWithoutSpellbookSwapHasNoBoatSpells()
	{
		assertTrue(boatSpells(2, false).isEmpty());
	}

	@Test
	public void theBoatTabletsAndTheSailingCapeNeedNoRunes()
	{
		config.set("useTeleportationItems", TeleportationItem.INVENTORY);
		Map<String, Integer> items = boatSpells(2, false, new Item(ItemID.POH_TABLET_TELEPORTBOATTOME, 1),
			new Item(ItemID.POH_TABLET_TELEPORTMETOBOAT, 1), new Item(ItemID.SKILLCAPE_SAILING, 1));
		assertEquals(Set.of("Tablet: Summon skiff, then sail to X", "Tablet: Teleport to Boat", "Sailing cape: Teleport to Boat"),
			items.keySet());
	}

	@Test
	public void turningOffTeleportationSpellsTurnsOffTheBoatSpells()
	{
		config.set("useTeleportationSpells", false);
		assertTrue(boatSpells(0, true).isEmpty());
	}

	@Test
	public void theBoatTabletsCanBeRestricted()
	{
		config.set("useTeleportationItems", TeleportationItem.INVENTORY);
		config.set("blockedTeleportItems", ItemID.POH_TABLET_TELEPORTBOATTOME + "," + ItemID.POH_TABLET_TELEPORTMETOBOAT);
		Map<String, Integer> items = boatSpells(2, false, new Item(ItemID.POH_TABLET_TELEPORTBOATTOME, 1),
			new Item(ItemID.POH_TABLET_TELEPORTMETOBOAT, 1), new Item(ItemID.SKILLCAPE_SAILING, 1));
		assertEquals(Set.of("Sailing cape: Teleport to Boat"), items.keySet());
	}

	@Test
	public void aCapsizedBoatIsNotSummoned()
	{
		SailingVessel skiff = SailingVessel.of(SailingVessel.Kind.SKIFF, 256);
		pathfinderConfig.refresh();
		SailingFleet fleet = new SailingFleet(List.of(SailingFleet.Boat.at(skiff, shortestpath.sailing.SailingBoat.DOCK_CAPSIZED,
			500, shortestpath.sailing.SailingBoat.GREATER_FOCUS)), null);
		// Only a shipwright brings it back: no spell, tablet or cape summons it
		for (Transport transport : SailingTransports.of(fleet, SailingMoorings.all(), SeaFlags.of(pathfinderConfig.getMap()).legs(),
			transport -> true).all())
			assertTrue(transport.getDisplayInfo(), transport.getDisplayInfo().startsWith("Recover"));
	}

	@Test
	public void theCapesBringABoatWithoutAFocusToThePandemonium()
	{
		SailingVessel skiff = SailingVessel.of(SailingVessel.Kind.SKIFF, 256);
		SailingMooring catherby = mooring("Catherby"), pandemonium = mooring("The Pandemonium");
		pathfinderConfig.refresh();
		SailingFleet fleet = new SailingFleet(List.of(SailingFleet.Boat.at(skiff, catherby.dock(), SailingFleet.UNAVAILABLE, 0)), null);
		Set<String> ways = new HashSet<>();
		for (Transport transport : SailingTransports.of(fleet, SailingMoorings.all(), SeaFlags.of(pathfinderConfig.getMap()).legs(),
			transport -> true).all())
		{
			if (transport.getOrigin() == catherby.landTile()) continue;
			assertEquals(pandemonium.landTile(), transport.getOrigin());
			ways.add(transport.getDisplayInfo().replaceAll(" to [^,]*$", " to X"));
		}
		assertEquals(Set.of("Sailing cape: Teleport boat to the Pandemonium, then sail to X",
			"Max cape: Features: Teleport skiff (Pandemonium), then sail to X"), ways);
	}

	// The boat spells offered for a skiff with a greater focus moored at Catherby, cast from spellbook with the runes of
	// either way carried and useSpellbookSwap as given: each teleport to the boat, and each summoning to Port Sarim to
	// sail its first stored leg (as "then sail to X"), by label, with its duration
	private Map<String, Integer> boatSpells(int spellbook, boolean useSpellbookSwap)
	{
		return boatSpells(spellbook, useSpellbookSwap, new Item(ItemID.EARTHRUNE, 100), new Item(ItemID.WATERRUNE, 100),
			new Item(ItemID.LAWRUNE, 100), new Item(ItemID.ASTRALRUNE, 100), new Item(ItemID.COSMICRUNE, 100));
	}

	// As above, carrying items
	private Map<String, Integer> boatSpells(int spellbook, boolean useSpellbookSwap, Item... items)
	{
		config.set("useSpellbookSwap", useSpellbookSwap);
		pathfinderConfig = new TestPathfinderConfig(client, config, net.runelite.api.QuestState.FINISHED, false, true);
		recoverableSkiff(0);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_TELEPORT_FOCUS)).thenReturn(shortestpath.sailing.SailingBoat.GREATER_FOCUS);
		when(client.getVarbitValue(VarbitID.SPELLBOOK)).thenReturn(spellbook);
		ItemContainer inventory = mock(ItemContainer.class);
		when(inventory.getItems()).thenReturn(items);
		when(client.getItemContainer(InventoryID.INV)).thenReturn(inventory);
		pathfinderConfig.refresh();

		Map<String, Integer> spells = new HashMap<>();
		int portSarim = mooring("Port Sarim").landTile(), catherby = mooring("Catherby").landTile();
		Integer leg = null;
		for (Transport transport : sailing(BankVisitState.CARRIED))
		{
			if (transport.getOrigin() != portSarim || !transport.getDisplayInfo().contains("Summon")) continue;
			if (leg == null) leg = transport.getDestination();
			if (transport.getDestination() == leg)
				spells.put(transport.getDisplayInfo().replaceAll(" to [^,]*$", " to X"), transport.getDuration());
		}
		for (Transport transport : pathfinderConfig.getTransportAvailability(BankVisitState.CARRIED).getUsableTeleports())
		{
			if (transport.getDisplayInfo() == null || !transport.getDisplayInfo().endsWith("Teleport to Boat")) continue;
			assertEquals(catherby, transport.getDestination());
			spells.put(transport.getDisplayInfo(), transport.getDuration());
		}
		return spells;
	}

	@Test
	public void eachBoatsTeleportFocusIsRead()
	{
		recoverableSkiff(0);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_TELEPORT_FOCUS)).thenReturn(2);
		pathfinderConfig.refresh();
		assertEquals(2, pathfinderConfig.prepareSailingCapability().fleet().boats().get(0).teleportFocus());
	}

	@Test
	public void aRecoveryCoveredByCarriedCoinsNeedsNoBankRouting()
	{
		recoverableSkiff(5000);
		config.set("boatRecoveryThreshold", 4125);
		pathfinderConfig.refresh();
		assertTrue(canBoardAt("Port Roberts"));
		assertFalse(pathfinderConfig.prepareAStarRoutingAccount(false, WorldPointUtil.UNDEFINED).bankPathEnabled());
	}

	@Test
	public void bankedCoinsPayOnlyForARecovery()
	{
		// With the bank path on and banked items not used for teleports, a transport that costs coins still needs them
		// carried: only a shipwright takes them from the bank
		config.set("includeBankPath", true);
		ItemContainer bank = mock(ItemContainer.class);
		when(bank.getItems()).thenReturn(new Item[]{new Item(ItemID.COINS, 1000000)});
		ItemStateService items = ItemStateTestServices.forTesting();
		items.onContainerChanged(InventoryID.BANK, bank);
		pathfinderConfig.setItemStateService(items);
		pathfinderConfig.refresh();
		Transport paid = new Transport.TransportBuilder().origin(1).destination(2).type(TransportType.CHARTER_SHIP)
			.duration(1).build().withItemRequirements(new shortestpath.requirement.model.TransportItems(List.of(
				new shortestpath.requirement.model.ItemRequirement(new int[]{ItemID.COINS}, null, null, 100))));
		assertFalse(pathfinderConfig.getEligibility().usable(paid, BankVisitState.BANKED));
	}

	@Test
	public void noBoatToRecoverNoBankRouting()
	{
		pathfinderConfig.refresh();
		assertFalse(pathfinderConfig.prepareAStarRoutingAccount(false, WorldPointUtil.UNDEFINED).bankPathEnabled());
	}

	private boolean canBoardAt(String name)
	{
		PreparedSailingCapability capability = pathfinderConfig.prepareSailingCapability();
		return capability.fleet().boats().stream().anyMatch(boat -> mooring(name).fits(boat.vessel())
			&& boat.boardingCost(mooring(name)) != SailingFleet.UNAVAILABLE);
	}

	private void recoverableSkiff(int coins)
	{
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_OWNED)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_TYPE)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_PORT)).thenReturn(CATHERBY);
		when(client.getDBTableField(DBTableID.SailingBoat.Row.SAILING_BOAT_SKIFF,
			DBTableID.SailingBoat.COL_RETRIEVAL_COST, 0)).thenReturn(new Object[]{3750});
		when(client.getDBTableField(DBTableID.SailingBoat.Row.SAILING_BOAT_SKIFF,
			DBTableID.SailingBoat.COL_HULL_OPTION, 0)).thenReturn(new Object[]{100});
		when(client.getDBTableField(100, DBTableID.SailingBoatHull.COL_FACILITY_STATS, 0))
			.thenReturn(new Object[]{101});
		when(client.getDBTableField(101, DBTableID.SailingBoatFacilityStats.COL_BOAT_ADDITIONAL_RECOVERY_COST_PERCENTAGE, 0))
			.thenReturn(new Object[]{10});
		pathfinderConfig.setSailingService(SailingTestServices.forTesting(client));
		coins(coins);
	}

	private void coins(int amount)
	{
		ItemContainer inventory = mock(ItemContainer.class);
		when(inventory.getItems()).thenReturn(new Item[]{new Item(ItemID.COINS, amount)});
		when(client.getItemContainer(InventoryID.INV)).thenReturn(inventory);
	}

	// The account's sailing transports and fairy rings
	private Set<Transport> rebuilt()
	{
		Set<Transport> found = new HashSet<>();
		PrimitiveIntHashMap<Transport[]> packed = pathfinderConfig.getTransportAvailability(BankVisitState.CARRIED).getTransportsPacked();
		for (int origin : packed.keys())
			for (Transport transport : packed.get(origin))
				if (transport.getType() == TransportType.SAILING || transport.getType() == TransportType.FAIRY_RING) found.add(transport);
		return found;
	}

	// The account's sailing transports in bank layer banked
	private List<Transport> sailing(BankVisitState banked)
	{
		List<Transport> found = new ArrayList<>();
		PrimitiveIntHashMap<Transport[]> packed = pathfinderConfig.getTransportAvailability(banked).getTransportsPacked();
		for (int origin : SailingMoorings.landTiles())
			for (Transport transport : packed.getOrDefault(origin, new Transport[0]))
				if (transport.getType() == shortestpath.transport.TransportType.SAILING) found.add(transport);
		return found;
	}

	// The moorings the account boards a boat at, in bank layer banked
	private List<String> boardedAt(BankVisitState banked)
	{
		List<String> names = new ArrayList<>();
		for (Transport transport : sailing(banked)) names.add(SailingMoorings.atLand(transport.getOrigin()).name());
		return names;
	}

	// Sailing's durations in bank layer banked, by origin and destination
	private Map<Long, Integer> bounds(BankVisitState banked)
	{
		Map<Long, Integer> found = new HashMap<>();
		for (Transport transport : sailing(banked))
			found.merge(((long) transport.getOrigin() << 32) | (transport.getDestination() & 0xFFFFFFFFL), transport.getDuration(), Math::min);
		return found;
	}

	private static SailingMooring mooring(String name)
	{
		return SailingMoorings.all().stream().filter(m -> m.name().equals(name)).findFirst().orElseThrow();
	}
}
