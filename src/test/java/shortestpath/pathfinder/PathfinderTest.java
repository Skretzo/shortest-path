package shortestpath.pathfinder;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.WorldType;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.events.ConfigChanged;
import org.junit.Assert;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.Mock;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.MockitoJUnitRunner;
import shortestpath.ItemVariations;
import shortestpath.poh.JewelleryBoxTier;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.ShortestPathConfig;
import shortestpath.TestShortestPathConfig;
import shortestpath.items.ItemStateService;
import shortestpath.items.ItemStateTestServices;
import shortestpath.poh.PohService;
import shortestpath.requirement.PlayerStateSource;
import shortestpath.requirement.TeleportationItemPolicy;
import shortestpath.settings.RespawnPoint;
import shortestpath.settings.TeleportItemFilter;
import shortestpath.settings.TeleportationItem;
import shortestpath.settings.ConfigChange;
import shortestpath.settings.Effect;
import shortestpath.settings.Settings;
import shortestpath.settings.TestSettings;
import shortestpath.WorldPointUtil;
import shortestpath.requirement.TransportEligibility;
import shortestpath.spirittree.SpiritTreeTestServices;
import shortestpath.transport.ItemRows;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;
import shortestpath.poh.PohMountedItem;
import shortestpath.poh.PohNexusPortal;
import shortestpath.requirement.model.TransportItems;

@SuppressWarnings("SameParameterValue")
@RunWith(MockitoJUnitRunner.class)
public class PathfinderTest
{
	private static final Map<Integer, Set<Transport>> transports = TestWorldData.rawTransports();
	@Mock
	Client client;
	@Mock
	ItemContainer inventory;
	@Mock
	ItemContainer equipment;
	@Mock
	ItemContainer bank;
	private TestShortestPathConfig config = new TestShortestPathConfig();
	private PathfinderConfig pathfinderConfig;
	private final ItemStateService itemState = ItemStateTestServices.forTesting();

	@Before
	public void before()
	{
		// Mock-parity baseline: transports are opt-in unless a test sets them.
		config.disableTransportToggles();
		config.set("calculationCutoff", 30);
		config.set("currencyThreshold", 10000000);
		config.set("collisionAwareBlockedTargets", true);
		when(client.getDBTableRows(DBTableID.Quest.ID)).thenReturn(List.of());
		when(client.getClientThread()).thenReturn(Thread.currentThread());
	}

	@Test
	public void eliteDiaryReplacesTradingStickPaymentAtBothDoors()
	{
		setupInventory();
		setupConfigWithBank(new Item(6306, 100));
		config.set("unreachableTargetDistanceThreshold", 0);
		for (int diary : new int[]{0, 1})
		{
			when(client.getVarbitValue(VarbitID.KARAMJA_DIARY_ELITE_COMPLETE)).thenReturn(diary);
			for (int threshold : new int[]{0, 100})
			{
				config.set("currencyThreshold", threshold);
				for (int sticks : new int[]{0, 99, 100})
				{
					setupInventory(new Item(6306, sticks));
					pathfinderConfig.refresh();
					for (int y : new int[]{3083, 3084})
					{
						int outside = WorldPointUtil.packWorldPoint(2816, y, 0);
						int inside = WorldPointUtil.packWorldPoint(2817, y, 0);
						assertEquals(diary == 1 || sticks == 100 && threshold == 100,
							hasTransportTo(pathfinderConfig.getTransportsPacked(BankVisitState.CARRIED), outside, inside));
						assertTrue(hasTransportTo(pathfinderConfig.getTransportsPacked(BankVisitState.CARRIED), inside, outside));
						if (diary == 1)
						{
							Transport entry = Arrays.stream(pathfinderConfig.getTransportsPacked(BankVisitState.CARRIED).get(outside))
								.filter(t -> t.getDestination() == inside).findFirst().orElseThrow();
							TransportEligibility eligibility = new TransportEligibility(Map.of(), Map.of(), Map.of(), -1,
								Map.of(), false, TeleportationItemPolicy.NONE, Integer.MAX_VALUE, pathfinderConfig.getUnlocks(), true, Set.of());
							assertTrue(eligibility.satisfiedByPlayer(entry));
							Pathfinder route = runPathfinder(outside, inside);
							assertTrue(route.getResult().isReached());
							assertFalse(route.getPath().stream().anyMatch(s -> s.getBankVisitState() == BankVisitState.BANKED));
						}
					}
				}
			}
		}
	}

	@Test
	public void guildBankOpensWithEitherSkillOrDiary()
	{
		// bank.tsv lists the Crafting Guild bank chest on two rows: 99 Crafting, or the hard Falador diary
		int craftingGuildBank = WorldPointUtil.packWorldPoint(2935, 3280, 0);
		setupInventory();
		setupEquipment();
		for (int crafting : new int[]{1, 99})
		{
			for (int diary : new int[]{0, 1})
			{
				setupConfig(QuestState.FINISHED, 1, TeleportationItem.NONE,
					Map.of(VarbitID.FALADOR_DIARY_HARD_COMPLETE, diary));
				when(client.getBoostedSkillLevel(Skill.CRAFTING)).thenReturn(crafting);
				pathfinderConfig.refresh();
				assertEquals("crafting " + crafting + ", diary " + diary,
					crafting == 99 || diary == 1, pathfinderConfig.bankAccessible(craftingGuildBank));
			}
		}
	}

	@Test
	public void testAgilityShortcuts()
	{
		config.set("useAgilityShortcuts", true);
		setupInventory(
			new Item(ItemID.ROPE, 1),
			new Item(ItemID.DEATH_CLIMBINGBOOTS, 1));
		testTransportLength(2, TransportType.AGILITY_SHORTCUT);
	}

	@Test
	public void testGrappleShortcuts()
	{
		config.set("useGrappleShortcuts", true);
		setupInventory(
			new Item(ItemID.XBOWS_CROSSBOW_ADAMANTITE, 1),
			new Item(ItemID.XBOWS_GRAPPLE_TIP_BOLT_MITHRIL_ROPE, 1));
		testTransportLength(2, TransportType.GRAPPLE_SHORTCUT);
	}

	@Test
	public void testGrappleBranchDoesNotLeakBankedMithGrapple()
	{
		// The crossbow is already on hand, but the mith grapple is only in the bank.
		// This should expose any branch leakage where one explored bank path makes the
		// grapple shortcut appear usable on a different branch that never banked.
		config.set("useGrappleShortcuts", true);
		config.set("useAgilityShortcuts", true);
		setupInventory(new Item(ItemID.XBOWS_CROSSBOW_ADAMANTITE, 1));
		setupEquipment();
		setupConfigWithBank(new Item(ItemID.XBOWS_GRAPPLE_TIP_BOLT_MITHRIL_ROPE, 1));
		// Keep every skill below the barehanded wall-climb requirement (52
		// Agility) so the only way over the wall is still the grapple and the
		// scenario continues to exercise the banked-grapple branch.
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(40);
		pathfinderConfig.refresh();

		assertScenarioPathLength(
			"Banked mith grapple should not leak to non-bank grapple branch",
			66,
			WorldPointUtil.packWorldPoint(3025, 3365, 0),
			WorldPointUtil.packWorldPoint(3026, 3393, 0));
	}

	@Test
	public void testBoats()
	{
		config.set("useBoats", true);
		setupInventory(
			new Item(ItemID.COINS, 10000),
			new Item(ItemID.ECTOTOKEN, 25));
		testTransportLength(2, TransportType.BOAT);
	}

	@Test
	public void testMeiyerditchBoatCanBeBoardedFromRock()
	{
		config.set("useBoats", true);
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, Map.of(7255, 88));
		int rock = WorldPointUtil.packWorldPoint(3605, 3163, 1);
		for (int destination : new int[]{
			WorldPointUtil.packWorldPoint(3684, 3176, 0),
			WorldPointUtil.packWorldPoint(3525, 3170, 0),
			WorldPointUtil.packWorldPoint(3663, 3277, 0)})
		{
			Pathfinder route = runPathfinder(rock, destination);
			assertTrue("Boat destination should be reached from the rock", route.getResult().isReached());
			assertTrue("Board the boat from the rock to the requested destination", route.getPath().stream()
				.map(PathStep::getTransport)
				.anyMatch(t -> t != null && t.getType() == TransportType.BOAT
					&& t.getOrigin() == rock && t.getDestination() == destination));
		}
	}

	@Test
	public void testCanoes()
	{
		config.set("useCanoes", true);
		setupInventory(new Item(ItemID.BRONZE_AXE, 1));
		testTransportLength(2, TransportType.CANOE);
	}

	@Test
	public void testCanoesWithStoredAxeUnlock()
	{
		// An axe stored at a canoe station relieves the carried-axe requirement.
		config.set("useCanoes", true);
		config.set("unlockCanoeAxe", true);
		setupInventory();
		testTransportLength(2, TransportType.CANOE);
	}

	@Test
	public void testCanoesNotUsedWithoutAxeOrDeclaredUnlock()
	{
		config.set("useCanoes", true);
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		for (Transport transport : activeTransportList())
		{
			assertNotEquals("No canoe may be usable without an axe or the declared stored axe",
				TransportType.CANOE, transport.getType());
		}
	}

	@Test
	public void testDragontoothBoatWithDeclaredFreePassage()
	{
		// The permanent free passage relieves the ecto-token toll on the
		// Port Phasmatys -> Dragontooth Island boat.
		config.set("useBoats", true);
		config.set("unlockDragontoothPassage", true);
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		assertTrue("Dragontooth boat should be usable with the declared free passage",
			hasTransportTo(pathfinderConfig.getTransports(),
				WorldPointUtil.packWorldPoint(3703, 3487, 0),
				WorldPointUtil.packWorldPoint(3792, 3560, 0)));
	}

	@Test
	public void testDragontoothBoatNotUsedWithoutTokensOrDeclaredUnlock()
	{
		config.set("useBoats", true);
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		assertFalse("Dragontooth boat must stay gated without ecto-tokens or the declared unlock",
			hasTransportTo(pathfinderConfig.getTransports(),
				WorldPointUtil.packWorldPoint(3703, 3487, 0),
				WorldPointUtil.packWorldPoint(3792, 3560, 0)));
	}

	@Test
	public void testDragontoothBoatStillUsableWithEctoTokens()
	{
		// The item branch still covers the crossing: the unlock relief is additive, not exclusive.
		config.set("useBoats", true);
		setupInventory(new Item(ItemID.ECTOTOKEN, 25));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		assertTrue("Dragontooth boat should still be usable with 25 ecto-tokens",
			hasTransportTo(pathfinderConfig.getTransports(),
				WorldPointUtil.packWorldPoint(3703, 3487, 0),
				WorldPointUtil.packWorldPoint(3792, 3560, 0)));
	}

	@Test
	public void testMorUlRekDoorsFollowTheAccessVarbitWithNoCape()
	{
		// 0 = no access, 1 = a fire cape was shown, 2 = a fire cape was sacrificed for the Inferno.
		setupInventory();
		for (int access : new int[]{0, 1, 2})
		{
			setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE,
				Map.of(VarbitID.INFERNO_SACRIFICED_FIRECAPE, access));
			assertMorUlRekDoorAvailability(access > 0);
		}
	}

	@Test
	public void testMorUlRekDoorsWithCapeForFirstEntry()
	{
		setupInventory(new Item(6570, 1));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE,
			Map.of(VarbitID.INFERNO_SACRIFICED_FIRECAPE, 0));
		assertMorUlRekDoorAvailability(true);
	}

	@Test
	public void abyssRiftExitsToKourendFollowTheAltarVarbits()
	{
		// 0 = locked, 1 = runes crafted at the Kourend altar, 2 = dark essence used on the rift.
		int soulRift = WorldPointUtil.packWorldPoint(3050, 4829, 0);
		int bloodRift = WorldPointUtil.packWorldPoint(3027, 4834, 0);
		int soulAltar = WorldPointUtil.packWorldPoint(1816, 3856, 0);
		int bloodAltarKourend = WorldPointUtil.packWorldPoint(1719, 3829, 0);
		int bloodAltarTrue = WorldPointUtil.packWorldPoint(3229, 4834, 0);
		for (int state : new int[]{0, 1, 2})
		{
			setupInventory();
			setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, Map.of(
				VarbitID.ZEAH_SOUL_ALTAR_UNLOCKED, state, VarbitID.ZEAH_BLOOD_ALTAR_UNLOCKED, state));
			PrimitiveIntHashMap<Transport[]> carried = pathfinderConfig.getTransportsPacked(BankVisitState.CARRIED);
			assertEquals("soul rift at " + state, state == 2, hasTransportTo(carried, soulRift, soulAltar));
			assertEquals("Kourend blood altar at " + state, state == 2, hasTransportTo(carried, bloodRift, bloodAltarKourend));
			assertTrue("true blood altar at " + state, hasTransportTo(carried, bloodRift, bloodAltarTrue));
		}
	}

	@Test
	public void abyssRiftSidesUnlockIndependently()
	{
		int soulRift = WorldPointUtil.packWorldPoint(3050, 4829, 0);
		int bloodRift = WorldPointUtil.packWorldPoint(3027, 4834, 0);
		int soulAltar = WorldPointUtil.packWorldPoint(1816, 3856, 0);
		int bloodAltarKourend = WorldPointUtil.packWorldPoint(1719, 3829, 0);
		int bloodAltarTrue = WorldPointUtil.packWorldPoint(3229, 4834, 0);
		for (int[] states : new int[][]{{2, 0}, {0, 2}})
		{
			setupInventory();
			setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, Map.of(
				VarbitID.ZEAH_SOUL_ALTAR_UNLOCKED, states[0], VarbitID.ZEAH_BLOOD_ALTAR_UNLOCKED, states[1]));
			PrimitiveIntHashMap<Transport[]> carried = pathfinderConfig.getTransportsPacked(BankVisitState.CARRIED);
			assertEquals("soul rift with soul " + states[0], states[0] == 2, hasTransportTo(carried, soulRift, soulAltar));
			assertEquals("Kourend blood altar with blood " + states[1], states[1] == 2,
				hasTransportTo(carried, bloodRift, bloodAltarKourend));
			assertTrue("true blood altar", hasTransportTo(carried, bloodRift, bloodAltarTrue));
		}
	}

	private void assertMorUlRekDoorAvailability(boolean entryAllowed)
	{
		int entries = 0;
		int exits = 0;
		for (Set<Transport> set : transports.values())
		{
			for (Transport transport : set)
			{
				if (!"Pass Hot vent door 30266".equals(transport.getObjectInfo()))
				{
					continue;
				}
				boolean entry = transport.getItemRequirements() != null || !transport.getVarRequirements().isEmpty();
				if (entry)
				{
					entries++;
				}
				else
				{
					exits++;
				}
				assertEquals("Mor Ul Rek door at " + transport.getOrigin(), entry ? entryAllowed : true,
					hasTransportTo(pathfinderConfig.getTransportsPacked(BankVisitState.CARRIED),
						transport.getOrigin(), transport.getDestination()));
			}
		}
		// Each door has a carried-cape entry and a varbit entry, and a free exit.
		assertEquals(10, entries);
		assertEquals(5, exits);
	}

	@Test
	public void unlockOptionKeysInvalidateTheRoute()
	{
		// An unlock* config key must retrigger pathfinding like other transport options.
		Settings settings = TestSettings.wrap(config);
		for (String key : new String[]{"unlockCanoeAxe", "unlockXericsHonour", "unlockDragontoothPassage"})
		{
			ConfigChanged event = new ConfigChanged();
			event.setGroup("shortestpath");
			event.setKey(key);
			ConfigChange change = settings.onConfigChanged(event);
			assertNotNull(key + " is in-group and must produce a fact", change);
			assertTrue(key + " must invalidate a running route",
				change.getEffects().contains(Effect.ROUTE_INVALIDATING));
		}

		// A look-alike key outside the table never invalidates.
		ConfigChanged event = new ConfigChanged();
		event.setGroup("shortestpath");
		event.setKey("myUnlockCanoeAxe");
		ConfigChange change = settings.onConfigChanged(event);
		assertNotNull(change);
		assertTrue("unknown keys carry no effects", change.getEffects().isEmpty());
	}

	@Test
	public void slepeRequiresTheTabletUnlockUnlessEverythingCounts()
	{
		for (TeleportationItem mode : TeleportationItem.values())
		{
			for (int unlocked : new int[]{0, 1})
			{
				setupInventory(new Item(22400, 1));
				setupConfig(QuestState.FINISHED, 99, mode,
					Map.of(VarbitID.SLEPE_TELEPORT_UNLOCKED, unlocked));
				assertEquals("Slepe under " + mode + " with unlock " + unlocked,
					mode != TeleportationItem.NONE && (unlocked == 1
						|| mode == TeleportationItem.ALL || mode == TeleportationItem.ALL_NON_CONSUMABLE),
					hasUsableTeleport("Drakan's medallion: Slepe"));
				assertEquals("Ver Sinhaza remains independent of the Slepe unlock under " + mode,
					mode != TeleportationItem.NONE,
					hasUsableTeleport("Drakan's medallion: Ver Sinhaza"));
			}
		}
	}

	private static final String GHOMMALS_TROLLHEIM = "Ghommal's hilt: Trollheim";
	private static final String GHOMMALS_MOR_UL_REK = "Ghommal's hilt: Mor Ul Rek";

	private boolean hiltTeleportUsable(int itemId, int trollheimUses, int morUlRekUses, String destination)
	{
		return hiltTeleportUsable(itemId, trollheimUses, morUlRekUses, 1, destination);
	}

	// innerCityAccess is varbit 5646: 0 no access, 1 fire cape shown, 2 fire cape sacrificed for the Inferno.
	private boolean hiltTeleportUsable(int itemId, int trollheimUses, int morUlRekUses, int innerCityAccess,
		String destination)
	{
		setupInventory(new Item(itemId, 1));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY, Map.of(
			VarbitID.CA_TELEPORT_COUNT_TROLLHEIM, trollheimUses,
			VarbitID.CA_TELEPORT_COUNT_MORULREK, morUlRekUses,
			VarbitID.INFERNO_SACRIFICED_FIRECAPE, innerCityAccess));
		// Match the landing tile as well, so every tier row of both destinations is pinned to it.
		int landing = GHOMMALS_TROLLHEIM.equals(destination)
			? WorldPointUtil.packWorldPoint(2899, 3710, 0)
			: WorldPointUtil.packWorldPoint(2554, 5130, 0);
		return hasUsableTeleport(destination, landing);
	}

	@Test
	public void ghommalsHiltMorUlRekIsRefusedToTheLowTierHilts()
	{
		// Hilts 1 to 3 only reach Trollheim, even with inner-city access.
		for (int hilt : new int[]{ItemID.CA_OFFHAND_EASY, ItemID.CA_OFFHAND_MEDIUM, ItemID.CA_OFFHAND_HARD})
		{
			for (int access : new int[]{1, 2})
			{
				String context = "item " + hilt + " with access " + access;
				assertTrue(context, hiltTeleportUsable(hilt, 0, 0, access, GHOMMALS_TROLLHEIM));
				// The inventory and access varbit are still set from the call above; match on the name alone.
				assertFalse(context, hasUsableTeleport(GHOMMALS_MOR_UL_REK));
			}
		}
	}

	@Test
	public void ghommalsHiltTrollheimStopsAtTheDailyLimitOfLowTiers()
	{
		assertTrue(hiltTeleportUsable(ItemID.CA_OFFHAND_EASY, 2, 0, GHOMMALS_TROLLHEIM));
		assertFalse(hiltTeleportUsable(ItemID.CA_OFFHAND_EASY, 3, 0, GHOMMALS_TROLLHEIM));
		assertTrue(hiltTeleportUsable(ItemID.CA_OFFHAND_MEDIUM, 4, 0, GHOMMALS_TROLLHEIM));
		assertFalse(hiltTeleportUsable(ItemID.CA_OFFHAND_MEDIUM, 5, 0, GHOMMALS_TROLLHEIM));
	}

	@Test
	public void ghommalsHiltTrollheimIsUnlimitedFromTheThirdTier()
	{
		for (int hilt : new int[]{ItemID.CA_OFFHAND_HARD, ItemID.CA_OFFHAND_ELITE, ItemID.CA_OFFHAND_MASTER,
			ItemID.CA_OFFHAND_GRANDMASTER, ItemID.INFERNAL_DEFENDER_GHOMMAL_5, ItemID.INFERNAL_DEFENDER_GHOMMAL_5_TROUVER,
			ItemID.INFERNAL_DEFENDER_GHOMMAL_6, ItemID.INFERNAL_DEFENDER_GHOMMAL_6_TROUVER})
		{
			assertTrue("item " + hilt, hiltTeleportUsable(hilt, 5, 0, GHOMMALS_TROLLHEIM));
		}
	}

	@Test
	public void ghommalsHiltBeatsTheTrollheimTabletToTheGodWarsHole()
	{
		setupInventory(new Item(ItemID.CA_OFFHAND_HARD, 1), new Item(ItemID.NZONE_TELETAB_TROLLHEIM, 1));
		config.set("useTeleportationTablets", true);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY, Map.of());

		Pathfinder route = runScenario(
			WorldPointUtil.packWorldPoint(3222, 3218, 0),
			WorldPointUtil.packWorldPoint(2916, 3746, 0));

		assertTrue(route.getResult() != null && route.getResult().isReached());
		assertTrue(usedTransportWithDisplayInfo(route, TransportType.TELEPORTATION_ITEM, GHOMMALS_TROLLHEIM));
		assertFalse(usedTransportWithDisplayInfo(route, TransportType.TELEPORTATION_TABLET, "Trollheim tablet"));
	}

	@Test
	public void ghommalsHiltMorUlRekStopsAtTheDailyLimitOfLowTiers()
	{
		for (int access : new int[]{1, 2})
		{
			assertTrue("access " + access, hiltTeleportUsable(ItemID.CA_OFFHAND_ELITE, 0, 2, access, GHOMMALS_MOR_UL_REK));
			assertFalse("access " + access, hiltTeleportUsable(ItemID.CA_OFFHAND_ELITE, 0, 3, access, GHOMMALS_MOR_UL_REK));
			for (int hilt : new int[]{ItemID.CA_OFFHAND_MASTER, ItemID.INFERNAL_DEFENDER_GHOMMAL_5,
				ItemID.INFERNAL_DEFENDER_GHOMMAL_5_TROUVER})
			{
				String context = "item " + hilt + " with access " + access;
				assertTrue(context, hiltTeleportUsable(hilt, 0, 4, access, GHOMMALS_MOR_UL_REK));
				assertFalse(context, hiltTeleportUsable(hilt, 0, 5, access, GHOMMALS_MOR_UL_REK));
			}
		}
	}

	@Test
	public void ghommalsHiltMorUlRekIsUnlimitedAtTheSixthTier()
	{
		for (int hilt : new int[]{ItemID.CA_OFFHAND_GRANDMASTER, ItemID.INFERNAL_DEFENDER_GHOMMAL_6,
			ItemID.INFERNAL_DEFENDER_GHOMMAL_6_TROUVER})
		{
			for (int access : new int[]{1, 2})
			{
				assertTrue("item " + hilt + " with access " + access,
					hiltTeleportUsable(hilt, 0, 5, access, GHOMMALS_MOR_UL_REK));
			}
		}
	}

	@Test
	public void ghommalsHiltMorUlRekNeedsInnerCityAccess()
	{
		// One id per Mor Ul Rek row, so every row's access term is evaluated.
		for (int hilt : new int[]{ItemID.CA_OFFHAND_ELITE, ItemID.CA_OFFHAND_MASTER,
			ItemID.INFERNAL_DEFENDER_GHOMMAL_5, ItemID.CA_OFFHAND_GRANDMASTER})
		{
			for (int access : new int[]{0, 1, 2})
			{
				String context = "item " + hilt + " with access " + access;
				assertEquals(context, access > 0, hiltTeleportUsable(hilt, 0, 0, access, GHOMMALS_MOR_UL_REK));
				assertTrue(context, hiltTeleportUsable(hilt, 0, 0, access, GHOMMALS_TROLLHEIM));
			}
		}
	}

	@Test
	public void ghommalsHiltKeepsTheInnerCityAccessGateInTheModesThatSkipItems()
	{
		for (TeleportationItem mode : new TeleportationItem[]{TeleportationItem.ALL, TeleportationItem.UNLOCKED})
		{
			for (int uses : new int[]{0, 9})
			{
				for (int access : new int[]{0, 1, 2})
				{
					String context = mode + " with " + uses + " uses and access " + access;
					setupInventory();
					setupConfig(QuestState.FINISHED, 99, mode, Map.of(
						VarbitID.CA_TELEPORT_COUNT_TROLLHEIM, uses,
						VarbitID.CA_TELEPORT_COUNT_MORULREK, uses,
						VarbitID.INFERNO_SACRIFICED_FIRECAPE, access));
					assertTrue("Trollheim under " + context, hasUsableTeleport(GHOMMALS_TROLLHEIM));
					assertEquals("Mor Ul Rek under " + context, mode == TeleportationItem.ALL || access > 0,
						hasUsableTeleport(GHOMMALS_MOR_UL_REK));
				}
			}
		}
	}

	private static final String XERICS_HONOUR = "Xeric's talisman: 5. Xeric's Honour";
	private static final String XERICS_LOOKOUT = "Xeric's talisman: 1. Xeric's Lookout";

	@Test
	public void xericsHonourIsGatedBehindTheDeclaredUnlockInEveryItemMode()
	{
		// The ancient-tablet unlock is a gate, not an item: modes that skip item
		// evaluation entirely (ALL/UNLOCKED early-return before hasRequiredItems)
		// must still refuse the Honour destination while it is undeclared. The
		// ungated sibling destinations stay usable as the control.
		for (TeleportationItem mode : new TeleportationItem[]{
			TeleportationItem.INVENTORY,
			TeleportationItem.INVENTORY_AND_BANK,
			TeleportationItem.UNLOCKED,
			TeleportationItem.ALL})
		{
			setupInventory(new Item(ItemID.XERIC_TALISMAN, 1));
			setupConfig(QuestState.FINISHED, 99, mode);
			assertFalse("Honour offered under " + mode + " without the declared unlock",
				hasUsableTeleport(XERICS_HONOUR));
			assertTrue("ungated Xeric's destination missing under " + mode,
				hasUsableTeleport(XERICS_LOOKOUT));
		}
	}

	@Test
	public void xericsHonourIsUsableWhenTheUnlockIsDeclared()
	{
		config.set("unlockXericsHonour", true);
		setupInventory(new Item(ItemID.XERIC_TALISMAN, 1));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);
		assertTrue(hasUsableTeleport(XERICS_HONOUR));
	}

	@Test
	public void xericsHonourStillNeedsTheTalismanWhenUnlocked()
	{
		// The unlock opens the destination; it does not conjure the talisman.
		config.set("unlockXericsHonour", true);
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);
		assertFalse(hasUsableTeleport(XERICS_HONOUR));
	}

	@Test
	public void xericsHonourUnderAllModeNeedsOnlyTheDeclaredUnlock()
	{
		// ALL presumes every item including the talisman, so the declared unlock
		// is the only remaining gate.
		config.set("unlockXericsHonour", true);
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.ALL);
		assertTrue(hasUsableTeleport(XERICS_HONOUR));
	}

	@Test
	public void pohHonourXericsTalismanIsGatedByTheDeclaredUnlock()
	{
		// The POH Honour mounted-talisman row has no Items column to carry the
		// unlock term, so the gate is checked in code — regardless of the
		// jewellery-box tier, which only covers actual jewellery boxes.
		config.set("usePoh", true);
		config.set("pohNexusPortals", Set.of());
		config.set("pohJewelleryBoxTier", JewelleryBoxTier.NONE);
		config.set("pohMountedItems", Set.of(PohMountedItem.XERICS_TALISMAN));
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		assertFalse("POH Honour box offered without the declared unlock",
			hasActiveTeleportationBox("Honour"));
		assertTrue("ungated POH Xeric's destinations stay usable",
			hasActiveTeleportationBox("Lookout"));

		config.set("unlockXericsHonour", true);
		pathfinderConfig.refresh();
		assertTrue("POH Honour box usable once the unlock is declared",
			hasActiveTeleportationBox("Honour"));
		assertTrue("ungated POH Xeric's destinations stay usable",
			hasActiveTeleportationBox("Lookout"));
	}

	private boolean hasActiveTeleportationBox(String displayInfo)
	{
		for (Transport t : activeTransportList())
		{
			if (t.getType() == TransportType.TELEPORTATION_BOX && t.hasDisplayInfo(displayInfo))
			{
				return true;
			}
		}
		return false;
	}

	@Test
	public void testCharterShips()
	{
		config.set("useCharterShips", true);
		setupInventory(new Item(ItemID.COINS, 100000));
		testTransportLength(2, TransportType.CHARTER_SHIP);
	}

	@Test
	public void testCabinFeverHalvesCharterFares()
	{
		// Cabin Fever halves charter fares (https://oldschool.runescape.wiki/w/Charter_ship).
		// With 2,500 coins, Civitas illa Fortis -> Port Tyras is a direct 1,600 coin fare,
		// not a detour via Mos Le'Harmless.
		Pathfinder pathfinder = runCivitasToPortTyrasCharter(2500, QuestState.FINISHED);

		assertTrue("expected path to reach Port Tyras",
			pathfinder.getResult() != null && pathfinder.getResult().isReached());
		assertTrue("expected the direct half-price charter to Port Tyras",
			usedTransportWithDisplayInfo(pathfinder, TransportType.CHARTER_SHIP, "8: Port Tyras"));
		assertFalse("expected the direct half-price charter, not a detour via Mos Le'Harmless",
			usedTransportWithDisplayInfo(pathfinder, TransportType.CHARTER_SHIP, "Mos Le'Harmless"));
	}

	@Test
	public void testCharterFaresAreNotHalvedBeforeCabinFever()
	{
		// Without Cabin Fever the Civitas illa Fortis -> Port Tyras fare is the full 3,200 coins,
		// which 2,500 coins cannot pay.
		Pathfinder pathfinder = runCivitasToPortTyrasCharter(2500, QuestState.NOT_STARTED);

		assertFalse("expected no half-price charter to Port Tyras before Cabin Fever",
			usedTransportWithDisplayInfo(pathfinder, TransportType.CHARTER_SHIP, "8: Port Tyras"));
	}

	@Test
	public void testCharterPaysFullFareBeforeCabinFever()
	{
		// Without Cabin Fever the direct charter is still available for the full 3,200 coins.
		Pathfinder pathfinder = runCivitasToPortTyrasCharter(3200, QuestState.NOT_STARTED);

		assertTrue("expected path to reach Port Tyras",
			pathfinder.getResult() != null && pathfinder.getResult().isReached());
		assertTrue("expected the direct full-price charter to Port Tyras",
			usedTransportWithDisplayInfo(pathfinder, TransportType.CHARTER_SHIP, "8: Port Tyras"));
	}

	private Pathfinder runCivitasToPortTyrasCharter(int coins, QuestState cabinFeverState)
	{
		config.set("useCharterShips", true);
		setupInventory(new Item(ItemID.COINS, coins));
		setupEquipment();
		pathfinderConfig = new CabinFeverPathfinderConfig(client, config, cabinFeverState);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(99);
		config.set("useTeleportationItems", TeleportationItem.NONE);
		pathfinderConfig.refresh();

		return runPathfinder(
			WorldPointUtil.packWorldPoint(1743, 3136, 0),
			WorldPointUtil.packWorldPoint(2142, 3122, 0));
	}

	@Test
	public void testCatherbyCharterReusedAfterBankVisitWithBankedCoins()
	{
		// Start on the Catherby charter tile with no coins on hand. The route must bank,
		// then come back and reuse that same charter origin tile once coins are available.
		int catherbyCharter = WorldPointUtil.packWorldPoint(2792, 3414, 0);
		int musaPointCharter = WorldPointUtil.packWorldPoint(2954, 3158, 0);

		config.set("useCharterShips", true);
		setupInventory();
		setupEquipment();
		setupConfigWithBank(new Item(ItemID.COINS, 10000));

		assertScenarioPathLength(
			"Catherby charter tile reuse -> bank -> Musa Point with banked coins",
			78, // Fill in the precise length after running locally.
			catherbyCharter,
			musaPointCharter);
	}

	@Test
	public void testCatherbyBankBranchDoesNotLeakCoinsToCharterBranch()
	{
		// Start near Catherby bank rather than on the dock itself. One search branch can touch
		// the bank, while another heads straight to the charter ship. Banked coins must not leak
		// from the bank branch into the non-bank charter branch.
		config.set("useCharterShips", true);
		setupInventory();
		setupEquipment();
		setupConfigWithBank(new Item(ItemID.COINS, 10000));

		assertScenarioPathLength(
			"Catherby bank branch should not leak coins to charter branch",
			46, // Fill in the precise length after running locally.
			WorldPointUtil.packWorldPoint(2807, 3435, 0),
			WorldPointUtil.packWorldPoint(2954, 3158, 0));
	}

	@Test
	public void testInventoryAndBankModeImpliesBankPath()
	{
		// A banked camulet with the INVENTORY_AND_BANK item mode.
		// Bank contents only become usable in the bankVisited path state, so the
		// items mode must imply bank-path traversal: the route visits a bank, then
		// uses the banked camulet instead of the long foot detour into the temple.
		setupInventory();
		setupEquipment();
		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK, new Item(ItemID.CAMULET, 1));

		Pathfinder pathfinder = runPathfinder(
			WorldPointUtil.packWorldPoint(3160, 3486, 0),
			WorldPointUtil.packWorldPoint(3105, 9315, 0));

		assertTrue(
			"expected path to reach Enakhra's Temple",
			pathfinder.getResult() != null && pathfinder.getResult().isReached());
		assertTrue(
			"INVENTORY_AND_BANK mode should imply bank-path traversal",
			pathfinder.getPath().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
		assertTrue(
			"banked camulet should be used after banking",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_ITEM, "Camulet: Enakhra's Temple"));
	}

	@Test
	public void testBankItemsWithoutInventoryItemsDoNotRouteThroughABank()
	{
		// Banked coins would pay the charter from Catherby to Musa Point, if the route banked
		config.set("useCharterShips", true);
		setupInventory();
		setupEquipment();
		config.set("inventoryTeleportItems", TeleportItemFilter.NONE);
		config.set("bankTeleportItems", TeleportItemFilter.ALL);
		setupConfigWithBank(new Item(ItemID.COINS, 10000));

		Pathfinder pathfinder = runPathfinder(
			WorldPointUtil.packWorldPoint(2792, 3414, 0),
			WorldPointUtil.packWorldPoint(2954, 3158, 0));

		assertFalse(
			"the bank may supply nothing while Inventory Items is None",
			pathfinder.getPath().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
	}

	@Test
	public void testInventoryModeDoesNotImplyBankPath()
	{
		// The same banked camulet with plain INVENTORY item mode must NOT gain bank
		// access: no bankVisited state, the camulet stays unusable, and the route
		// falls back to the long foot detour into the temple.
		setupInventory();
		setupEquipment();
		setupConfigWithBank(TeleportationItem.INVENTORY, new Item(ItemID.CAMULET, 1));

		Pathfinder pathfinder = runPathfinder(
			WorldPointUtil.packWorldPoint(3160, 3486, 0),
			WorldPointUtil.packWorldPoint(3105, 9315, 0));

		assertFalse(
			"INVENTORY mode must not activate the bankVisited path state",
			pathfinder.getPath().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
		assertFalse(
			"INVENTORY mode must not use a banked camulet",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_ITEM, "Camulet: Enakhra's Temple"));
		assertTrue(
			"expected the long foot detour without the banked camulet, got " + pathfinder.getPath().size(),
			pathfinder.getPath().size() >= 400);
	}

	@Test
	public void testBankModeUsesABankedCamuletAndInventoryModeDoesNot()
	{
		// INVENTORY_AND_BANK banks for the camulet.
		setupInventory();
		setupEquipment();
		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK, new Item(ItemID.CAMULET, 1));

		Pathfinder pathfinder = runPathfinder(
			WorldPointUtil.packWorldPoint(3160, 3486, 0),
			WorldPointUtil.packWorldPoint(3105, 9315, 0));

		assertTrue(
			"expected path to reach Enakhra's Temple",
			pathfinder.getResult() != null && pathfinder.getResult().isReached());
		assertTrue(
			"the route should bank for the camulet",
			pathfinder.getPath().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
		assertTrue(
			"banked camulet should be used after banking",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_ITEM, "Camulet: Enakhra's Temple"));

		// INVENTORY mode cannot use banked items.
		setupInventory();
		setupEquipment();
		setupConfigWithBank(TeleportationItem.INVENTORY, new Item(ItemID.CAMULET, 1));

		Pathfinder inventoryPathfinder = runPathfinder(
			WorldPointUtil.packWorldPoint(3160, 3486, 0),
			WorldPointUtil.packWorldPoint(3105, 9315, 0));

		assertFalse(
			"INVENTORY mode must not use a banked camulet",
			usedTransportWithDisplayInfo(inventoryPathfinder, TransportType.TELEPORTATION_ITEM, "Camulet: Enakhra's Temple"));
	}

	@Test
	public void testShips()
	{
		config.set("useShips", true);
		setupInventory(new Item(ItemID.COINS, 10000));
		testTransportLength(2, TransportType.SHIP);
	}

	@Test
	public void testFairyRings()
	{
		config.set("useFairyRings", true);
		config.set("usePoh", true);
		config.set("usePohFairyRing", true);
		setupInventory(new Item(ItemID.DRAMEN_STAFF, 1));
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);

		// Verify ALL fairy ring transports are available, but only calculate one path
		testAllTransportsAvailableWithSinglePath(TransportType.FAIRY_RING);
	}

	@Test
	public void testLunarStaffFairyRings()
	{
		config.set("useFairyRings", true);
		config.set("usePoh", true);
		config.set("usePohFairyRing", true);
		setupInventory(new Item(ItemID.LUNAR_MOONCLAN_LIMINAL_STAFF, 1));
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);

		// Verify ALL fairy ring transports are available, but only calculate one path
		testAllTransportsAvailableWithSinglePath(TransportType.FAIRY_RING);
	}

	@Test
	public void testChasmOfFireDoesNotUsePohRingWithoutStaff()
	{
		config.set("useFairyRings", true);
		config.set("usePoh", true);
		config.set("usePohFairyRing", true);
		setupInventory(new Item(ItemID.POH_TABLET_TELEPORTTOHOUSE, 1));
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		when(client.getVarbitValue(VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE)).thenReturn(0);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		Pathfinder route = runScenario(WorldPointUtil.packWorldPoint(1323, 3819, 0),
			WorldPointUtil.packWorldPoint(1435, 3671, 0));
		assertTrue(route.getResult().isReached());
		assertFalse(usedExclusiveTransportType(route, TransportType.FAIRY_RING));
	}

	@Test
	public void testKharaziJungleTransportsNeverStrandThePlayer()
	{
		setupInventory(
			new Item(ItemID.MACHETTE, 1),
			new Item(ItemID.RUNE_AXE, 1));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		CollisionMap map = pathfinderConfig.getMap();
		List<Transport> jungle = new ArrayList<>();
		Set<Integer> origins = new HashSet<>();
		for (Transport t : activeTransportList())
		{
			int x = WorldPointUtil.unpackWorldX(t.getOrigin());
			int y = WorldPointUtil.unpackWorldY(t.getOrigin());
			boolean chop = t.getObjectInfo() != null && t.getObjectInfo().startsWith("Chop-down Jungle");
			boolean stepOff = (t.getObjectInfo() == null || t.getObjectInfo().isEmpty())
				&& x >= 2755 && x <= 2945 && y >= 2930 && y <= 2945;
			if (chop || stepOff)
			{
				jungle.add(t);
				origins.add(t.getOrigin());
			}
		}
		assertEquals(63, jungle.size());
		// Only the jungle is chopped: a tropical tree (2817 2936) under a jungle tree's canopy is not crossed
		int tropicalTree = WorldPointUtil.packWorldPoint(2817, 2936, 0);
		assertFalse(jungle.stream().anyMatch(t -> t.getOrigin() == WorldPointUtil.packWorldPoint(2817, 2935, 0)
			|| t.getOrigin() == tropicalTree || t.getDestination() == tropicalTree));
		for (Transport t : jungle)
		{
			int d = t.getDestination();
			boolean walkable = !map.isBlocked(WorldPointUtil.unpackWorldX(d), WorldPointUtil.unpackWorldY(d), 0);
			assertTrue("Kharazi jungle transport strands the player at " + WorldPointUtil.unpackWorldPoint(d),
				walkable || origins.contains(d));
		}
		// A* lets a route walk onto a blocked transport origin from an open neighbour. So a chop may
		// not start on a blocked tile beside open ground (the route would skip the chop in), and a
		// step-off may only start beside the one open tile it steps onto (else it cuts a corner)
		for (Transport t : jungle)
		{
			int x = WorldPointUtil.unpackWorldX(t.getOrigin());
			int y = WorldPointUtil.unpackWorldY(t.getOrigin());
			if (!map.isBlocked(x, y, 0)) continue;
			boolean chop = t.getObjectInfo() != null && !t.getObjectInfo().isEmpty();
			for (int[] o : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
			{
				int next = WorldPointUtil.packWorldPoint(x + o[0], y + o[1], 0);
				assertFalse("Kharazi jungle transport at " + WorldPointUtil.unpackWorldPoint(t.getOrigin())
						+ " can be walked onto from " + WorldPointUtil.unpackWorldPoint(next),
					!map.isBlocked(x + o[0], y + o[1], 0) && (chop || next != t.getDestination()));
			}
		}

		// North-to-south and back through each patch of jungle trees and bushes
		int[][] crossings = {
			{2762, 2944, 2762, 2933},
			{2795, 2944, 2795, 2934},
			{2816, 2942, 2816, 2934},
			{2866, 2942, 2866, 2933},
			{2865, 2938, 2866, 2942},
			{2823, 2942, 2818, 2930},
			{2932, 2944, 2932, 2935},
		};
		for (int[] c : crossings)
		{
			int north = WorldPointUtil.packWorldPoint(c[0], c[1], 0);
			int south = WorldPointUtil.packWorldPoint(c[2], c[3], 0);
			for (int[] route : new int[][]{{north, south}, {south, north}})
			{
				AStarPathfinder search = new AStarPathfinder(pathfinderConfig, TestWorldData::routingStatic, null, route[0],
					Targets.at(Set.of(route[1])), null, 1, shortestpath.pathfinder.sailing.PreparedSailingCapability.NONE);
				search.run();
				assertTrue(WorldPointUtil.unpackWorldPoint(route[0]) + " -> " + WorldPointUtil.unpackWorldPoint(route[1]),
					search.getResult().isReached());
				// and never walks onto a blocked jungle tile instead of chopping
				List<PathStep> path = search.getPath();
				for (int i = 1; i < path.size(); i++)
				{
					int p = path.get(i).getPackedPosition();
					assertFalse("walked onto " + WorldPointUtil.unpackWorldPoint(p),
						path.get(i).getTransport() == null && map.isBlocked(WorldPointUtil.unpackWorldX(p), WorldPointUtil.unpackWorldY(p), 0));
				}
			}
		}
	}

	@Test
	public void testKingAwowogeiEntranceRequiresMonkeyMadnessII()
	{
		int outside = WorldPointUtil.packWorldPoint(2802, 2756, 0);
		int entrance = WorldPointUtil.packWorldPoint(2802, 2759, 0);
		int inside = WorldPointUtil.packWorldPoint(2802, 2762, 0);
		setupInventory();
		setupConfig(QuestState.IN_PROGRESS, 99, TeleportationItem.NONE);
		assertTrue(pathfinderConfig.getMap().isBlocked(2799, 2762, 0));
		assertTrue(pathfinderConfig.getMap().isBlocked(2802, 2759, 0));
		assertFalse(activeTransportList().stream().anyMatch(t ->
			t.getOrigin() == outside && t.getDestination() == entrance
				|| t.getOrigin() == entrance && t.getDestination() == outside));
		AStarPathfinder locked = new AStarPathfinder(pathfinderConfig, TestWorldData::routingStatic, null, outside,
			Targets.at(Set.of(inside)), null, 1, shortestpath.pathfinder.sailing.PreparedSailingCapability.NONE);
		locked.run();
		assertFalse("The guard must not be bypassed before MM2", locked.getResult().isReached());

		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		assertEquals(2, activeTransportList().stream().filter(t ->
			t.getOrigin() == outside && t.getDestination() == entrance
				|| t.getOrigin() == entrance && t.getDestination() == outside).count());
		for (int[] route : new int[][]{{outside, inside}, {inside, outside}})
		{
			AStarPathfinder search = new AStarPathfinder(pathfinderConfig, TestWorldData::routingStatic, null, route[0],
				Targets.at(Set.of(route[1])), null, 1, shortestpath.pathfinder.sailing.PreparedSailingCapability.NONE);
			search.run();
			assertTrue(search.getResult().getTerminationReason().toString(), search.getResult().isReached());
		}
	}

	@Test
	public void testFairyRingsNotUsedWithoutDramenStaff()
	{
		config.set("useFairyRings", true);
		setupInventory();
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		when(client.getVarbitValue(VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE)).thenReturn(0);

		// Refresh config which will populate usable transports
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		// Ensure none of the usable transports are of type FAIRY_RING
		for (Transport t : activeTransportList())
		{
			assertNotEquals("Fairy ring used unexpectedly: " + t, TransportType.FAIRY_RING, t.getType());
		}
	}

	@Test
	public void testFairyRingsNotUsedWithoutQuestProgressOrEliteDiary()
	{
		config.set("useFairyRings", true);
		setupInventory(new Item(ItemID.DRAMEN_STAFF, 1));
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(0);
		when(client.getVarbitValue(VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE)).thenReturn(0);

		setupConfig(QuestState.NOT_STARTED, 99, TeleportationItem.NONE);

		for (Transport t : activeTransportList())
		{
			assertNotEquals("Fairy ring used unexpectedly without quest progress or diary: " + t, TransportType.FAIRY_RING, t.getType());
		}
	}

	@Test
	public void testFairyRingsUsedWithLumbridgeDiaryCompleteWithoutDramenStaff()
	{
		config.set("useFairyRings", true);
		// No Dramen staff in inventory or equipment
		setupInventory();
		// Satisfy Fairy2 quest varbit and Lumbridge elite diary complete
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		when(client.getVarbitValue(VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE)).thenReturn(1);

		testSingleTransportScenario("Fairy ring with Lumbridge diary and no Dramen staff", 2, TransportType.FAIRY_RING);
	}

	@Test
	public void testFairyRingsUsedWithDramenStaffWornInHand()
	{
		config.set("useFairyRings", true);
		setupInventory();
		setupEquipment(new Item(ItemID.DRAMEN_STAFF, 1));

		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);

		testSingleTransportScenario("Fairy ring with Dramen staff worn", 2, TransportType.FAIRY_RING);
	}

	@Test
	public void testBlockedTargetExpandsToWalkableNeighbours()
	{
		// Issue #640: a blocked target tile can never be walked into. The goal set is
		// expanded to the walkable tiles within the unreachable distance so the search
		// terminates on a nearby tile instead of exhausting the whole map.
		config.set("unreachableTargetDistanceThreshold", 2);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		int start = WorldPointUtil.packWorldPoint(3222, 3218, 0);
		int blockedTarget = WorldPointUtil.packWorldPoint(3203, 3178, 0);
		assertTrue("test requires a blocked target tile",
			pathfinderConfig.getMap().isBlocked(3203, 3178, 0));
		Pathfinder pathfinder = new Pathfinder(pathfinderConfig, start, Set.of(blockedTarget));
		pathfinder.run();
		PathfinderResult result = pathfinder.getResult();
		assertNotNull(result);
		assertTrue("expected path to a walkable tile near the blocked target", result.isReached());
		assertEquals(PathTerminationReason.TARGET_REACHED, result.getTerminationReason());
		List<PathStep> steps = result.getPathSteps();
		int end = steps.get(steps.size() - 1).getPackedPosition();
		assertFalse("path must end on a walkable tile", pathfinderConfig.getMap().isBlocked(
			WorldPointUtil.unpackWorldX(end), WorldPointUtil.unpackWorldY(end),
			WorldPointUtil.unpackWorldPlane(end)));
		assertTrue("path must end within the unreachable distance of the blocked target",
			WorldPointUtil.distanceBetween(end, blockedTarget) <= 2);
	}

	@Test
	public void testFullyBlockedTargetShortCircuitsSearch()
	{
		// Issue #640: a blocked target that no transport lands on and that has no
		// walkable tile within the unreachable distance can never be reached, so the
		// search is skipped entirely instead of exhausting the map.
		config.set("unreachableTargetDistanceThreshold", 2);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		int start = WorldPointUtil.packWorldPoint(3222, 3218, 0);
		// Interior of a large blocked area: the whole 5x5 neighbourhood is blocked.
		int blockedTarget = WorldPointUtil.packWorldPoint(2114, 5506, 0);
		assertTrue("test requires a blocked target tile",
			pathfinderConfig.getMap().isBlocked(2114, 5506, 0));
		assertFalse("test requires that no transport lands on the target",
			pathfinderConfig.isTransportDestination(blockedTarget));
		Pathfinder pathfinder = new Pathfinder(pathfinderConfig, start, Set.of(blockedTarget));
		pathfinder.run();
		PathfinderResult result = pathfinder.getResult();
		assertNotNull(result);
		assertFalse(result.isReached());
		assertEquals(PathTerminationReason.SEARCH_EXHAUSTED, result.getTerminationReason());
		assertEquals("a hopeless target must not explore any tile", 0, result.getNodesChecked());
	}

	@Test
	public void testBlockedTargetDoesNotSuppressOtherTargets()
	{
		// A hopeless blocked target in a multi-target set must not prevent the
		// remaining viable targets from being reached.
		config.set("unreachableTargetDistanceThreshold", 2);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		int start = WorldPointUtil.packWorldPoint(3222, 3218, 0);
		int blockedTarget = WorldPointUtil.packWorldPoint(2114, 5506, 0);
		int reachableTarget = WorldPointUtil.packWorldPoint(3213, 3428, 0);
		Pathfinder pathfinder = new Pathfinder(pathfinderConfig, start, Set.of(blockedTarget, reachableTarget));
		pathfinder.run();
		PathfinderResult result = pathfinder.getResult();
		assertNotNull(result);
		assertTrue("the viable target should still be reached", result.isReached());
		assertEquals(reachableTarget, result.getTarget());
	}

	@Test
	public void testBlockedTransportDestinationStillReached()
	{
		// Fairy ring tiles are blocked for walking but a ring lands the player on
		// them, so they must stay reachable and must not be short-circuited.
		config.set("unreachableTargetDistanceThreshold", 2);
		config.set("useFairyRings", true);
		config.set("usePoh", true);
		config.set("usePohFairyRing", true);
		setupInventory(new Item(ItemID.DRAMEN_STAFF, 1));
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		int start = WorldPointUtil.packWorldPoint(3222, 3218, 0);
		int ringTile = WorldPointUtil.packWorldPoint(2700, 3247, 0);
		assertTrue("test requires the fairy ring tile to be blocked",
			pathfinderConfig.getMap().isBlocked(2700, 3247, 0));
		assertTrue("test requires a transport landing on the target",
			pathfinderConfig.isTransportDestination(ringTile));
		Pathfinder pathfinder = new Pathfinder(pathfinderConfig, start, Set.of(ringTile));
		pathfinder.run();
		PathfinderResult result = pathfinder.getResult();
		assertNotNull(result);
		assertTrue("fairy ring target should be reached despite the blocked tile",
			result.isReached());
	}

	private static Set<Integer> connectedTilesOracle(CollisionMap map, int target, int radius)
	{
		Set<Integer> connected = new HashSet<>();
		ArrayDeque<Integer> queue = new ArrayDeque<>();
		connected.add(target);
		queue.add(target);
		while (!queue.isEmpty())
		{
			int current = queue.poll();
			for (int neighbour : map.ordinaryWalkingNeighbors(current))
			{
				if (connected.contains(neighbour)
					|| WorldPointUtil.distanceBetween(target, neighbour) > radius)
				{
					continue;
				}
				connected.add(neighbour);
				queue.add(neighbour);
			}
		}
		connected.remove(target);
		return connected;
	}

	@Test
	public void testBlockedTargetExpansionStaysOnTargetSideOfWalls()
	{
		// Issue #640: with collisionAwareBlockedTargets on (the default), a blocked
		// target's walkable fallback goals are limited to tiles connected to it
		// through the collision map, so the path cannot terminate on the far side
		// of a wall. Target (3258, 3351) is a blocked wall segment in southern
		// Varrock: the square radius also covers walkable tiles on the other side
		// of that wall, which must not become goals in this mode.
		final int radius = 6;
		config.set("unreachableTargetDistanceThreshold", radius);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		final CollisionMap map = pathfinderConfig.getMap();
		int start = WorldPointUtil.packWorldPoint(3258, 3341, 0);
		int blockedTarget = WorldPointUtil.packWorldPoint(3258, 3351, 0);
		assertTrue("test requires a blocked target tile",
			map.isBlocked(3258, 3351, 0));
		assertFalse("test requires a walkable start tile",
			map.isBlocked(3258, 3341, 0));
		Set<Integer> connected = connectedTilesOracle(map, blockedTarget, radius);
		assertFalse("test requires at least one connected fallback goal",
			connected.isEmpty());
		Pathfinder pathfinder = new Pathfinder(pathfinderConfig, start, Set.of(blockedTarget));
		pathfinder.run();
		PathfinderResult result = pathfinder.getResult();
		assertNotNull(result);
		assertTrue("expected path to a tile connected to the blocked target",
			result.isReached());
		assertEquals(PathTerminationReason.TARGET_REACHED, result.getTerminationReason());
		List<PathStep> steps = result.getPathSteps();
		int end = steps.get(steps.size() - 1).getPackedPosition();
		assertFalse("path must end on a walkable tile", map.isBlocked(
			WorldPointUtil.unpackWorldX(end), WorldPointUtil.unpackWorldY(end),
			WorldPointUtil.unpackWorldPlane(end)));
		assertTrue("path must end within the unreachable distance of the blocked target",
			WorldPointUtil.distanceBetween(end, blockedTarget) <= radius);
		assertTrue("end tile must be walk-connected to the target (same side of the wall)",
			connected.contains(end));
	}

	@Test
	public void testBlockedTargetDoesNotTerminateOnStartTile()
	{
		// When the player stands inside a blocked target's expansion radius, the
		// player's own tile is itself a fallback goal. Without a guard the search
		// terminates on the first dequeued node -- the start -- and produces an
		// invisible one-tile path. Same fixture as the wall tests, but the start
		// is moved onto a connected fallback tile within the radius.
		final int radius = 6;
		config.set("unreachableTargetDistanceThreshold", radius);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		final CollisionMap map = pathfinderConfig.getMap();
		int start = WorldPointUtil.packWorldPoint(3256, 3345, 0);
		int blockedTarget = WorldPointUtil.packWorldPoint(3258, 3351, 0);
		assertTrue("test requires a blocked target tile",
			map.isBlocked(3258, 3351, 0));
		assertFalse("test requires a walkable start tile",
			map.isBlocked(3256, 3345, 0));
		Set<Integer> connected = connectedTilesOracle(map, blockedTarget, radius);
		assertTrue("test requires the start tile to be a connected fallback goal",
			connected.contains(start));
		Pathfinder pathfinder = new Pathfinder(pathfinderConfig, start, Set.of(blockedTarget));
		pathfinder.run();
		PathfinderResult result = pathfinder.getResult();
		assertNotNull(result);
		assertTrue(result.isReached());
		assertEquals(PathTerminationReason.TARGET_REACHED, result.getTerminationReason());
		List<PathStep> steps = result.getPathSteps();
		assertTrue("a path of a single start tile is meaningless to draw",
			steps.size() > 1);
		int end = steps.get(steps.size() - 1).getPackedPosition();
		assertNotEquals("the search must not terminate on the start tile",
			start, end);
		assertTrue("end tile must be walk-connected to the target (same side of the wall)",
			connected.contains(end));
	}

	@Test
	public void testBlockedTargetExpansionOffIgnoresConnectivity()
	{
		// With collisionAwareBlockedTargets off, the innermost Chebyshev ring that
		// contains any walkable tile becomes the goal set, regardless of walking
		// connectivity to the target. Target (3200, 3340) is a blocked tile on a
		// Port Sarim jetty: its innermost walkable ring holds only tiles that are
		// not walk-connected to the target, so off mode terminates there while on
		// mode would have to expand further.
		final int radius = 6;
		config.set("collisionAwareBlockedTargets", false);
		config.set("unreachableTargetDistanceThreshold", radius);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		final CollisionMap map = pathfinderConfig.getMap();
		int start = WorldPointUtil.packWorldPoint(3200, 3330, 0);
		int blockedTarget = WorldPointUtil.packWorldPoint(3200, 3340, 0);
		assertTrue("test requires a blocked target tile",
			map.isBlocked(3200, 3340, 0));
		assertFalse("test requires a walkable start tile",
			map.isBlocked(3200, 3330, 0));
		Set<Integer> connected = connectedTilesOracle(map, blockedTarget, radius);
		Pathfinder pathfinder = new Pathfinder(pathfinderConfig, start, Set.of(blockedTarget));
		pathfinder.run();
		PathfinderResult result = pathfinder.getResult();
		assertNotNull(result);
		assertTrue("expected the ring scan to find a fallback goal",
			result.isReached());
		assertEquals(PathTerminationReason.TARGET_REACHED, result.getTerminationReason());
		List<PathStep> steps = result.getPathSteps();
		int end = steps.get(steps.size() - 1).getPackedPosition();
		assertFalse("path must end on a walkable tile", map.isBlocked(
			WorldPointUtil.unpackWorldX(end), WorldPointUtil.unpackWorldY(end),
			WorldPointUtil.unpackWorldPlane(end)));
		assertTrue("path must end within the unreachable distance of the blocked target",
			WorldPointUtil.distanceBetween(end, blockedTarget) <= radius);
		assertFalse("off mode must accept a tile not connected to the target",
			connected.contains(end));
	}

	@Test
	public void testBlockedTargetExpansionPrefersNearestRing()
	{
		// The ring scan exists so the path ends as close to the blocked target as
		// possible rather than on whichever expanded tile is cheapest for the
		// player. Target (3258, 3351) has connected walkable tiles adjacent to it,
		// so the path must terminate on one -- even though tiles closer to the
		// start would also satisfy a whole-radius goal set.
		final int radius = 6;
		config.set("unreachableTargetDistanceThreshold", radius);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		final CollisionMap map = pathfinderConfig.getMap();
		int start = WorldPointUtil.packWorldPoint(3258, 3341, 0);
		int blockedTarget = WorldPointUtil.packWorldPoint(3258, 3351, 0);
		Pathfinder pathfinder = new Pathfinder(pathfinderConfig, start, Set.of(blockedTarget));
		pathfinder.run();
		PathfinderResult result = pathfinder.getResult();
		assertNotNull(result);
		assertTrue(result.isReached());
		List<PathStep> steps = result.getPathSteps();
		int end = steps.get(steps.size() - 1).getPackedPosition();
		assertEquals("innermost connected layer is adjacent to the target",
			1, WorldPointUtil.distanceBetween(end, blockedTarget));
	}

	private int runBlockedTargetRoute(int sx, int sy, int tx, int ty)
	{
		int start = WorldPointUtil.packWorldPoint(sx, sy, 0);
		int blockedTarget = WorldPointUtil.packWorldPoint(tx, ty, 0);
		Pathfinder pathfinder = new Pathfinder(pathfinderConfig, start, Set.of(blockedTarget));
		pathfinder.run();
		PathfinderResult result = pathfinder.getResult();
		assertNotNull(result);
		assertTrue("expected path to a fallback tile near the blocked target",
			result.isReached());
		assertEquals(PathTerminationReason.TARGET_REACHED, result.getTerminationReason());
		List<PathStep> steps = result.getPathSteps();
		return steps.get(steps.size() - 1).getPackedPosition();
	}

	@Test
	public void testBlockedTargetBehindWallRoutesAroundWall()
	{
		// The hunter shop crate at (2568, 3085) in Yanille sits flush against
		// the building's north wall. The walkable tiles north of it lie on the
		// far side of that wall: the collision map marks the edge as a
		// structural boundary, so only the interior side may serve as goals.
		final int radius = 6;
		config.set("unreachableTargetDistanceThreshold", radius);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		final CollisionMap map = pathfinderConfig.getMap();
		assertTrue("test requires a blocked target tile",
			map.isBlocked(2568, 3085, 0));
		assertTrue("test requires the north edge to be a wall boundary",
			map.wallN(2568, 3085, 0));
		int end = runBlockedTargetRoute(2576, 3089, 2568, 3085);
		assertTrue("path must end inside the shop, south of the wall",
			WorldPointUtil.unpackWorldY(end) <= 3085);
	}

	@Test
	public void testBlockedTargetInWallColumnUsesCorridorSide()
	{
		// The crates at (2533, 3086) and (2533, 3087) in Yanille are embedded
		// in a wall column. The tiles west of them are the street side of the
		// wall and must not become goals; the corridor side lies east.
		final int radius = 6;
		config.set("unreachableTargetDistanceThreshold", radius);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		final CollisionMap map = pathfinderConfig.getMap();
		for (int ty : new int[] {3086, 3087})
		{
			assertTrue("test requires a blocked target tile",
				map.isBlocked(2533, ty, 0));
			assertTrue("test requires the west edge to be a wall boundary",
				map.wallE(2532, ty, 0));
			int end = runBlockedTargetRoute(2526, 3087, 2533, ty);
			assertTrue("path must end on the corridor side of the wall column",
				WorldPointUtil.unpackWorldX(end) > 2533);
		}
	}

	@Test
	public void testBlockedTargetHemmedInRoutesInsideRoom()
	{
		// The crate at (2533, 3089) sits in a room corner surrounded by other
		// crates and barrels: it is genuinely unreachable, and every adjacent
		// walkable tile lies outside the room behind wall edges. The fallback
		// must look past ring 1 and terminate inside the room instead of in
		// the street.
		final int radius = 6;
		config.set("unreachableTargetDistanceThreshold", radius);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		final CollisionMap map = pathfinderConfig.getMap();
		assertTrue("test requires a blocked target tile",
			map.isBlocked(2533, 3089, 0));
		int end = runBlockedTargetRoute(2526, 3087, 2533, 3089);
		assertTrue("path must end inside the room, not in the street",
			WorldPointUtil.unpackWorldX(end) > 2533
				&& WorldPointUtil.unpackWorldY(end) < 3089);
	}

	@Test
	public void testBlockedTargetKeepsNearestUsableEndpoint()
	{
		// The barrel at (2536, 3089) blocks the east end of a ruined Yanille
		// building. Its north edge is a wall, but the ring-1 tile (2537, 3089)
		// shares an open edge and must stay a goal so the route ends on the
		// nearest usable tile instead of taking a detour.
		final int radius = 6;
		config.set("unreachableTargetDistanceThreshold", radius);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		final CollisionMap map = pathfinderConfig.getMap();
		assertTrue("test requires a blocked target tile",
			map.isBlocked(2536, 3089, 0));
		assertTrue("test requires the north edge to be a wall boundary",
			map.wallN(2536, 3089, 0));
		int end = runBlockedTargetRoute(2526, 3087, 2536, 3089);
		assertEquals("the nearest non-wall-separated tile must remain a goal",
			WorldPointUtil.packWorldPoint(2537, 3089, 0), end);
	}

	@Test
	public void testBlockedWallFaceTargetEndsOnAdjacentFace()
	{
		// The rock at (1504, 3859) is a blast-mine wall in Lovakengj: the
		// target tile is itself the wall object, so every walkable neighbour
		// lies behind one of its boundary edges. Ring 1 must still resolve
		// those neighbours -- the rock is mined from the tile touching its
		// face -- instead of expanding to the pocket behind the wall's west
		// end, which the route cannot interact from.
		final int radius = 6;
		config.set("unreachableTargetDistanceThreshold", radius);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		final CollisionMap map = pathfinderConfig.getMap();
		assertTrue("test requires a blocked target tile",
			map.isBlocked(1504, 3859, 0));
		assertTrue("test requires the north edge to be a wall boundary",
			map.wallN(1504, 3859, 0));
		assertFalse("test requires a walkable start tile",
			map.isBlocked(1504, 3866, 0));
		int end = runBlockedTargetRoute(1504, 3866, 1504, 3859);
		assertEquals("the rock face is only usable from its cardinal neighbour",
			WorldPointUtil.packWorldPoint(1504, 3860, 0), end);
	}

	@Test
	public void testBlockedWallFaceTargetOffModeEndsOnAdjacentFace()
	{
		// With collisionAwareBlockedTargets off the plain ring scan applies,
		// but diagonal neighbours still cannot be interacted with: of the
		// three walkable ring-1 tiles around the blast-mine wall only the
		// cardinally adjacent face may become a goal.
		final int radius = 6;
		config.set("collisionAwareBlockedTargets", false);
		config.set("unreachableTargetDistanceThreshold", radius);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		setupInventory();
		final CollisionMap map = pathfinderConfig.getMap();
		assertTrue("test requires a blocked target tile",
			map.isBlocked(1504, 3859, 0));
		assertFalse("test requires a walkable start tile",
			map.isBlocked(1504, 3866, 0));
		int end = runBlockedTargetRoute(1504, 3866, 1504, 3859);
		assertEquals("the rock face is only usable from its cardinal neighbour",
			WorldPointUtil.packWorldPoint(1504, 3860, 0), end);
	}

	@Test
	public void testTeleportItemsAndFairyRingsAvailableAfterBankVisit()
	{
		// Test scenario: Both Dramen staff AND Ardougne cloak are in the bank
		// After visiting a bank, both fairy rings AND teleport items should be available
		config.set("useFairyRings", true);
		config.set("useTeleportationItems", TeleportationItem.INVENTORY_AND_BANK);
		setupInventory();
		setupEquipment();

		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);

		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.DRAMEN_STAFF, 1),
			new Item(ItemID.ARDY_CAPE_ELITE, 1)
		);

		// With per-path filtering, fairy rings ARE in the transport map
		// but filtered at runtime based on whether the path visited a bank
		boolean hasFairyRing = false;
		for (Transport t : activeTransportList())
		{
			if (TransportType.FAIRY_RING.equals(t.getType()))
			{
				hasFairyRing = true;
				break;
			}
		}
		assertTrue("Fairy ring transports should be in map (filtered per-path)", hasFairyRing);

	}

	/**
	 * Debug test: Compare paths from Castle Wars to AKQ fairy ring
	 * with staff in inventory vs staff in bank.
	 * Both should use fairy rings if that's the optimal path.
	 */
	@Test
	public void testCastleWarsToAKQWithStaffInInventory()
	{
		int castleWars = WorldPointUtil.packWorldPoint(2442, 3083, 0);
		int akqFairyRing = WorldPointUtil.packWorldPoint(2324, 3619, 0);

		config.set("useFairyRings", true);
		config.set("useTeleportationItems", TeleportationItem.INVENTORY_AND_BANK);
		config.set("costConsumableTeleportationItems", 50);
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);

		setupInventory(new Item(ItemID.DRAMEN_STAFF, 1));
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY_AND_BANK);

		Pathfinder pathfinderWithStaff = runScenario(
			castleWars, akqFairyRing);

		assertTrue("Fairy ring should be used when staff is in inventory",
			usedTransportType(pathfinderWithStaff, TransportType.FAIRY_RING));
	}

	@Test
	public void testCastleWarsToAKQWithStaffInBank()
	{
		int castleWars = WorldPointUtil.packWorldPoint(2442, 3083, 0);
		int akqFairyRing = WorldPointUtil.packWorldPoint(2324, 3619, 0);

		config.set("useFairyRings", true);
		config.set("useTeleportationItems", TeleportationItem.INVENTORY_AND_BANK);
		config.set("costConsumableTeleportationItems", 50);
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		setupInventory();
		setupEquipment();
		setupConfigWithBank(
			new Item(ItemID.DRAMEN_STAFF, 1),
			new Item(ItemID.ARDY_CAPE_MEDIUM, 1),
			new Item(ItemID.NECKLACE_OF_PASSAGE_5, 1)
		);

		Pathfinder pathfinderWithBankStaff = runScenario(
			castleWars, akqFairyRing);

		assertTrue("Fairy ring should be used when staff is in bank and bank items are in use",
			usedTransportType(pathfinderWithBankStaff, TransportType.FAIRY_RING));
	}

	/**
	 * Diagnose the issue: targeting DJP fairy ring works, but targeting AKQ does not.
	 * When staff is in bank and target is DJP - uses Ardougne cloak correctly.
	 * When staff is in bank and target is AKQ - incorrectly uses necklace of passage.
	 */
	@Test
	public void testBankPathDJPvsAKQTarget()
	{
		int castleWars = WorldPointUtil.packWorldPoint(2442, 3083, 0);
		int djpFairyRing = WorldPointUtil.packWorldPoint(2658, 3230, 0); // Near Kandarin Monastery
		int akqFairyRing = WorldPointUtil.packWorldPoint(2319, 3619, 0); // AKQ destination

		config.set("useFairyRings", true);
		config.set("useTeleportationItems", TeleportationItem.INVENTORY_AND_BANK);
		config.set("costConsumableTeleportationItems", 50);
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		setupInventory();
		setupEquipment();

		// Both paths share the same config — bank contains: Dramen staff, Ardougne cloak, necklace
		setupConfigWithBank(
			new Item(ItemID.DRAMEN_STAFF, 1),
			new Item(ItemID.ARDY_CAPE_ELITE, 1),
			new Item(ItemID.NECKLACE_OF_PASSAGE_1, 1)
		);

		Pathfinder pathfinderToDJP = runScenario(castleWars, djpFairyRing);

		// PathfinderConfig is not mutated between runs; reuse the same config for the second path
		Pathfinder pathfinderToAKQ = runScenario(castleWars, akqFairyRing);

		assertTrue("Should use Ardougne cloak to DJP",
			usedTransportWithDisplayInfo(pathfinderToDJP, TransportType.TELEPORTATION_ITEM, "Ardougne"));
		assertFalse("Should NOT use necklace to DJP",
			usedTransportWithDisplayInfo(pathfinderToDJP, TransportType.TELEPORTATION_ITEM, "Necklace"));

		assertTrue("Should use fairy ring to reach AKQ",
			usedTransportType(pathfinderToAKQ, TransportType.FAIRY_RING));
		assertTrue("Should use Ardougne cloak to reach AKQ via fairy ring",
			usedTransportWithDisplayInfo(pathfinderToAKQ, TransportType.TELEPORTATION_ITEM, "Ardougne"));
		assertFalse("Should NOT use necklace to AKQ",
			usedTransportWithDisplayInfo(pathfinderToAKQ, TransportType.TELEPORTATION_ITEM, "Necklace"));
	}

	/**
	 * Test scenario: Player has Ardougne cloak in INVENTORY, Dramen staff in BANK.
	 * Route should be: walk to nearest bank → pick up staff → use cloak → fairy ring.
	 * Should NOT suggest picking up a necklace from bank instead.
	 */
	@Test
	public void testArdougneCloakInInventoryWithStaffInBank()
	{
		int castleWars = WorldPointUtil.packWorldPoint(2442, 3083, 0);
		int akqFairyRing = WorldPointUtil.packWorldPoint(2319, 3619, 0);

		config.set("useFairyRings", true);
		config.set("useTeleportationItems", TeleportationItem.INVENTORY_AND_BANK);
		config.set("costConsumableTeleportationItems", 50);
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		when(client.getVarbitValue(VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE)).thenReturn(0);

		// Ardougne cloak already in INVENTORY; staff and (penalised) necklace only in bank
		setupInventory(new Item(ItemID.ARDY_CAPE_ELITE, 1));
		setupEquipment();
		setupConfigWithBank(
			new Item(ItemID.DRAMEN_STAFF, 1),
			new Item(ItemID.NECKLACE_OF_PASSAGE_5, 1)
		);

		Pathfinder pathfinder = runScenario(
			castleWars, akqFairyRing);

		assertTrue("Should use Ardougne cloak (it's in inventory, non-consumable)",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_ITEM, "Ardougne"));
		assertFalse("Should NOT use necklace (it's consumable with penalty)",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_ITEM, "Necklace"));
		assertTrue("Should use fairy ring to reach destination",
			usedTransportType(pathfinder, TransportType.FAIRY_RING));
	}

	/**
	 * Test that when Dramen staff is only in the bank, fairy rings are in the transport map
	 * with the bank-only staff case gated by the explicit bankVisited search state.
	 * This ensures paths that don't visit a bank won't use fairy rings.
	 */
	@Test
	public void testFairyRingNotUsedAfterTeleportWithoutBankVisit()
	{
		// Enable fairy rings and teleport items
		config.set("useFairyRings", true);
		config.set("useTeleportationItems", TeleportationItem.INVENTORY_AND_BANK);
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		when(client.getVarbitValue(VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE)).thenReturn(0); // No diary

		// Ring of Wealth in inventory, but Dramen staff only in bank
		setupInventory(new Item(ItemID.RING_OF_WEALTH_1, 1));
		setupEquipment();

		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.DRAMEN_STAFF, 1));

		// With per-path filtering, fairy rings ARE in the transport map
		// but filtered at runtime based on whether the path visited a bank
		boolean hasFairyRing = false;
		for (Transport t : activeTransportList())
		{
			if (TransportType.FAIRY_RING.equals(t.getType()))
			{
				hasFairyRing = true;
				break;
			}
		}
		assertTrue("Fairy rings should be in transport map (filtered per-path)", hasFairyRing);

		runScenario(
			WorldPointUtil.packWorldPoint(2442, 3096, 0),
			WorldPointUtil.packWorldPoint(3162, 3489, 0));
	}

	@Test
	public void testTeleportItemInInventoryUsableBeforeFirstBankVisit()
	{
		// A bank-only Dramen staff should not suppress a teleport item that is already on hand.
		// The route is allowed to spend the Ring of wealth before it reaches the first bank.
		int castleWars = WorldPointUtil.packWorldPoint(2442, 3096, 0);
		int grandExchangeBank = WorldPointUtil.packWorldPoint(3162, 3489, 0);

		config.set("useFairyRings", true);
		config.set("useTeleportationItems", TeleportationItem.INVENTORY_AND_BANK);
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		when(client.getVarbitValue(VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE)).thenReturn(0);

		// The ring is already on hand; only the fairy ring staff is banked.
		setupInventory(new Item(ItemID.RING_OF_WEALTH_1, 1));
		setupEquipment();
		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.DRAMEN_STAFF, 1));

		Pathfinder pathfinder = runScenario(
			castleWars, grandExchangeBank);

		assertTrue("Ring of wealth should remain usable before the first bank visit",
			usedTransportWithDisplayInfoBeforeFirstBank(pathfinder, TransportType.TELEPORTATION_ITEM, "Ring of wealth"));
	}

	/**
	 * Test that fairy rings are only used when the path actually visits a bank.
	 * When the Dramen staff is only in the bank, fairy rings should only be available
	 * on paths that go through a bank first.
	 */
	@Test
	public void testFairyRingRequiresBankVisitWhenStaffInBank()
	{
		// Enable fairy rings
		config.set("useFairyRings", true);
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		when(client.getVarbitValue(VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE)).thenReturn(0); // No diary

		// No staff in inventory or equipment - only in bank
		setupInventory();
		setupEquipment();

		setupConfigWithBank(new Item(ItemID.DRAMEN_STAFF, 1));

		// Test pathfinding: from Al Kharid mine to AKQ fairy ring
		// The path should NOT use fairy rings directly without going through a bank
		int alKharidMine = WorldPointUtil.packWorldPoint(3298, 3290, 0);
		int akqFairyRing = WorldPointUtil.packWorldPoint(2319, 3619, 0);

		Pathfinder pathfinder = runScenario(
			alKharidMine, akqFairyRing);

		boolean usedFairyRing = usedTransportType(pathfinder, TransportType.FAIRY_RING);

		// If fairy rings are used, the path must have gone through a bank
		if (usedFairyRing)
		{
			assertTrue("If fairy ring is used, path must visit a bank first to pick up Dramen staff",
				pathfinder.getPath().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
		}
		// If no fairy ring was used, that's also acceptable (walking path)
	}

	@Test
	public void testGreatConchBankToMcGruborsWoodMaximumLength()
	{
		// Baseline bank-enabled Great Conch route: fairy rings and a combat bracelet are only
		// available from the bank, so the chosen path should reflect those post-bank unlocks.
		config.set("useAgilityShortcuts", true);
		config.set("useFairyRings", true);
		setupInventory();
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);

		assertScenarioPathLengthWithBank(
			"Great Conch -> McGrubor's Wood with banked staff and bracelet",
			47,
			WorldPointUtil.packWorldPoint(3180, 2419, 0),
			WorldPointUtil.packWorldPoint(2652, 3485, 0),
			TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.DRAMEN_STAFF, 1),
			new Item(11118, 1));
	}

	@Test
	public void testGreatConchTileReuseToMcGruborsWoodWithBankedStaff()
	{
		// Target the tile-reuse case directly: the path re-enters the same corridor after banking,
		// and only the post-bank revisit has access to the banked Dramen staff route options.
		config.set("useAgilityShortcuts", true);
		config.set("useFairyRings", true);
		setupInventory();
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);

		assertScenarioPathLengthWithBank(
			"Great Conch tile reuse -> McGrubor's Wood with banked Dramen staff",
			66,
			WorldPointUtil.packWorldPoint(3181, 2437, 0),
			WorldPointUtil.packWorldPoint(2652, 3485, 0),
			TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.DRAMEN_STAFF, 1),
			new Item(11118, 1));
	}

	@Test
	public void testGreatConchToMcGruborsWoodMaximumLengthWithoutBanking()
	{
		// Non-bank baseline for the same route family. The Dramen staff starts in inventory, so
		// the path can use fairy rings immediately without any bank visit or post-bank unlock.
		config.set("useAgilityShortcuts", true);
		config.set("useFairyRings", true);
		setupInventory(new Item(ItemID.DRAMEN_STAFF, 1));
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);

		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		assertScenarioPathLength(
			"Great Conch -> McGrubor's Wood with inventory Dramen staff",
			46,
			WorldPointUtil.packWorldPoint(3180, 2419, 0),
			WorldPointUtil.packWorldPoint(2652, 3485, 0));
	}

	@Test
	public void testFairyRingBranchDoesNotLeakBankedDramenStaff()
	{
		// Start near a bank branch and a fairy-ring branch. The Dramen staff is only in the bank,
		// so a branch that has not banked must not gain fairy-ring access just because another
		// explored branch touched a bank.
		config.set("useFairyRings", true);
		setupInventory();
		setupEquipment();
		when(client.getVarbitValue(VarbitID.FAIRY2_QUEENCURE_QUEST)).thenReturn(100);
		when(client.getVarbitValue(VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE)).thenReturn(0);
		setupConfigWithBank(new Item(ItemID.DRAMEN_STAFF, 1));

		assertScenarioPathLength(
			"Banked Dramen staff should not leak to non-bank fairy-ring branch",
			127,
			WorldPointUtil.packWorldPoint(3134, 3503, 0),
			WorldPointUtil.packWorldPoint(2652, 3485, 0));
	}

	@Test
	public void testCowbellAmuletInBankUsedAfterBankVisit()
	{
		// A teleport item that exists only in the bank should become usable after the route banks.
		// This checks the positive side of the bank-state transition for teleport items.
		setupInventory();
		setupEquipment();
		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK,
			new Item(33104, 1));

		Pathfinder pathfinder = assertScenarioPathLengthAndGet(
			"Varrock centre -> Cowbell amulet destination with amulet in bank",
			36,
			WorldPointUtil.packWorldPoint(3213, 3424, 0),
			WorldPointUtil.packWorldPoint(3259, 3277, 0));

		assertTrue("Cowbell amulet should be used after visiting a bank",
			usedTransportWithDisplayInfoAfterFirstBank(pathfinder, TransportType.TELEPORTATION_ITEM, "Cowbell amulet"));
		assertFalse("Cowbell amulet should not be used before the first bank visit",
			usedTransportWithDisplayInfoBeforeFirstBank(pathfinder, TransportType.TELEPORTATION_ITEM, "Cowbell amulet"));
	}

	@Test
	public void testBankVisitCostPrefersReadyMinigameTeleport()
	{
		// GE -> Rogues' Den: a ready minigame teleport is the shorter route, but with a
		// free bank transition the pathfinder detours to a bank for a games necklace.
		// A nonzero bank visit cost must make the direct teleport win again.
		config.set("useTeleportationMinigames", true);
		config.set("costBankVisit", 20);
		setupInventory();
		setupEquipment();
		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.NECKLACE_OF_MINIGAMES_8, 1));

		int grandExchangeBank = WorldPointUtil.packWorldPoint(3160, 3486, 0);
		int roguesDen = WorldPointUtil.packWorldPoint(3040, 4969, 1);

		Pathfinder pathfinder = assertScenarioPathLengthAndGet(
			"GE -> Rogues' Den with ready minigame teleport and banked games necklace",
			53,
			grandExchangeBank,
			roguesDen);

		assertFalse("Route should not visit a bank when the minigame teleport is ready",
			pathfinder.getPath().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
	}

	@Test
	public void testFreeBankVisitStillPrefersBankedTeleportDetour()
	{
		// costBankVisit = 0 must preserve the legacy free bank transition: the banked
		// games necklace detour still wins over the ready minigame teleport.
		config.set("useTeleportationMinigames", true);
		config.set("costBankVisit", 0);
		setupInventory();
		setupEquipment();
		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.NECKLACE_OF_MINIGAMES_8, 1));

		int grandExchangeBank = WorldPointUtil.packWorldPoint(3160, 3486, 0);
		int roguesDen = WorldPointUtil.packWorldPoint(3040, 4969, 1);

		Pathfinder pathfinder = assertScenarioPathLengthAndGet(
			"GE -> Rogues' Den with free bank visit keeps the banked detour",
			56,
			grandExchangeBank,
			roguesDen);

		assertTrue("Route should visit a bank to fetch the games necklace",
			pathfinder.getPath().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));

		// Issue #492: the banked games necklace and the Burthorpe Games Room minigame
		// teleport share the destination tile 2899,3553,0. The step must carry the
		// transport the search actually used — the games necklace — so display and
		// pickup consumers never see the ambiguous minigame teleport.
		int sharedDestination = WorldPointUtil.packWorldPoint(2899, 3553, 0);
		PathStep teleportStep = pathfinder.getPath().stream()
			.filter(s -> s.getPackedPosition() == sharedDestination)
			.findFirst()
			.orElse(null);
		assertNotNull("Path should contain the shared teleport destination 2899,3553,0",
			teleportStep);
		assertNotNull("Teleport destination step should carry the transport that produced the edge",
			teleportStep.getTransport());
		assertTrue("Banked edge should use an item teleport, not the minigame teleport",
			teleportStep.getTransport().getType() == TransportType.TELEPORTATION_ITEM);
		assertTrue("Expected the games necklace, got " + teleportStep.getTransport().getDisplayInfo(),
			teleportStep.getTransport().hasDisplayInfo("Games necklace"));
	}

	@Test
	public void testBankVisitCostStillBanksWhenTeleportItemRequiresIt()
	{
		// When the minigame teleport is unavailable (e.g. on cooldown) the route must
		// still bank to fetch the games necklace even when banking carries a cost.
		config.set("useTeleportationMinigames", false);
		config.set("costBankVisit", 20);
		setupInventory();
		setupEquipment();
		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.NECKLACE_OF_MINIGAMES_8, 1));

		int grandExchangeBank = WorldPointUtil.packWorldPoint(3160, 3486, 0);
		int roguesDen = WorldPointUtil.packWorldPoint(3040, 4969, 1);

		Pathfinder pathfinder = runPathfinder(grandExchangeBank, roguesDen);
		List<PathStep> path = pathfinder.getPath();

		assertFalse("Expected a path to be found", path.isEmpty());
		assertEquals("Path should end at the Rogues' Den target",
			roguesDen, path.get(path.size() - 1).getPackedPosition());
		assertTrue("Route should still visit a bank to fetch the games necklace",
			path.stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
	}

	@Test
	public void testBankersBriefcaseInBankUsedAfterBankVisit()
	{
		// The Banker's Briefcase is a SEASONAL_TRANSPORTS row, but its bank-pickup
		// behaviour goes through the same hasRequiredItems path as TELEPORTATION_ITEM
		// and QUETZAL_WHISTLE. With the briefcase only in the bank, the transport
		// should be unavailable until the path visits a bank tile.
		// Seasonal transports only exist on seasonal worlds: Varlamore and
		// Karamja are pre-unlocked, Kandarin (the briefcase destination) needs
		// an unlock slot.
		when(client.getWorldType()).thenReturn(EnumSet.of(WorldType.SEASONAL));
		when(client.getVarbitValue(10662)).thenReturn(21);
		when(client.getVarbitValue(10663)).thenReturn(2);
		when(client.getVarbitValue(10664)).thenReturn(4);
		config.set("useSeasonalTransports", true);
		setupInventory();
		setupEquipment();
		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK,
			new Item(30361, 1));

		// Start one tile west of the Civitas Illa Fortis east bank chest at
		// (1781, 3100, 0); target the Catherby briefcase landing tile at
		// (2807, 3442, 0). Without the briefcase, no other transport will fire
		// (every other type is disabled), so the path must walk to a bank,
		// flip bankVisited, and only then teleport.
		int civitasEastApproach = WorldPointUtil.packWorldPoint(1735, 3093, 0);
		int catherbyBriefcase = WorldPointUtil.packWorldPoint(2807, 3442, 0);

		Pathfinder pathfinder = assertScenarioPathLengthAndGet(
			"Civitas approach -> Catherby briefcase with briefcase in bank",
			60,
			civitasEastApproach,
			catherbyBriefcase);

		assertTrue("Banker's Briefcase should be used after visiting a bank",
			usedTransportWithDisplayInfoAfterFirstBank(pathfinder, TransportType.SEASONAL_TRANSPORTS,
				"Banker's Briefcase: Kandarin - Catherby"));
		assertFalse("Banker's Briefcase should not be used before the first bank visit",
			usedTransportWithDisplayInfoBeforeFirstBank(pathfinder, TransportType.SEASONAL_TRANSPORTS,
				"Banker's Briefcase: Kandarin - Catherby"));
	}

	@Test
	public void teleportationItemsSwitchTurnsEveryItemOffWhateverTheMode()
	{
		// The panel's switch withholds every teleport item even under ALL, which needs no
		// items at all; the mode it follows when on stays as configured.
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.ALL);
		assertTrue("control: ALL offers teleport items", searchCanUse(TransportType.TELEPORTATION_ITEM));

		config.set("teleportationItemsEnabled", false);
		pathfinderConfig.refresh();

		assertFalse("the switch withholds every teleport item", searchCanUse(TransportType.TELEPORTATION_ITEM));
		assertEquals(TeleportationItem.ALL, config.useTeleportationItems());
	}

	@Test
	public void teleportTabletsSwitchIndependentlyOfOtherTeleportItems()
	{
		// Tablets have their own switch: either family works with the other off, and both follow
		// the one item mode, so a None mode withholds both.
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.ALL);
		assertTrue(searchCanUse(TransportType.TELEPORTATION_TABLET));
		assertTrue(searchCanUse(TransportType.TELEPORTATION_ITEM));

		config.set("teleportationItemsEnabled", false);
		pathfinderConfig.refresh();
		assertTrue("tablets stay usable with other items off", searchCanUse(TransportType.TELEPORTATION_TABLET));
		assertFalse(searchCanUse(TransportType.TELEPORTATION_ITEM));

		config.set("teleportationItemsEnabled", true);
		config.set("useTeleportationTablets", false);
		pathfinderConfig.refresh();
		assertFalse("the tablets switch withholds every tablet", searchCanUse(TransportType.TELEPORTATION_TABLET));
		assertTrue(searchCanUse(TransportType.TELEPORTATION_ITEM));

		config.set("useTeleportationTablets", true);
		config.set("useTeleportationItems", TeleportationItem.NONE);
		pathfinderConfig.refresh();
		assertFalse(searchCanUse(TransportType.TELEPORTATION_TABLET));
		assertFalse(searchCanUse(TransportType.TELEPORTATION_ITEM));
	}

	@Test
	public void testSeasonalTransportsNotUsableOnNormalWorld()
	{
		// Same setup as the briefcase test but on a normal world: the enabled
		// toggle must not leak seasonal transports into non-seasonal worlds.
		assertSeasonalTransportsWithheldOn(EnumSet.noneOf(WorldType.class),
			"Seasonal transports must not be usable on a non-seasonal world");
	}

	@Test
	public void testSeasonalTransportsNotUsableOnDeadmanWorld()
	{
		// Deadman worlds are permanent-mode worlds, not seasonal worlds.
		assertSeasonalTransportsWithheldOn(EnumSet.of(WorldType.DEADMAN),
			"Seasonal transports must not be usable on a Deadman world");
	}

	/**
	 * With the briefcase test's setup, the world type alone must decide whether seasonal
	 * transports exist. Both searches only use what the two bank states' availability holds, so
	 * checking that covers every seasonal transport rather than the one route a search would take.
	 * The seasonal world is the control that shows the check can fail.
	 */
	private void assertSeasonalTransportsWithheldOn(EnumSet<WorldType> worldType, String message)
	{
		when(client.getVarbitValue(10662)).thenReturn(21);
		when(client.getVarbitValue(10663)).thenReturn(2);
		when(client.getVarbitValue(10664)).thenReturn(4);
		config.set("useSeasonalTransports", true);
		setupInventory();
		setupEquipment();
		when(client.getWorldType()).thenReturn(EnumSet.of(WorldType.SEASONAL));
		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK,
			new Item(30361, 1));
		assertTrue("control: a seasonal world offers seasonal transports",
			searchCanUse(TransportType.SEASONAL_TRANSPORTS));

		when(client.getWorldType()).thenReturn(worldType);
		pathfinderConfig.refresh();

		assertFalse(message, searchCanUse(TransportType.SEASONAL_TRANSPORTS));
	}

	@Test
	public void testGnomeGliders()
	{
		config.set("useGnomeGliders", true);
		testTransportLength(2, TransportType.GNOME_GLIDER);
	}

	@Test
	public void testHotAirBalloons()
	{
		config.set("useHotAirBalloons", true);
		setupInventory(
			new Item(ItemID.LOGS, 2),
			new Item(ItemID.OAK_LOGS, 1),
			new Item(ItemID.WILLOW_LOGS, 1),
			new Item(ItemID.YEW_LOGS, 1),
			new Item(ItemID.MAGIC_LOGS, 1));
		testTransportLength(2, TransportType.HOT_AIR_BALLOON);
	}

	@Test
	public void testMagicCarpets()
	{
		config.set("useMagicCarpets", true);
		setupInventory(
			new Item(ItemID.COINS, 200));
		testTransportLength(2, TransportType.MAGIC_CARPET);
	}

	@Test
	public void testMagicMushtrees()
	{
		config.set("useMagicMushtrees", true);
		testTransportLength(2, TransportType.MAGIC_MUSHTREE);
	}

	@Test
	public void testMinecarts()
	{
		config.set("useMinecarts", true);
		setupInventory(new Item(ItemID.COINS, 1000));
		testTransportLength(2, TransportType.MINECART);
	}

	@Test
	public void testLovakenjMinecartNetworkPaidBeforeQuest()
	{
		// Before The Forsaken Tower quest completion (varbit 7796 < 11),
		// Lovakengj minecart rides cost 20 coins
		config.set("useMinecarts", true);
		setupInventory(new Item(ItemID.COINS, 20));
		when(client.getVarbitValue(7796)).thenReturn(0);
		Map<Integer, Integer> varbits = new HashMap<>();
		varbits.put(7796, 0);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, varbits);

		/*
		 * Info:
		 * single_minecart_origin_locations * (number_of_minecart_destinations)
		 * - self_pairs_with_distance_0
		 *   1 * 12 - 1   // Arceuus (1 origin tile, 1 self-pair)
		 * + 2 * 12 - 1   // Farming Guild (2 origin tiles, 1 self-pair)
		 * + 2 * 12 - 1   // Hosidius South
		 * + 2 * 12 - 1   // Hosidius West
		 * + 2 * 12 - 1   // Kingstown
		 * + 1 * 12 - 1   // Kourend Woodland (1 origin tile, 1 self-pair)
		 * + 2 * 12 - 1   // Lovakengj
		 * + 2 * 12 - 1   // Mount Quidamortem
		 * + 1 * 12 - 1   // Northern Tundras (Wintertodt)
		 * + 2 * 12 - 1   // Port Piscarilius
		 * + 2 * 12 - 1   // Shayzien East
		 * + 2 * 12 - 1   // Shayzien West
		 * = 252 - 12 = 240
		 */
		assertEquals(240, countLovakenjMinecarts());
	}

	@Test
	public void testLovakenjMinecartNetworkFreeAfterQuest()
	{
		// After The Forsaken Tower quest completion (varbit 7796 = 11),
		// rides are free (no coins required)
		config.set("useMinecarts", true);
		setupInventory();
		Map<Integer, Integer> varbits = new HashMap<>();
		varbits.put(7796, 11);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, varbits);

		assertEquals(240, countLovakenjMinecarts());
	}

	@Test
	public void testLovakenjMinecartNetworkReverseNotUsableWithoutCoinsBeforeQuest()
	{
		// Before The Forsaken Tower completion (varbit 7796 < 11), reverse minecart travel
		// should still require payment and therefore not be a direct 2-step transport with 0 coins.
		config.set("useMinecarts", true);
		setupInventory();
		Map<Integer, Integer> varbits = new HashMap<>();
		varbits.put(7796, 0);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, varbits);

		int shayzienWest = WorldPointUtil.packWorldPoint(1415, 3577, 0);
		int arceuus = WorldPointUtil.packWorldPoint(1670, 3833, 0);

		assertScenarioMinimumPathLength("Lovakengj reverse minecart without coins", 3, shayzienWest, arceuus);
	}

	@Test
	public void testQuetzals()
	{
		config.set("useQuetzals", true);
		testTransportLength(2, TransportType.QUETZAL);
	}

	/**
	 * Tests that the Primio quetzal (Varrock ↔ Civitas) works correctly.
	 * This is a fixed route in transports.tsv, NOT part of the quetzal platform system.
	 */
	@Test
	public void testPrimioQuetzal()
	{
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		// Varrock Primio platform to Civitas
		int varrockPrimio = WorldPointUtil.packWorldPoint(3280, 3412, 0);
		int civitasPrimio = WorldPointUtil.packWorldPoint(1700, 3141, 0);

		assertEquals(2, calculatePathLength(varrockPrimio, civitasPrimio));

		// Civitas Primio platform to Varrock
		int civitasPrimioOrigin = WorldPointUtil.packWorldPoint(1703, 3140, 0);
		int varrockPrimioDest = WorldPointUtil.packWorldPoint(3280, 3412, 0);

		assertEquals(2, calculatePathLength(civitasPrimioOrigin, varrockPrimioDest));
	}

	/**
	 * Tests that when standing at a quetzal platform, the platform is used
	 * instead of the whistle, even when the whistle is available.
	 * The platform is free while the whistle has charges, so platform should be preferred.
	 */
	@Test
	public void testQuetzalPlatformPreferredOverWhistle()
	{
		config.set("useQuetzals", true);

		// Setup whistle in inventory
		setupInventory(new Item(29271, 1)); // Quetzal whistle

		// With whistle cost threshold, platform should be preferred
		config.set("costQuetzalWhistle", 10);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		// From Aldarin platform (1389, 2901) to Hunter Guild platform (1585, 3053)
		// Both are Renu destinations accessible by platform
		int aldarinPlatform = WorldPointUtil.packWorldPoint(1389, 2901, 0);
		int hunterGuild = WorldPointUtil.packWorldPoint(1585, 3053, 0);

		int pathLength = calculatePathLength(aldarinPlatform, hunterGuild);
		assertEquals("Platform should be used when standing at platform origin", 2, pathLength);
	}

	/**
	 * Tests that the whistle is NOT used when standing close to a platform.
	 * Walking to the nearby platform and flying is cheaper than using a whistle charge.
	 */
	@Test
	public void testWhistleNotUsedWhenNearPlatform()
	{
		config.set("useQuetzals", true);

		// Setup whistle in inventory
		setupInventory(new Item(29271, 1)); // Quetzal whistle

		// Even with zero additional whistle cost
		config.set("costQuetzalWhistle", 0);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		// Start 1 tile from Aldarin platform (1389, 2901), going to Hunter Guild (1585, 3053)
		// Platform path: walk 1 tile + 6 tick flight = cost 7, path length 3 (start, platform, dest)
		// Whistle path: 4 tick teleport + 0 additional = cost 4, path length 2 (start, dest)
		// Whistle is cheaper here, so it should be used with cost 0
		// But with cost > 0, platform should win
		int nearAldarinPlatform = WorldPointUtil.packWorldPoint(1390, 2901, 0); // 1 tile away
		int hunterGuild = WorldPointUtil.packWorldPoint(1585, 3053, 0);

		int pathLength = calculatePathLength(nearAldarinPlatform, hunterGuild);
		// With costQuetzalWhistle=0, whistle (cost 4) beats platform (cost 7), so path length = 2
		assertEquals("Whistle should be used when it's cheaper and has no extra cost", 2, pathLength);

		// Now with a higher whistle cost, platform should win
		config.set("costQuetzalWhistle", 10);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		pathLength = calculatePathLength(nearAldarinPlatform, hunterGuild);
		// Whistle cost: 4 + 10 = 14, Platform cost: 1 walk + 6 flight = 7
		// Platform wins, path = start -> platform -> dest = 3
		assertEquals("Platform should be used when whistle cost threshold makes it more expensive", 3, pathLength);
	}

	/**
	 * Tests that disabling quetzals via useQuetzals=false also disables the whistle,
	 * since both QUETZAL and QUETZAL_WHISTLE share the useQuetzals toggle.
	 */
	@Test
	public void testQuetzalDisabledDisablesWhistle()
	{
		config.set("useQuetzals", false);

		setupInventory(new Item(29271, 1)); // Quetzal whistle
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		// From Aldarin platform (1389, 2901) to Hunter Guild platform (1585, 3053)
		// With quetzals disabled, neither platform nor whistle should be used
		int aldarinPlatform = WorldPointUtil.packWorldPoint(1389, 2901, 0);
		int hunterGuild = WorldPointUtil.packWorldPoint(1585, 3053, 0);

		int pathLength = calculatePathLength(aldarinPlatform, hunterGuild);
		assertTrue("Without quetzals, path should be much longer than 2 (walking)", pathLength > 2);
	}

	/**
	 * Tests that the platform is used when the whistle item is not in inventory.
	 * Without the whistle item, only the platform route should be available.
	 */
	@Test
	public void testPlatformUsedWhenWhistleNotInInventory()
	{
		config.set("useQuetzals", true);

		// No whistle in inventory
		setupInventory(); // empty inventory
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		// From Aldarin platform (1389, 2901) to Hunter Guild platform (1585, 3053)
		int aldarinPlatform = WorldPointUtil.packWorldPoint(1389, 2901, 0);
		int hunterGuild = WorldPointUtil.packWorldPoint(1585, 3053, 0);

		int pathLength = calculatePathLength(aldarinPlatform, hunterGuild);
		assertEquals("Platform should be used when whistle is not in inventory", 2, pathLength);
	}

	/**
	 * Tests the cost boundary where the whistle differential tips the balance.
	 * From 1 tile away: platform compareCost = 1 walk + 6 flight = 7.
	 * Whistle base cost = 4 ticks, compareCost = 4 + differential.
	 * With differential=4: whistle compareCost=8 > platform=7, platform wins (path=3).
	 * With differential=2: whistle compareCost=6 < platform=7, whistle wins (path=2).
	 */
	@Test
	public void testQuetzalWhistleCostBoundary()
	{
		config.set("useQuetzals", true);

		setupInventory(new Item(29271, 1)); // Quetzal whistle
		int nearAldarinPlatform = WorldPointUtil.packWorldPoint(1390, 2901, 0); // 1 tile away
		int hunterGuild = WorldPointUtil.packWorldPoint(1585, 3053, 0);

		// Differential=4: whistle compareCost=8 > platform=7, platform should win
		config.set("costQuetzalWhistle", 4);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		int pathLength = calculatePathLength(nearAldarinPlatform, hunterGuild);
		assertEquals("Platform should win when whistle differential makes it more expensive", 3, pathLength);

		// Differential=2: whistle compareCost=6 < platform=7, whistle should win
		config.set("costQuetzalWhistle", 2);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		pathLength = calculatePathLength(nearAldarinPlatform, hunterGuild);
		assertEquals("Whistle should win when differential keeps it cheaper than platform", 2, pathLength);
	}

	/**
	 * Tests that the whistle works standalone from far away where no quetzal platform is nearby.
	 * This is the primary real-world use case: teleporting from a remote location to Varlamore.
	 * Uses Falador as the origin (far from any quetzal platform, including Primio near Varrock).
	 */
	@Test
	public void testWhistleUsedFromFarAway()
	{
		config.set("useQuetzals", true);

		setupInventory(new Item(29271, 1)); // Quetzal whistle
		// Zero differential so the whistle is clearly the cheapest option
		config.set("costQuetzalWhistle", 0);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		// From Falador center (2965, 3380) to Hunter Guild platform (1585, 3053)
		// No quetzal platform is near Falador; the Primio platform is at (3280, 3412) — over 300 tiles away
		int faladorCenter = WorldPointUtil.packWorldPoint(2965, 3380, 0);
		int hunterGuild = WorldPointUtil.packWorldPoint(1585, 3053, 0);

		int pathLength = calculatePathLength(faladorCenter, hunterGuild);
		// Whistle teleport (compareCost=4) is cheapest: path = start -> dest = 2
		assertEquals("Whistle should be used when far from any platform", 2, pathLength);
	}

	/**
	 * Issue #468: costConsumableTeleportationItems should penalise the Quetzal
	 * whistle as well as teleportation tabs, since both are consumable items.
	 * Without this fix the whistle bypassed the consumable-item threshold and could
	 * make a bank-detour route appear cheaper than a direct teleportation tab.
	 * <p>
	 * Verified via the Aldarin platform cost boundary: from 1 tile away the platform
	 * compareCost is 7 (1 walk + 6 flight). With costConsumableTeleportationItems=5
	 * the whistle's actual cost becomes 4+5=9, so the platform wins (path length 3).
	 * Before the fix the whistle paid no consumable penalty (cost 4) and won (path 2).
	 */
	@Test
	public void testConsumableCostPenaltyAppliedToQuetzalWhistle()
	{
		config.set("useQuetzals", true);
		config.set("costConsumableTeleportationItems", 5);
		config.set("costQuetzalWhistle", 0);
		setupInventory(new Item(29271, 1)); // Quetzal whistle
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		int nearAldarin = WorldPointUtil.packWorldPoint(1390, 2901, 0);
		int hunterGuild = WorldPointUtil.packWorldPoint(1585, 3053, 0);

		int pathLength = calculatePathLength(nearAldarin, hunterGuild);
		assertEquals(
			"Platform should win when costConsumableTeleportationItems tips the whistle past the platform cost",
			3, pathLength);
	}

	@Test
	public void testSpiritTrees()
	{
		config.set("useSpiritTrees", true);
		when(client.getVarbitValue(any(Integer.class))).thenReturn(20);
		testTransportLength(2, TransportType.SPIRIT_TREE);
	}

	@Test
	public void testTeleportationLevers()
	{
		config.set("useTeleportationLevers", true);
		testTransportLength(2, TransportType.TELEPORTATION_LEVER);
	}

	@Test
	public void testTeleportationMinigames()
	{
		config.set("useTeleportationMinigames", true);
		config.set("useTeleportationSpells", false);
		when(client.getVarbitValue(any(Integer.class))).thenReturn(0);
		when(client.getVarpValue(any(Integer.class))).thenReturn(0);
		testTransportLength(2,
			WorldPointUtil.packWorldPoint(3440, 3334, 0),  // Nature Spirit Grotto
			WorldPointUtil.packWorldPoint(2658, 3157, 0)); // Fishing Trawler
		testTransportLength(3,
			WorldPointUtil.packWorldPoint(3136, 3525, 0),  // In wilderness level 1
			WorldPointUtil.packWorldPoint(2658, 3157, 0)); // Fishing Trawler
	}

	@Test
	public void testMinigameTeleportCooldownUsesRefreshTime()
	{
		// These are the Nature Spirit Grotto start and Fishing Trawler destination used by the
		// existing testTeleportationMinigames fixture above.
		int fishingTrawlerStart = WorldPointUtil.packWorldPoint(3440, 3334, 0);
		int fishingTrawlerDestination = WorldPointUtil.packWorldPoint(2658, 3157, 0);

		setupConfigAtTimes(100000000L, 99999990L, 99999979);
		Pathfinder ready = runPathfinder(fishingTrawlerStart, fishingTrawlerDestination);
		assertTrue(usedTransportWithDisplayInfo(
			ready, TransportType.TELEPORTATION_MINIGAME, "Fishing Trawler Minigame Teleport"));

		setupConfigAtTimes(99999990L, 100000000L, 99999979);
		Pathfinder onCooldown = runPathfinder(fishingTrawlerStart, fishingTrawlerDestination);
		assertFalse(usedTransportWithDisplayInfo(
			onCooldown, TransportType.TELEPORTATION_MINIGAME, "Fishing Trawler Minigame Teleport"));
	}

	@Test
	public void testPickaxeNotUsedWithoutPickaxe()
	{
		// Ensure transports requiring a pickaxe are not included when the player has no pickaxe
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		assertFalse("No transports should be present that require a pickaxe", hasTransportWithRequiredItem(pathfinderConfig.getTransports(), ItemVariations.fromName("PICKAXE").getIds()));
	}

	@Test
	public void testPickaxeUsedWithPickaxe()
	{
		// Ensure transports requiring a pickaxe are included when the player has a pickaxe and sufficient mining level
		setupInventory(new Item(ItemID.BRONZE_PICKAXE, 1));
		setupConfig(QuestState.FINISHED, 50, TeleportationItem.NONE); // transport in data requires 50 Mining

		assertTrue("Transports requiring a pickaxe should be present",
			hasTransportWithRequiredItem(pathfinderConfig.getTransports(), ItemVariations.fromName("PICKAXE").getIds()));
	}

	@Test
	public void testAxeNotUsedWithoutAxe()
	{
		// Ensure transports requiring an axe are not included when the player has no axe
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		assertFalse("No transports should be present that require an axe", hasTransportWithRequiredItem(pathfinderConfig.getTransports(), ItemVariations.fromName("AXE").getIds()));
	}

	@Test
	public void testAxeUsedWithAxe()
	{
		// Ensure transports requiring an axe are included when the player has an axe
		setupInventory(new Item(ItemID.BRONZE_AXE, 1));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		assertTrue("Transports requiring an axe should be present",
			hasTransportWithRequiredItem(pathfinderConfig.getTransports(), ItemVariations.fromName("AXE").getIds()));
	}

	@Test
	public void testTeleportationPortals()
	{
		config.set("useTeleportationPortals", true);
		testTransportLength(2, TransportType.TELEPORTATION_PORTAL);
	}

	@Test
	public void testWildernessObelisks()
	{
		config.set("useWildernessObelisks", true);
		config.set("usePoh", true);
		config.set("usePohObelisk", true);
		testTransportLength(2, TransportType.WILDERNESS_OBELISK);
	}

	@Test
	public void testPohMountedItemSelectionChangesRoute()
	{
		// From Lumbridge to the Grand Exchange, a house tablet makes the POH exits viable:
		// Edgeville is the closest Glory exit; after Glory is disabled, Digsite is the best remaining exit.
		int grandExchange = WorldPointUtil.packWorldPoint(3164, 3487, 0);
		config.set("usePoh", true);
		config.set("pohNexusPortals", Set.of());
		config.set("pohJewelleryBoxTier", JewelleryBoxTier.NONE);
		config.set("pohMountedItems", Set.of(
			PohMountedItem.GLORY, PohMountedItem.DIGSITE_PENDANT));
		setupInventory(new Item(8013, 1));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		Pathfinder withGlory = runScenario(WorldPointUtil.packWorldPoint(3200, 3200, 0), grandExchange);
		assertTrue(withGlory.getResult().isReached());
		assertTrue(usedTransportWithDisplayInfo(withGlory, TransportType.TELEPORTATION_TABLET, "Teleport to House tablet"));
		assertTrue(usedTransportWithDisplayInfo(withGlory, TransportType.TELEPORTATION_BOX, "Edgeville"));

		config.set("pohMountedItems", Set.of(PohMountedItem.DIGSITE_PENDANT));
		pathfinderConfig.refresh();
		Pathfinder withoutGlory = runScenario(WorldPointUtil.packWorldPoint(3200, 3200, 0), grandExchange);
		assertTrue(withoutGlory.getResult().isReached());
		assertTrue(usedTransportWithDisplayInfo(withoutGlory, TransportType.TELEPORTATION_TABLET, "Teleport to House tablet"));
		assertFalse(usedTransportWithDisplayInfo(withoutGlory, TransportType.TELEPORTATION_BOX, "Edgeville"));
		assertTrue(usedTransportWithDisplayInfo(withoutGlory, TransportType.TELEPORTATION_BOX, "Digsite"));
	}

	// The house is one tile on the map, so without a walk cost the tablet + house spirit tree
	// route (19) would beat the Farming cape (21), although it is slower in the game.
	@Test
	public void testDirectTeleportBeatsHouseRouteOnceTheWalkThroughTheHouseIsCounted()
	{
		int start = WorldPointUtil.packWorldPoint(3222, 3218, 0);
		int farmingGuildBank = WorldPointUtil.packWorldPoint(1253, 3741, 0);
		config.set("useSpiritTrees", true);
		config.set("usePoh", true);
		config.set("usePohSpiritTree", true);
		config.set("pohNexusPortals", Set.of());
		config.set("pohMountedItems", Set.of());
		config.set("pohJewelleryBoxTier", JewelleryBoxTier.NONE);
		setupInventory(new Item(ItemID.POH_TABLET_TELEPORTTOHOUSE, 1));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);
		pathfinderConfig.setSpiritTreeService(SpiritTreeTestServices.withAvailable(Set.of("Farming Guild")));
		pathfinderConfig.refresh();

		Pathfinder throughHouse = runScenario(start, farmingGuildBank);
		assertTrue(throughHouse.getResult().isReached());
		assertTrue(usedTransportWithDisplayInfo(throughHouse, TransportType.SPIRIT_TREE, "Farming Guild"));
		assertEquals(27, throughHouse.getResult().getPathCost());

		setupInventory(new Item(ItemID.POH_TABLET_TELEPORTTOHOUSE, 1), new Item(ItemID.SKILLCAPE_FARMING, 1));
		pathfinderConfig.refresh();

		Pathfinder withCape = runScenario(start, farmingGuildBank);
		assertTrue(withCape.getResult().isReached());
		assertTrue(usedTransportWithDisplayInfo(withCape, TransportType.TELEPORTATION_ITEM, "Farming cape"));
		assertEquals(21, withCape.getResult().getPathCost());
	}

	// Issue #668: a transport's destination tile was marked visited the moment the
	// transport node was queued into the cost-ordered pending heap, so a cheaper
	// multi-hop route reaching the same tile later via another transport was pruned
	// before it could compete. This reproduces the issue's Lumbridge example: from
	// Evil Dave's basement to the Lumbridge cellar, a Teleport to house tablet plus
	// the POH Lumbridge Portal should beat the queued Lumbridge Home Teleport to the
	// shared destination tile 3221,3218,0.
	@Test
	public void testEnqueuedTeleportDoesNotClaimDestination()
	{
		config.set("usePoh", true);
		config.set("pohNexusPortals", Set.of(PohNexusPortal.LUMBRIDGE));
		config.set("pohJewelleryBoxTier", JewelleryBoxTier.NONE);
		config.set("pohMountedItems", Set.of());
		// The race is the point here, not the walk inside the house.
		config.set("costPohWalk", 0);
		// The expensive competing teleport must exist or the bug cannot reproduce.
		config.set("useTeleportationSpellsHome", true);
		setupInventory(new Item(ItemID.POH_TABLET_TELEPORTTOHOUSE, 1));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		int evilDavesBasement = WorldPointUtil.packWorldPoint(3080, 9892, 0);
		int lumbridgeCellar = WorldPointUtil.packWorldPoint(3218, 9617, 0);
		Pathfinder pathfinder = runScenario(evilDavesBasement, lumbridgeCellar);

		assertNotNull(pathfinder.getResult());
		assertTrue("path should reach the Lumbridge cellar",
			pathfinder.getResult().isReached());
		assertEquals("the tablet + portal chain should win over the ~24-tick home teleport",
			46, pathfinder.getResult().getPathCost());
		assertTrue("cheapest route should use the Teleport to House tablet",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_TABLET, "Teleport to House"));
		assertTrue("cheapest route should exit the POH through the Lumbridge Portal",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_PORTAL_POH, "Lumbridge Portal"));
		assertFalse("a queued Lumbridge Home Teleport must not shadow the cheaper tablet+portal chain",
			usedExclusiveTransportType(pathfinder, TransportType.TELEPORTATION_SPELL_HOME));
	}

	// Same race as above with banking enabled and an empty bank: bank-visit
	// transitions are transport-flagged nodes too, so they ride the same pending
	// heap and must not claim the shared destination at enqueue either.
	@Test
	public void testBankedEnqueuedTeleportDoesNotClaimDestination()
	{
		config.set("usePoh", true);
		config.set("pohNexusPortals", Set.of(PohNexusPortal.LUMBRIDGE));
		config.set("pohJewelleryBoxTier", JewelleryBoxTier.NONE);
		config.set("pohMountedItems", Set.of());
		config.set("costPohWalk", 0);
		config.set("useTeleportationSpellsHome", true);
		setupInventory(new Item(ItemID.POH_TABLET_TELEPORTTOHOUSE, 1));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY_AND_BANK);
		// Attach an empty bank after setupConfig; setupConfigWithBank would force usePoh off.
		// Bank items are in use, so the search visits banks although this one is empty.
		when(bank.getItems()).thenReturn(new Item[0]);
		pathfinderConfig.setItemStateService(itemState);
		itemState.onContainerChanged(net.runelite.api.gameval.InventoryID.BANK, bank);
		pathfinderConfig.refresh();

		int evilDavesBasement = WorldPointUtil.packWorldPoint(3080, 9892, 0);
		int lumbridgeCellar = WorldPointUtil.packWorldPoint(3218, 9617, 0);
		Pathfinder pathfinder = runScenario(evilDavesBasement, lumbridgeCellar);

		assertNotNull(pathfinder.getResult());
		assertTrue("path should reach the Lumbridge cellar",
			pathfinder.getResult().isReached());
		assertEquals("the tablet + portal chain should win over the ~24-tick home teleport",
			46, pathfinder.getResult().getPathCost());
		assertTrue("cheapest route should use the Teleport to House tablet",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_TABLET, "Teleport to House"));
		assertTrue("cheapest route should exit the POH through the Lumbridge Portal",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_PORTAL_POH, "Lumbridge Portal"));
		assertFalse("a queued Lumbridge Home Teleport must not shadow the cheaper tablet+portal chain",
			usedExclusiveTransportType(pathfinder, TransportType.TELEPORTATION_SPELL_HOME));
	}

	@Test
	public void testVarrockPalaceTrellisUsableWithGardenOfTranquillity()
	{
		testTransportLength(2,
			WorldPointUtil.packWorldPoint(3228, 3470, 0),
			WorldPointUtil.packWorldPoint(3228, 3472, 0));
		testTransportLength(2,
			WorldPointUtil.packWorldPoint(3228, 3472, 0),
			WorldPointUtil.packWorldPoint(3228, 3470, 0));
	}

	@Test
	public void testVarrockPalaceTrellisNotUsableWithoutGardenOfTranquillity()
	{
		setupConfig(QuestState.NOT_STARTED, 99, TeleportationItem.NONE);

		int south = WorldPointUtil.packWorldPoint(3228, 3470, 0);
		int north = WorldPointUtil.packWorldPoint(3228, 3472, 0);

		assertTrue("Varrock Palace trellis should not be directly usable without Garden of Tranquillity",
			calculatePathLength(south, north) > 2);
		assertTrue("Varrock Palace trellis should not be directly usable without Garden of Tranquillity",
			calculatePathLength(north, south) > 2);
	}

	@Test
	public void testAgilityShortcutAndTeleportItem()
	{
		config.set("useAgilityShortcuts", true);
		config.set("useTeleportationItems", TeleportationItem.ALL);
		// Draynor Manor to Champions Guild via several stepping stones, but
		// enabling Combat bracelet teleport should not prioritize over stepping stones
		// 5 tiles is using the stepping stones
		// ~40 tiles is using the combat bracelet teleport to Champions Guild
		// >100 tiles is walking around the river via Barbarian Village
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.ALL);
		assertScenarioPathLength("Draynor Manor stepping stones vs combat bracelet", 6,
			WorldPointUtil.packWorldPoint(3149, 3363, 0),
			WorldPointUtil.packWorldPoint(3154, 3363, 0));
	}

	@Test
	public void testChronicle()
	{
		// South of river south of Champions Guild to Chronicle teleport destination
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.ALL);
		assertEquals(2, calculatePathLength(
			WorldPointUtil.packWorldPoint(3199, 3336, 0),
			WorldPointUtil.packWorldPoint(3200, 3355, 0)));
	}

	@Test
	public void testVarrockTeleport()
	{
		// Test that Varrock Teleport is used when it's cheaper than walking
		config.set("useTeleportationSpells", true);

		// Test 1: Without magic level (can't cast spell) - should walk
		setupConfig(QuestState.FINISHED, 1, TeleportationItem.NONE);
		assertScenarioPathLength("Varrock teleport too low magic level", 4,
			WorldPointUtil.packWorldPoint(3216, 3424, 0),
			WorldPointUtil.packWorldPoint(3213, 3424, 0));

		// Test 2: With magic level and runes, starting far enough that teleport is cheaper
		setupInventory(
			new Item(ItemID.LAWRUNE, 1),
			new Item(ItemID.AIRRUNE, 3),
			new Item(ItemID.FIRERUNE, 1));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		// Starting 10 tiles away - teleport (4 ticks) is definitely cheaper than walking (10 ticks)
		assertScenarioPathLength("Varrock teleport with runes and magic level", 2,
			WorldPointUtil.packWorldPoint(3223, 3424, 0),
			WorldPointUtil.packWorldPoint(3213, 3424, 0));
	}

	@Test
	public void testMusicCapeRequiresAllNonHolidayTracks()
	{
		setupMusicDatabase();
		setupInventory(new Item(ItemID.MUSIC_CAPE, 1));
		setupEquipment();
		// A holiday unlock cannot replace the missing required track.
		when(client.getIntStack()).thenReturn(new int[]{1});
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);
		assertFalse(hasUsableTeleport("Music cape: Falo the Bard"));

		// The required unlock uses bit 31 of the music varplayer.
		when(client.getIntStack()).thenReturn(new int[]{Integer.MIN_VALUE});
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);
		assertTrue(hasUsableTeleport("Music cape: Falo the Bard"));

		when(client.getIntStack()).thenReturn(new int[]{0});
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.UNLOCKED);
		assertFalse(hasUsableTeleport("Music cape: Falo the Bard"));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.ALL);
		assertTrue(hasUsableTeleport("Music cape: Falo the Bard"));

		verify(client, atLeastOnce()).runScript(PlayerStateSource.GET_MUSIC_VARP, 7);
	}

	@Test
	public void testBankedMusicCapeRequiresAllNonHolidayTracks()
	{
		setupMusicDatabase();
		setupInventory();
		setupEquipment();
		when(client.getIntStack()).thenReturn(new int[]{0});
		setupConfigWithBank(QuestState.FINISHED, TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.MUSIC_CAPE_TRIMMED, 1));
		assertFalse(hasUsableTeleport("Music cape: Falo the Bard", BankVisitState.BANKED));

		when(client.getIntStack()).thenReturn(new int[]{Integer.MIN_VALUE});
		setupConfigWithBank(QuestState.FINISHED, TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.MUSIC_CAPE_TRIMMED, 1));
		assertTrue(hasUsableTeleport("Music cape: Falo the Bard", BankVisitState.BANKED));

		verify(client, atLeastOnce()).runScript(PlayerStateSource.GET_MUSIC_VARP, 7);
	}

	@Test
	public void testMusicCapeFailsClosedWithoutMusicData()
	{
		setupInventory(new Item(ItemID.MUSIC_CAPE, 1));
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);
		assertFalse(hasUsableTeleport("Music cape: Falo the Bard"));

		setupMusicDatabase();
		// Out of range: indexes are one-based
		when(client.getDBTableField(1, DBTableID.Music.COL_VARIABLE, 0)).thenReturn(new Object[]{0});
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);
		assertFalse(hasUsableTeleport("Music cape: Falo the Bard"));

		verify(client, never()).runScript(PlayerStateSource.GET_MUSIC_VARP, 0);
	}

	private void setupMusicDatabase()
	{
		when(client.getDBTableRows(DBTableID.Music.ID)).thenReturn(Arrays.asList(1, 2, 3, 4, 5));
		for (int row = 1; row <= 5; row++)
		{
			when(client.getDBTableField(row, DBTableID.Music.COL_RELEASE_TYPE, 0))
				.thenReturn(new Object[]{row == 5 ? 0 : 1});
			when(client.getDBTableField(row, DBTableID.Music.COL_HIDDEN, 0))
				.thenReturn(new Object[]{row == 4 ? 1 : 0});
			when(client.getDBTableField(row, DBTableID.Music.COL_HOLIDAY, 0))
				.thenReturn(new Object[]{row == 3 ? 1 : -1});
			when(client.getDBTableField(row, DBTableID.Music.COL_AUTOMATIC_UNLOCK, 0))
				.thenReturn(new Object[]{row == 2 ? 1 : 0});
			when(client.getDBTableField(row, DBTableID.Music.COL_VARIABLE, 0))
				.thenReturn(new Object[]{7});
			when(client.getDBTableField(row, DBTableID.Music.COL_VARIABLE, 1))
				.thenReturn(new Object[]{row == 1 ? 31 : 0});
		}
	}

	@Test
	public void testQuestCapeTeleportRequiresCapeAndCompletedQuests()
	{
		setupQuestPointDatabase(343);
		setupInventory(new Item(ItemID.SKILLCAPE_QP, 1));
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);
		assertTrue("Quest cape in inventory with all quests finished should be usable",
			hasUsableTeleport("Quest point cape: Legends' Guild"));

		setupQuestPointDatabase(342);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);
		assertFalse("Quest cape should not teleport when quests are incomplete",
			hasUsableTeleport("Quest point cape: Legends' Guild"));
	}

	@Test
	public void testQuestCapeInBankRequiresCompletedQuests()
	{
		setupQuestPointDatabase(343);
		setupInventory();
		setupEquipment();
		setupConfigWithBank(QuestState.FINISHED, TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.SKILLCAPE_QP, 1));
		assertTrue("Quest cape in bank with all quests finished should be usable after banking",
			hasUsableTeleport("Quest point cape: Legends' Guild", BankVisitState.BANKED));

		setupQuestPointDatabase(342);
		setupConfigWithBank(QuestState.FINISHED, TeleportationItem.INVENTORY_AND_BANK,
			new Item(ItemID.SKILLCAPE_QP, 1));
		assertFalse("Quest cape in bank should not be suggested when quests are incomplete",
			hasUsableTeleport("Quest point cape: Legends' Guild", BankVisitState.BANKED));
	}

	@Test
	public void testFaladorTeleportWithMistStaff()
	{
		config.set("useTeleportationSpells", true);
		setupInventory(
			new Item(ItemID.MIST_BATTLESTAFF, 1),
			new Item(ItemID.LAWRUNE, 1));
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		assertTrue("Mist battlestaff should supply both air and water for Falador Teleport",
			hasUsableTeleport("Falador Teleport"));
	}

	@Test
	public void testHouseTeleportWithDustStaff()
	{
		config.set("useTeleportationSpells", true);
		config.set("useTeleportationSpellsHome", true);
		setupInventory(
			new Item(ItemID.DUST_BATTLESTAFF, 1),
			new Item(ItemID.LAWRUNE, 1));
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		assertTrue("Dust battlestaff should supply both air and earth for Teleport to House",
			hasUsableTeleport("Teleport to House") || hasUsableTeleport("Teleport to House (Inside)"));
	}

	@Test
	public void testWildernessRouteWithoutTeleportsWalksOut()
	{
		int deepWilderness = WorldPointUtil.packWorldPoint(3340, 3828, 0);
		int grandExchange = WorldPointUtil.packWorldPoint(3158, 3509, 0);

		config.set("useAgilityShortcuts", true);
		setupInventory();
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		Pathfinder pathfinder = runScenario(deepWilderness, grandExchange);

		assertFalse("No teleportation item should be used when none are available",
			usedTransportType(pathfinder, TransportType.TELEPORTATION_ITEM));
		assertFalse("No teleportation spell should be used when none are available",
			usedTransportType(pathfinder, TransportType.TELEPORTATION_SPELL));
		assertTrue("Walking route should still reach the destination", pathfinder.getResult().isReached());

		// The Wilderness Ditch is walked, so its two middle tiles are in the path
		assertEquals(330, pathfinder.getPath().size());
	}

	@Test
	public void testWildernessRouteUsesGloryAfterLeavingLevel30()
	{
		int deepWilderness = WorldPointUtil.packWorldPoint(3340, 3828, 0);
		int grandExchange = WorldPointUtil.packWorldPoint(3158, 3509, 0);

		config.set("useAgilityShortcuts", true);

		setupInventory(new Item(ItemID.AMULET_OF_GLORY_6, 1));
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);
		Pathfinder withGlory = runScenario(deepWilderness, grandExchange);

		assertTrue("Charged glory should be used once the route reaches a legal wilderness level",
			usedTransportWithDisplayInfo(withGlory, TransportType.TELEPORTATION_ITEM, "Amulet of glory"));

		assertEquals(139, withGlory.getPath().size());
	}

	@Test
	public void testWildernessRouteUsesGrandExchangeVarrockTeleportAfterLeavingLevel20()
	{
		int deepWilderness = WorldPointUtil.packWorldPoint(3340, 3828, 0);
		int grandExchange = WorldPointUtil.packWorldPoint(3158, 3509, 0);
		Map<Integer, Integer> varbits = new HashMap<>();
		varbits.put(VarbitID.VARROCK_DIARY_MEDIUM_COMPLETE, 1); // Grand Exchange teleport unlocked

		config.set("useAgilityShortcuts", true);
		setupInventory(
			new Item(ItemID.LAWRUNE, 1),
			new Item(ItemID.AIRRUNE, 3),
			new Item(ItemID.FIRERUNE, 1));
		setupEquipment();
		config.set("useTeleportationSpells", true);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, varbits);
		Pathfinder withVarrockTeleport = runScenario(deepWilderness, grandExchange);

		assertEquals(181, withVarrockTeleport.getPath().size());
		assertTrue("GE Varrock Teleport should be used on the route to Grand Exchange",
			usedTransportWithDisplayInfo(withVarrockTeleport, TransportType.TELEPORTATION_SPELL, "Varrock Teleport: Grand Exchange"));
	}

	@Test
	public void penguinSuitLeadsThroughLarryThenTheAvalanche()
	{
		int rellekkaDock = WorldPointUtil.packWorldPoint(2707, 3735, 0);
		int rellekkaLanding = WorldPointUtil.packWorldPoint(2706, 3735, 0);
		int larry = WorldPointUtil.packWorldPoint(2670, 3987, 1);
		int avalanche = WorldPointUtil.packWorldPoint(2637, 4011, 1);
		int hall = WorldPointUtil.packWorldPoint(2658, 10371, 0);
		int pingAndPong = WorldPointUtil.packWorldPoint(2671, 10396, 0);
		config.set("useBoats", true);

		setupInventory(new Item(ItemID.PENG_SUIT_UNWOUND, 1));
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, Map.of(VarbitID.PENG_TRANSMOG, 0));
		Pathfinder carried = runScenario(rellekkaDock, pingAndPong);
		assertTrue(carried.getResult().isReached());
		assertTrue(usesStep(carried, larry, hall));

		// The suit leaves the inventory while it is worn
		setupInventory();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, Map.of(VarbitID.PENG_TRANSMOG, 1));
		Pathfinder worn = runScenario(larry, pingAndPong);
		assertTrue(worn.getResult().isReached());
		assertTrue(usesStep(worn, avalanche, hall));
		// The boat doesn't take penguins, so the suit comes off at Larry first
		assertTrue(usesStep(runScenario(pingAndPong, rellekkaDock), larry, rellekkaLanding));

		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, Map.of(VarbitID.PENG_TRANSMOG, 0));
		Pathfinder home = runScenario(larry, rellekkaDock);
		assertTrue(home.getResult().isReached());
		assertFalse(usesStep(home, larry, rellekkaLanding));
		assertFalse("no suit", runScenario(larry, pingAndPong).getResult().isReached());
	}

	private static boolean usesStep(Pathfinder pathfinder, int origin, int destination)
	{
		List<PathStep> path = pathfinder.getPath();
		return IntStream.range(1, path.size()).anyMatch(i ->
			path.get(i - 1).getPackedPosition() == origin && path.get(i).getPackedPosition() == destination);
	}

	@Test
	public void spellbookSwapTeleportsFollowTheConfigKey()
	{
		Map<Integer, Integer> varbits = new HashMap<>();
		varbits.put(VarbitID.SPELLBOOK, 2); // Lunar
		setupInventory(
			new Item(ItemID.ASTRALRUNE, 3),
			new Item(ItemID.COSMICRUNE, 2),
			new Item(ItemID.LAWRUNE, 2),
			new Item(ItemID.AIRRUNE, 3),
			new Item(ItemID.FIRERUNE, 1));
		setupEquipment();
		config.set("useTeleportationSpells", true);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, varbits);
		assertTrue(hasUsableTeleport("Spellbook Swap (Standard): Varrock Teleport"));
		assertFalse("the standard spell needs the standard spellbook", hasUsableTeleport("Varrock Teleport"));

		config.set("useSpellbookSwap", false);
		pathfinderConfig.refresh();
		assertFalse(hasUsableTeleport("Spellbook Swap (Standard): Varrock Teleport"));
	}

	@Test
	public void testWildernessRouteWithGloryAndRunesDoesNotUseSpellTooEarly()
	{
		// At this start point the route should use glory first because it becomes legal earlier and is closer to the eventual goal.
		int deepWilderness = WorldPointUtil.packWorldPoint(3340, 3828, 0);
		int grandExchange = WorldPointUtil.packWorldPoint(3158, 3509, 0);
		Map<Integer, Integer> varbits = new HashMap<>();
		varbits.put(VarbitID.VARROCK_DIARY_MEDIUM_COMPLETE, 1); // Grand Exchange teleport unlocked

		config.set("useAgilityShortcuts", true);
		config.set("useTeleportationSpells", true);
		setupInventory(
			new Item(ItemID.AMULET_OF_GLORY_6, 1),
			new Item(ItemID.LAWRUNE, 1),
			new Item(ItemID.AIRRUNE, 3),
			new Item(ItemID.FIRERUNE, 1));
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY, varbits);

		Pathfinder pathfinder = runScenario(deepWilderness, grandExchange);

		assertEquals(102, pathfinder.getPath().size());
		assertTrue("Glory should be used when both glory and GE runes are available but the spell is still wilderness-locked",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_ITEM, "Amulet of glory"));
	}

	@Test
	public void testRespawnTeleportPrifddinasGatedOnConfigOption()
	{
		// The respawn point defaults to Lumbridge.
		int prifddinasRespawn = WorldPointUtil.packWorldPoint(3265, 6077, 0);
		int lumbridgeRespawn = WorldPointUtil.packWorldPoint(3221, 3218, 0);
		Map<Integer, Integer> varbits = new HashMap<>();
		varbits.put(4070, 3); // Arceuus spellbook

		setupInventory(new Item(ItemID.LAWRUNE, 1), new Item(ItemID.SOULRUNE, 1));
		config.set("useTeleportationSpells", true);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, varbits);

		assertTrue("Lumbridge Respawn Teleport should be usable with the default respawn point",
			hasUsableTeleportTo(lumbridgeRespawn));
		assertFalse("Prifddinas Respawn Teleport should stay gated without the config option",
			hasUsableTeleportTo(prifddinasRespawn));
	}

	@Test
	public void testRespawnTeleportPrifddinasConfigSuppressesLumbridgeDefault()
	{
		int prifddinasRespawn = WorldPointUtil.packWorldPoint(3265, 6077, 0);
		int lumbridgeRespawn = WorldPointUtil.packWorldPoint(3221, 3218, 0);
		Map<Integer, Integer> varbits = new HashMap<>();
		varbits.put(4070, 3); // Arceuus spellbook

		config.set("respawnPoint", RespawnPoint.PRIFDDINAS);
		setupInventory(new Item(ItemID.LAWRUNE, 1), new Item(ItemID.SOULRUNE, 1));
		config.set("useTeleportationSpells", true);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE, varbits);

		assertTrue("Prifddinas Respawn Teleport should be usable with the config option set",
			hasUsableTeleportTo(prifddinasRespawn));
		assertFalse("Lumbridge Respawn Teleport should be suppressed when the respawn is Prifddinas",
			hasUsableTeleportTo(lumbridgeRespawn));
	}

	@Test
	public void testRespawnPortalPrifddinasGatedOnConfigOption()
	{
		int prifddinasRespawn = WorldPointUtil.packWorldPoint(3265, 6077, 0);
		int lumbridgeRespawn = WorldPointUtil.packWorldPoint(3221, 3218, 0);
		int pohOrigin = WorldPointUtil.packWorldPoint(1858, 7051, 0);

		config.set("usePoh", true);
		config.set("pohNexusPortals", Set.of(PohNexusPortal.RESPAWN));
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		PrimitiveIntHashMap<Transport[]> transports = pathfinderConfig.getTransports();
		assertTrue("Lumbridge respawn portal should be usable with the default respawn point",
			hasTransportTo(transports, pohOrigin, lumbridgeRespawn));
		assertFalse("Prifddinas respawn portal should stay gated without the config option",
			hasTransportTo(transports, pohOrigin, prifddinasRespawn));
	}

	@Test
	public void testMosLeHarmlessSteppingStonesStayOutOfTheSea()
	{
		// The stones (3810,3050 and 3810,3055) stand in open water, which the collision map
		// leaves walkable. Landing on a water tile between them would connect the search to
		// about a million tiles of sea, so the crossing goes straight from shore to island.
		int shore = WorldPointUtil.packWorldPoint(3810, 3048, 0);
		int island = WorldPointUtil.packWorldPoint(3811, 3056, 0);

		config.set("useAgilityShortcuts", true);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		PrimitiveIntHashMap<Transport[]> transports = pathfinderConfig.getTransports();
		assertTrue("Stepping stones should cross from Mos Le'Harmless to the island",
			hasTransportTo(transports, shore, island));
		assertTrue("Stepping stones should cross from the island to Mos Le'Harmless",
			hasTransportTo(transports, island, shore));
		for (int y = 3049; y <= 3055; y++)
		{
			for (int x = 3810; x <= 3811; x++)
			{
				int water = WorldPointUtil.packWorldPoint(x, y, 0);
				assertNull("No transport may start in the water at " + x + "," + y, transports.get(water));
				assertFalse("No transport may land in the water at " + x + "," + y,
					hasTransportTo(transports, shore, water) || hasTransportTo(transports, island, water));
			}
		}
	}

	private boolean hasUsableTeleportTo(int packedDestination)
	{
		for (Transport transport : pathfinderConfig.getUsableTeleports(BankVisitState.CARRIED))
		{
			if (transport.getDestination() == packedDestination
				&& transport.hasDisplayInfo("Respawn"))
			{
				return true;
			}
		}
		return false;
	}

	private boolean hasTransportTo(PrimitiveIntHashMap<Transport[]> transports, int origin, int packedDestination)
	{
		Transport[] transportsFromOrigin = transports.get(origin);
		if (transportsFromOrigin == null)
		{
			return false;
		}
		for (Transport transport : transportsFromOrigin)
		{
			if (transport.getDestination() == packedDestination)
			{
				return true;
			}
		}
		return false;
	}

	@Test
	public void testAvoidWildernessSuppressesBurningAmuletRoute()
	{
		int origin = WorldPointUtil.packWorldPoint(2485, 3080, 0);
		int destination = WorldPointUtil.packWorldPoint(3087, 3492, 0);

		config.set("avoidWilderness", true);
		setupInventory(new Item(ItemID.BURNING_AMULET_5, 1));
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		Pathfinder pathfinder = assertScenarioPathLengthAndGet(
			"Wizards' Guild -> Edgeville with burning amulet and avoid wilderness",
			876,
			origin,
			destination);

		assertTrue("Route should still reach the destination while avoiding wilderness", pathfinder.getResult().isReached());
		assertFalse("Burning amulet should not be used when avoid wilderness is enabled",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_ITEM, "Burning amulet"));
		assertFalse("Ardougne lever should not be used when avoid wilderness is enabled",
			usedTransportType(pathfinder, TransportType.TELEPORTATION_LEVER));
	}

	@Test
	public void testArdougneLeverNotUsedWithoutSlashItem()
	{
		int origin = WorldPointUtil.packWorldPoint(2485, 3080, 0);
		int destination = WorldPointUtil.packWorldPoint(3087, 3492, 0);

		config.set("avoidWilderness", false);
		config.set("useTeleportationLevers", true);
		setupInventory();
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		Pathfinder pathfinder = assertScenarioPathLengthAndGet(
			"Wizards' Guild -> Edgeville with no items and wilderness allowed",
			876,
			origin,
			destination);

		assertTrue("Route should still reach the destination when wilderness is allowed", pathfinder.getResult().isReached());
		assertFalse("Ardougne lever lands inside a web-fenced compound and should not be used without a slash item",
			usedTransportType(pathfinder, TransportType.TELEPORTATION_LEVER));
	}

	@Test
	public void testBurningAmuletRouteAllowedWhenNotAvoidingWilderness()
	{
		int origin = WorldPointUtil.packWorldPoint(2485, 3080, 0);
		int destination = WorldPointUtil.packWorldPoint(3087, 3492, 0);

		config.set("avoidWilderness", false);
		setupInventory(new Item(ItemID.BURNING_AMULET_5, 1));
		setupEquipment();
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.INVENTORY);

		Pathfinder pathfinder = assertScenarioPathLengthAndGet(
			"Wizards' Guild -> Edgeville with burning amulet and wilderness allowed",
			// The Wilderness Ditch is walked, so its two middle tiles are in the path
			164,
			origin,
			destination);

		assertTrue("Route should reach the destination when wilderness is allowed", pathfinder.getResult().isReached());
		assertTrue("Burning amulet should be used when wilderness is allowed",
			usedTransportWithDisplayInfo(pathfinder, TransportType.TELEPORTATION_ITEM, "Burning amulet"));
	}

	@Test
	public void testCaves()
	{
		// Eadgar's Cave
		testTransportLength(2,
			WorldPointUtil.packWorldPoint(2892, 3671, 0),
			WorldPointUtil.packWorldPoint(2893, 10074, 2));
		testTransportLength(2,
			WorldPointUtil.packWorldPoint(2893, 3671, 0),
			WorldPointUtil.packWorldPoint(2893, 10074, 2));
		testTransportLength(2,
			WorldPointUtil.packWorldPoint(2894, 3671, 0),
			WorldPointUtil.packWorldPoint(2893, 10074, 2));
		testTransportLength(2,
			WorldPointUtil.packWorldPoint(2895, 3672, 0),
			WorldPointUtil.packWorldPoint(2893, 10074, 2));
		testTransportLength(2,
			WorldPointUtil.packWorldPoint(2892, 10074, 2),
			WorldPointUtil.packWorldPoint(2893, 3671, 0));
		testTransportLength(2,
			WorldPointUtil.packWorldPoint(2893, 10074, 2),
			WorldPointUtil.packWorldPoint(2893, 3671, 0));
		testTransportLength(2,
			WorldPointUtil.packWorldPoint(2894, 10074, 2),
			WorldPointUtil.packWorldPoint(2893, 3671, 0));
	}

	@Test
	public void testPathViaOtherPlane()
	{
		// Shortest path from east to west Keldagrim is via the first floor
		// of the Keldagrim Palace, and not via the bridge to the north
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		assertScenarioPathLength("Keldagrim east -> west via other plane", 64,
			WorldPointUtil.packWorldPoint(2894, 10199, 0),
			WorldPointUtil.packWorldPoint(2864, 10199, 0));

		assertScenarioPathLength("Keldagrim west -> east via other plane", 64,
			WorldPointUtil.packWorldPoint(2864, 10199, 0),
			WorldPointUtil.packWorldPoint(2894, 10199, 0));
	}

	@Test
	public void testImpossibleCharterShips()
	{
		// Shortest path for impossible charter ships has length 3 and goes
		// via an intermediate charter ship and not directly with length 2
		config.set("useCharterShips", true);
		setupInventory(new Item(ItemID.COINS, 1000000));

		setupConfig(QuestState.FINISHED, 99, TeleportationItem.ALL);
		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(1455, 2968, 0), // Aldarin
			WorldPointUtil.packWorldPoint(1514, 2971, 0)); // Sunset Coast
		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(1514, 2971, 0), // Sunset Coast
			WorldPointUtil.packWorldPoint(1455, 2968, 0)); // Aldarin

		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(3702, 3503, 0), // Port Phasmatys
			WorldPointUtil.packWorldPoint(3671, 2931, 0)); // Mos Le'Harmless
		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(3671, 2931, 0), // Mos Le'Harmless
			WorldPointUtil.packWorldPoint(3702, 3503, 0)); // Port Phasmatys

		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(1808, 3679, 0), // Port Piscarilius
			WorldPointUtil.packWorldPoint(1496, 3403, 0)); // Land's End
		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(1496, 3403, 0), // Land's End
			WorldPointUtil.packWorldPoint(1808, 3679, 0)); // Port Piscarilius

		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(3038, 3192, 0), // Port Sarim
			WorldPointUtil.packWorldPoint(1496, 3403, 0)); // Land's End
		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(1496, 3403, 0), // Land's End
			WorldPointUtil.packWorldPoint(3038, 3192, 0)); // Port Sarim

		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(3038, 3192, 0), // Port Sarim
			WorldPointUtil.packWorldPoint(2954, 3158, 0)); // Musa Point
		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(2954, 3158, 0), // Musa Point
			WorldPointUtil.packWorldPoint(3038, 3192, 0)); // Port Sarim

		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(3038, 3192, 0), // Port Sarim
			WorldPointUtil.packWorldPoint(1808, 3679, 0)); // Port Piscarilius
		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(1808, 3679, 0), // Port Piscarilius
			WorldPointUtil.packWorldPoint(3038, 3192, 0)); // Port Sarim

		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(3058, 2975, 0), // The Pandemonium
			WorldPointUtil.packWorldPoint(2954, 3158, 0)); // Musa Point

		testTransportMinimumLength(3,
			WorldPointUtil.packWorldPoint(3058, 2975, 0), // The Pandemonium
			WorldPointUtil.packWorldPoint(3038, 3192, 0)); // Port Sarim
	}

	@Test
	public void testLumbridgeDesertSteppingStoneCannotCrossOcean()
	{
		config.set("useAgilityShortcuts", true);
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		Pathfinder pathfinder = runPathfinder(
			WorldPointUtil.packWorldPoint(3212, 3137, 0),
			WorldPointUtil.packWorldPoint(3214, 3132, 0));

		assertFalse("Stepping stone must not connect ocean tiles", pathfinder.getResult().isReached());
	}

	@Test
	public void testTransportItems()
	{
		// Varrock Teleport
		TransportItems actual = null;
		for (Transport transport : transports.get(Transport.UNDEFINED_ORIGIN))
		{
			if ("Varrock Teleport".equals(transport.getDisplayInfo()))
			{
				actual = transport.getItemRequirements();
				break;
			}
		}
		TransportItems expected;
		if (actual != null)
		{
			expected = ItemRows.of(
				new int[][]{
					ItemVariations.fromName("AIR_RUNE").getIds(),
					ItemVariations.fromName("FIRE_RUNE").getIds(),
					ItemVariations.fromName("LAW_RUNE").getIds()},
				new int[][]{
					ItemVariations.fromName("STAFF_OF_AIR").getIds(),
					ItemVariations.fromName("STAFF_OF_FIRE").getIds(), null},
				new int[][]{null, ItemVariations.fromName("TOME_OF_FIRE").getIds(), null},
				new int[]{3, 1, 1});
			assertEquals(expected, actual);
		}

		// Trollheim Teleport
		actual = null;
		for (Transport transport : transports.get(Transport.UNDEFINED_ORIGIN))
		{
			if ("Trollheim Teleport".equals(transport.getDisplayInfo()))
			{
				actual = transport.getItemRequirements();
				break;
			}
		}
		if (actual != null)
		{
			expected = ItemRows.of(
				new int[][]{
					ItemVariations.fromName("FIRE_RUNE").getIds(),
					ItemVariations.fromName("LAW_RUNE").getIds()},
				new int[][]{
					ItemVariations.fromName("STAFF_OF_FIRE").getIds(),
					null},
				new int[][]{
					ItemVariations.fromName("TOME_OF_FIRE").getIds(),
					null},
				new int[]{2, 2});
			assertEquals(expected, actual);
		}
	}

	// Setup a configuration with
	// * A fixed QuestState for all quests
	// * A fixed skill level for all skills
	// * A toggle about wheher to use teleportation items.
	private void setupConfig(QuestState questState, int skillLevel, TeleportationItem useTeleportationItems)
	{
		// NOTE: Not mocked since PathfinderConfig is repeatedly queried in the hot loop.
		pathfinderConfig = new TestPathfinderConfig(
			client,
			config,
			questState,
			true,  // Ignore Varbit checks
			true  // Ignore Varplayer checks
		);

		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(skillLevel);
		config.set("useTeleportationItems", useTeleportationItems);

		pathfinderConfig.refresh();
	}

	private void setupConfigAtTimes(long refreshTimeMinutes, long laterTimeMinutes, int storedTimestamp)
	{
		pathfinderConfig = new ChangingTimePathfinderConfig(
			client, config, QuestState.FINISHED, false, false, refreshTimeMinutes, laterTimeMinutes);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(99);
		when(client.getTotalLevel()).thenReturn(2376);
		when(client.getVarbitValue(any(Integer.class))).thenReturn(0);
		when(client.getVarpValue(any(Integer.class))).thenReturn(0);
		when(client.getVarpValue(888)).thenReturn(storedTimestamp);
		config.set("calculationCutoff", 500);
		config.set("useTeleportationMinigames", true);
		config.set("useTeleportationSpells", false);
		config.set("useTeleportationItems", TeleportationItem.NONE);

		pathfinderConfig.refresh();
	}

	// Setup a configuration with
	// * A fixed QuestState for all quests
	// * A fixed skill level for all skills
	// * A toggle about wheher to use teleportation items.
	// * Fixed set of varbit values
	private void setupConfig(QuestState questState, int skillLevel, TeleportationItem useTeleportationItems, Map<Integer, Integer> varbitValues)
	{
		// NOTE: Not mocked since PathfinderConfig is repeatedly queried in the hot loop.
		pathfinderConfig = new TestPathfinderConfig(
			client, config,
			questState,
			false,  // Use proper varbit checking
			true  // Ignore varplayer checks
		);

		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(skillLevel);
		config.set("useTeleportationItems", useTeleportationItems);
		for (Map.Entry<Integer, Integer> entry : varbitValues.entrySet())
		{
			when(client.getVarbitValue(entry.getKey())).thenReturn(entry.getValue());
		}

		pathfinderConfig.refresh();
	}

	private void setupInventory(Item... items)
	{
		doReturn(inventory).when(client).getItemContainer(InventoryID.INV);
		doReturn(items).when(inventory).getItems();
	}

	private void setupQuestPointDatabase(int currentQuestPoints)
	{
		when(client.getDBTableRows(DBTableID.Quest.ID)).thenReturn(Arrays.asList(1, 2, 3));
		when(client.getDBTableField(1, DBTableID.Quest.COL_RELEASE_TYPE, 0)).thenReturn(new Object[]{1});
		when(client.getDBTableField(2, DBTableID.Quest.COL_RELEASE_TYPE, 0)).thenReturn(new Object[]{1});
		when(client.getDBTableField(3, DBTableID.Quest.COL_RELEASE_TYPE, 0)).thenReturn(new Object[]{0});
		when(client.getDBTableField(1, DBTableID.Quest.COL_QUESTPOINTS_OVERRIDE, 0)).thenReturn(new Object[]{300});
		when(client.getDBTableField(2, DBTableID.Quest.COL_QUESTPOINTS_OVERRIDE, 0)).thenReturn(new Object[]{43});
		when(client.getDBTableField(3, DBTableID.Quest.COL_QUESTPOINTS_OVERRIDE, 0)).thenReturn(new Object[]{4});
		when(client.getVarpValue(VarPlayerID.QP)).thenReturn(currentQuestPoints);
	}

	private void setupEquipment(Item... items)
	{
		doReturn(equipment).when(client).getItemContainer(InventoryID.WORN);
		doReturn(items).when(equipment).getItems();
	}

	private void testTransportLength(int expectedLength, int origin, int destination)
	{
		testTransportLength(expectedLength, origin, destination, TeleportationItem.NONE, 99);
	}

	private void testTransportLength(
		int expectedLength,
		int origin,
		int destination,
		TeleportationItem useTeleportationItems,
		int skillLevel)
	{
		setupConfig(QuestState.FINISHED, skillLevel, useTeleportationItems);
		assertEquals(expectedLength, calculatePathLength(origin, destination));
		System.out.println("Successfully completed transport length test from " +
			"(" + WorldPointUtil.unpackWorldX(origin) +
			", " + WorldPointUtil.unpackWorldY(origin) +
			", " + WorldPointUtil.unpackWorldPlane(origin) + ") to " +
			"(" + WorldPointUtil.unpackWorldX(destination) +
			", " + WorldPointUtil.unpackWorldY(destination) +
			", " + WorldPointUtil.unpackWorldPlane(destination) + ")");
	}

	private void testTransportLength(int expectedLength, TransportType transportType)
	{
		testTransportLength(expectedLength, transportType, QuestState.FINISHED, 99, TeleportationItem.NONE);
	}

	private void testTransportLength(
		int expectedLength,
		TransportType transportType,
		QuestState questState,
		int skillLevel,
		TeleportationItem useTeleportationItems)
	{
		setupConfig(questState, skillLevel, useTeleportationItems);

		int counter = 0;
		PrimitiveIntHashMap<Transport[]> activeTransports = pathfinderConfig.getTransports();
		for (int origin : activeTransports.keys())
		{
			for (Transport transport : activeTransports.get(origin))
			{
				if (transportType.equals(transport.getType()))
				{
					counter++;
					// Now that transport destinations are claimed in cost order at
					// dequeue, a route that beats or ties the transport (e.g. a short
					// walk around an expensive shortcut) is a legitimate winner. A
					// queued transport can still be shadowed by a walking edge emitted
					// before it dequeues — e.g. by the expansion of an equal-cost
					// sibling transport to a neighbouring tile — but that claim can
					// cost at most one tick more than the transport itself. Only a
					// route more expensive than that bound means the transport was
					// wrongly shadowed.
					Pathfinder pathfinder = runPathfinder(transport.getOrigin(), transport.getDestination());
					int transportCost = transport.getDuration() + pathfinderConfig.getAdditionalTransportCost(transport);
					assertTrue(transport.toString() + " lost to a route more than one tick over its own cost"
							+ " (size=" + pathfinder.getPath().size()
							+ ", reached=" + (pathfinder.getResult() != null && pathfinder.getResult().isReached())
							+ ", cost=" + (pathfinder.getResult() != null ? pathfinder.getResult().getPathCost() : -999)
							+ ", transportCost=" + transportCost + ")",
						pathfinder.getPath().size() == expectedLength
							|| (pathfinder.getResult() != null && pathfinder.getResult().isReached()
								&& pathfinder.getResult().getPathCost() <= transportCost + 1));
				}
			}
		}

		assertTrue("No tests were performed", counter > 0);
		System.out.printf("Successfully completed %d " + transportType + " transport length tests%n", counter);
	}

	/**
	 * Verifies that ALL transports of the given type are present in the usable transports,
	 * but only calculates a path for one of them (for efficiency).
	 * This provides comprehensive coverage that all transports are enabled while being fast.
	 */
	private void testAllTransportsAvailableWithSinglePath(TransportType transportType)
	{
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);

		// Count expected transports from the full transport list
		int expectedCount = 0;
		for (int origin : transports.keySet())
		{
			for (Transport transport : transports.get(origin))
			{
				if (transportType.equals(transport.getType()))
				{
					expectedCount++;
				}
			}
		}

		// Count actual transports in the configured (usable) transports
		int actualCount = 0;
		for (Transport t : activeTransportList())
		{
			if (transportType.equals(t.getType()))
			{
				actualCount++;
			}
		}

		assertEquals("All " + transportType + " transports should be available", expectedCount, actualCount);
		assertTrue("At least one transport should exist", expectedCount > 0);

		// Test path calculation on just one transport to verify pathfinding works
		Transport sampleTransport = findSampleTransport(transportType);
		assertEquals(sampleTransport.toString(), 2, calculateTransportLength(sampleTransport));
	}

	private void testTransportMinimumLength(int minimumLength, int origin, int destination)
	{
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.ALL);
		int actualLength = calculatePathLength(origin, destination);
		assertTrue("An impossible transport was used with length " + actualLength, actualLength >= minimumLength);
		System.out.println("Successfully completed transport length test from " +
			"(" + WorldPointUtil.unpackWorldX(origin) +
			", " + WorldPointUtil.unpackWorldY(origin) +
			", " + WorldPointUtil.unpackWorldPlane(origin) + ") to " +
			"(" + WorldPointUtil.unpackWorldX(destination) +
			", " + WorldPointUtil.unpackWorldY(destination) +
			", " + WorldPointUtil.unpackWorldPlane(destination) + ")" +
			" with actual length = " + actualLength + " >= minimum length = " + minimumLength);
	}

	private int calculateTransportLength(Transport transport)
	{
		return calculatePathLength(transport.getOrigin(), transport.getDestination());
	}

	private void testSingleTransportScenario(String label, int expectedLength, TransportType transportType)
	{
		setupConfig(QuestState.FINISHED, 99, TeleportationItem.NONE);
		Transport transport = findSampleTransport(transportType);
		Assert.assertNotNull(transport);
		assertScenarioPathLength(label, expectedLength, transport.getOrigin(), transport.getDestination());
	}

	// A "scenario" is a single, named pathfinding example with a fixed origin and
	// destination that demonstrates a meaningful routing behaviour or regression.
	// Scenarios are intended for the debugging dashboard, so they should be cases
	// worth visualising: bank-state transitions, branch-leak regressions,
	// transport-vs-walking choices, tile/plane reuse, or other route-selection
	// behaviours. Broad transport coverage, static connectivity smoke tests, and
	// feature-availability checks are not scenarios even if they use coordinates.
	private void assertScenarioPathLength(String label, int expectedLength, int origin, int destination)
	{
		assertScenarioPathLengthAndGet(label, expectedLength, origin, destination);
	}

	private Pathfinder assertScenarioPathLengthAndGet(String label, int expectedLength, int origin, int destination)
	{
		Pathfinder pathfinder = runPathfinder(origin, destination);
		int actualLength = pathfinder.getPath().size();
		assertEquals(label, expectedLength, actualLength);
		return pathfinder;
	}

	private void assertScenarioMinimumPathLength(String label, int minimumLength, int origin, int destination)
	{
		Pathfinder pathfinder = runPathfinder(origin, destination);
		int actualLength = pathfinder.getPath().size();
		assertTrue("Scenario " + label + " had length " + actualLength + " < " + minimumLength, actualLength >= minimumLength);
	}

	private void assertScenarioPathLengthWithBank(
		String label,
		int expectedLength,
		int origin,
		int destination,
		TeleportationItem useTeleportationItems,
		Item... bankItems)
	{
		setupConfigWithBank(useTeleportationItems, bankItems);
		assertScenarioPathLength(label, expectedLength, origin, destination);
	}

	private Transport findSampleTransport(TransportType transportType)
	{
		for (int origin : transports.keySet())
		{
			for (Transport transport : transports.get(origin))
			{
				if (transportType.equals(transport.getType()))
				{
					int originX = WorldPointUtil.unpackWorldX(transport.getOrigin());
					int originY = WorldPointUtil.unpackWorldY(transport.getOrigin());
					int destX = WorldPointUtil.unpackWorldX(transport.getDestination());
					int destY = WorldPointUtil.unpackWorldY(transport.getDestination());
					// Skip transports touching the POH interior: they are rejected by
					// PathfinderConfig unless usePoh is enabled, and the POH ring
					// destination is unreachable by walking, so a picked sample would
					// produce an arbitrarily long exhausted-search path instead of 2.
					if (PohService.isInsidePoh(originX, originY)
						|| PohService.isInsidePoh(destX, destY))
					{
						continue;
					}
					return transport;
				}
			}
		}
		fail("No transport of type " + transportType + " found");
		return null;
	}

	private int calculatePathLength(int origin, int destination)
	{
		Pathfinder pathfinder = runPathfinder(origin, destination);
		return pathfinder.getPath().size();
	}

	private Pathfinder runPathfinder(int origin, int destination)
	{
		Pathfinder pathfinder = new Pathfinder(pathfinderConfig, origin, Set.of(destination));
		pathfinder.run();
		return pathfinder;
	}

	private Pathfinder runScenario(int origin, int destination)
	{
		return runPathfinder(origin, destination);
	}

	private List<Transport> activeTransportList()
	{
		PrimitiveIntHashMap<Transport[]> active = pathfinderConfig.getTransports();
		List<Transport> all = new ArrayList<>();
		for (int origin : active.keys())
		{
			all.addAll(Arrays.asList(active.get(origin)));
		}
		return all;
	}

	private boolean hasTransportWithRequiredItem(PrimitiveIntHashMap<Transport[]> transports, int[] variationIds)
	{
		for (int origin : transports.keys())
		{
			for (Transport t : transports.get(origin))
			{
				TransportItems items = t.getItemRequirements();
				if (items == null)
				{
					continue;
				}
				int[][] reqs = ItemRows.items(items);
				for (int[] inner : reqs)
				{
					if (inner == null)
					{
						continue;
					}
					for (int id : inner)
					{
						for (int vid : variationIds)
						{
							if (id == vid)
							{
								return true;
							}
						}
					}
				}
			}
		}
		return false;
	}

	/**
	 * Counts the number of Lovakengj Minecart Network transports in the active transport set.
	 * These are identified by having varbit 7796 among their requirements.
	 */
	private int countLovakenjMinecarts()
	{
		int count = 0;
		for (Transport t : activeTransportList())
		{
			if (t.getType() == TransportType.MINECART
				&& t.getVarRequirements().stream().anyMatch(req -> req.isVarbit() && req.getId() == 7796))
			{
				count++;
			}
		}
		return count;
	}

	private void setupConfigWithBank(Item... bankItems)
	{
		setupConfigWithBank(TeleportationItem.INVENTORY_AND_BANK, bankItems);
	}

	private void setupConfigWithBank(TeleportationItem useTeleportationItems, Item... bankItems)
	{
		setupConfigWithBank(QuestState.FINISHED, useTeleportationItems, bankItems);
	}

	private void setupConfigWithBank(QuestState questState, TeleportationItem useTeleportationItems, Item... bankItems)
	{
		pathfinderConfig = new TestPathfinderConfig(client, config, questState, true, true);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(99);
		config.set("useTeleportationItems", useTeleportationItems);
		config.set("usePoh", false);
		doReturn(bankItems).when(bank).getItems();
		pathfinderConfig.setItemStateService(itemState);
		itemState.onContainerChanged(net.runelite.api.gameval.InventoryID.BANK, bank);
		pathfinderConfig.refresh();
	}

	/**
	 * Whether a search could use any transport of the type: everything either backend reads is
	 * the two bank states' availability, the local transports plus the teleports usable anywhere.
	 */
	private boolean searchCanUse(TransportType type)
	{
		for (BankVisitState state : BankVisitState.values())
		{
			PrimitiveIntHashMap<Transport[]> local = pathfinderConfig.getTransportsPacked(state);
			for (int origin : local.keys())
			{
				for (Transport transport : local.get(origin))
				{
					if (transport.getType() == type)
					{
						return true;
					}
				}
			}
			for (Transport transport : pathfinderConfig.getUsableTeleports(state))
			{
				if (transport.getType() == type)
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Returns true if the given transport type was used anywhere along the path.
	 */
	private boolean usedTransportType(Pathfinder pathfinder, TransportType type)
	{
		for (int i = 1; i < pathfinder.getPath().size(); i++)
		{
			PathStep originStep = pathfinder.getPath().get(i - 1);
			int origin = originStep.getPackedPosition();
			int dest = pathfinder.getPath().get(i).getPackedPosition();

			Set<Transport> stepTransports = transportsForStep(origin, originStep.getBankVisitState());
			for (Transport t : stepTransports)
			{
				if (t.getDestination() == dest && t.getType() == type)
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Returns true if a transport of the given type whose displayInfo contains the given
	 * substring was used anywhere along the path.
	 */
	private boolean usedTransportWithDisplayInfo(Pathfinder pathfinder, TransportType type, String displayInfoSubstring)
	{
		return usedTransportWithDisplayInfo(pathfinder, type, displayInfoSubstring, false, false);
	}

	/**
	 * Returns true if the path contains a transport jump that can only be explained by a
	 * transport of the given type. Unlike usedTransportType this tolerates shared
	 * destinations: usable-from-anywhere teleports match any step that lands on their
	 * destination tile, so a tile entered via a portal or another transport would falsely
	 * count as teleport usage. A jump step (non-adjacent consecutive tiles) only counts
	 * when no transport of a different type explains the same origin-to-destination move.
	 */
	private boolean usedExclusiveTransportType(Pathfinder pathfinder, TransportType type)
	{
		for (int i = 1; i < pathfinder.getPath().size(); i++)
		{
			PathStep originStep = pathfinder.getPath().get(i - 1);
			int origin = originStep.getPackedPosition();
			int dest = pathfinder.getPath().get(i).getPackedPosition();
			if (WorldPointUtil.distanceBetween(origin, dest) <= 1)
			{
				continue;
			}
			boolean matchingType = false;
			boolean explainedByOtherType = false;
			for (Transport t : transportsForStep(origin, originStep.getBankVisitState()))
			{
				if (t.getDestination() != dest)
				{
					continue;
				}
				if (t.getType() == type)
				{
					matchingType = true;
				}
				else
				{
					explainedByOtherType = true;
				}
			}
			if (matchingType && !explainedByOtherType)
			{
				return true;
			}
		}
		return false;
	}

	private boolean usedTransportWithDisplayInfoAfterFirstBank(Pathfinder pathfinder, TransportType type, String displayInfoSubstring)
	{
		return usedTransportWithDisplayInfo(pathfinder, type, displayInfoSubstring, false, true);
	}

	private boolean usedTransportWithDisplayInfoBeforeFirstBank(Pathfinder pathfinder, TransportType type, String displayInfoSubstring)
	{
		return usedTransportWithDisplayInfo(pathfinder, type, displayInfoSubstring, true, false);
	}

	private boolean usedTransportWithDisplayInfo(Pathfinder pathfinder, TransportType type, String displayInfoSubstring,
		boolean stopAtFirstBank, boolean startAfterFirstBank)
	{
		for (int i = 1; i < pathfinder.getPath().size(); i++)
		{
			PathStep originStep = pathfinder.getPath().get(i - 1);
			PathStep destStep = pathfinder.getPath().get(i);
			BankVisitState bankVisited = destStep.getBankVisitState();
			int origin = originStep.getPackedPosition();
			if (stopAtFirstBank && bankVisited == BankVisitState.BANKED)
			{
				return false;
			}
			if (startAfterFirstBank && bankVisited == BankVisitState.CARRIED)
			{
				continue;
			}

			for (Transport t : transportsForStep(origin, bankVisited))
			{
				if (t.getDestination() == destStep.getPackedPosition() && t.getType() == type && t.hasDisplayInfo(displayInfoSubstring))
				{
					return true;
				}
			}
		}
		return false;
	}

	private boolean hasUsableTeleport(String displayInfo)
	{
		return hasUsableTeleport(displayInfo, BankVisitState.CARRIED);
	}

	private boolean hasUsableTeleport(String displayInfo, int packedDestination)
	{
		for (Transport transport : pathfinderConfig.getUsableTeleports(BankVisitState.CARRIED))
		{
			if (displayInfo.equals(transport.getDisplayInfo()) && transport.getDestination() == packedDestination)
			{
				return true;
			}
		}
		return false;
	}

	private boolean hasUsableTeleport(String displayInfo, BankVisitState bankVisited)
	{
		for (Transport transport : pathfinderConfig.getUsableTeleports(bankVisited))
		{
			if (displayInfo.equals(transport.getDisplayInfo()))
			{
				return true;
			}
		}
		return false;
	}

	private Set<Transport> transportsForStep(int origin, BankVisitState bankVisited)
	{
		Set<Transport> stepTransports = new java.util.HashSet<>(Arrays.asList(
			pathfinderConfig.getTransportsPacked(bankVisited).getOrDefault(origin, TransportAvailability.EMPTY_TRANSPORTS)));
		stepTransports.addAll(Arrays.asList(pathfinderConfig.getUsableTeleports(bankVisited)));
		return stepTransports;
	}

	/**
	 * With Fortis Colosseum bank gated by glory, the path from Auburnvale should bank at local booths
	 * (not the colosseum lobby chest) before using a ring of dueling to Ferox.
	 */
	@Test
	public void auburnvaleToFeroxBanksAtAuburnvaleWhenColosseumGloryNotMet()
	{
		config.set("calculationCutoff", 500);
		// Bank chest at Fortis Colosseum requires COLOSSEUM_GLORY &gt; 1999
		when(client.getVarpValue(eq(VarPlayerID.COLOSSEUM_GLORY))).thenReturn(0);
		setupConfigWithBank(new Item(ItemID.RING_OF_DUELING_8, 1));

		int auburnvaleStart = WorldPointUtil.packWorldPoint(1411, 3361, 0);
		int ferox = WorldPointUtil.packWorldPoint(3134, 3629, 0);
		Set<Integer> auburnvaleBankTiles = Set.of(
			WorldPointUtil.packWorldPoint(1416, 3350, 0),
			WorldPointUtil.packWorldPoint(1413, 3353, 0),
			WorldPointUtil.packWorldPoint(1419, 3353, 0),
			WorldPointUtil.packWorldPoint(1416, 3356, 0));
		int fortisColosseumBank = WorldPointUtil.packWorldPoint(1804, 9501, 0);

		Pathfinder pathfinder = new Pathfinder(pathfinderConfig, auburnvaleStart, Set.of(ferox));
		pathfinder.run();
		assertTrue("expected path to Ferox", pathfinder.getResult() != null && pathfinder.getResult().isReached());

		// PathStep.bankVisited flips true on tiles *after* using bank inventory; the bank booth tile itself
		// may still carry bankVisited=false — assert we pass through Auburnvale booths and later use bank state.
		assertTrue(
			"path should walk onto an Auburnvale bank tile",
			pathfinder.getPath().stream().anyMatch(s -> auburnvaleBankTiles.contains(s.getPackedPosition())));
		assertTrue(
			"path should enter post-bank inventory state (for ring of dueling from bank)",
			pathfinder.getPath().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
		assertFalse(
			"Fortis Colosseum bank tile should not appear on the shortest path when glory gates it off",
			pathfinder.getPath().stream().anyMatch(s -> s.getPackedPosition() == fortisColosseumBank));
	}

	// -----------------------------------------------------------------------
	// PathfinderConfig.computeCombatLevel
	// -----------------------------------------------------------------------

	/**
	 * Level 3: all combat stats at minimum.
	 */
	@Test
	public void combatLevelMinStats()
	{
		// base = 0.25 * (1 + 10 + 1/2) = 2.75, melee = 13*2/40 = 0.65 → floor(3.4) = 3
		assertEquals(3, shortestpath.requirement.PlayerStateSource.computeCombatLevel(1, 1, 1, 10, 1, 1, 1));
	}

	/**
	 * Level 126
	 */
	@Test
	public void combatLevelMaxMelee()
	{
		// base = 0.25*(99+99+49) = 61.75, melee = 13*198/40 = 64.35 → floor(126.1) = 126
		assertEquals(126, shortestpath.requirement.PlayerStateSource.computeCombatLevel(99, 99, 99, 99, 1, 1, 99));
	}

	/**
	 * Magic as the dominant combat style (99 magic, minimal else).
	 */
	@Test
	public void combatLevelMageDominant()
	{
		// mage = 13*(3*99/2)/40 = 48.1 → floor(2.75 + 48.1) = 50
		assertEquals(50, shortestpath.requirement.PlayerStateSource.computeCombatLevel(1, 1, 1, 10, 99, 1, 1));
	}

	/**
	 * Ranged as the dominant combat style (99 ranged, minimal else) — mirrors mage formula.
	 */
	@Test
	public void combatLevelRangeDominant()
	{
		assertEquals(50, shortestpath.requirement.PlayerStateSource.computeCombatLevel(1, 1, 1, 10, 1, 99, 1));
	}

	/**
	 * Ranged and magic count as level + floor(level / 2), so an odd level keeps its last point:
	 * 61 counts as 91 (https://oldschool.runescape.wiki/w/Combat_level).
	 */
	@Test
	public void combatLevelCountsOddRangedAndMagicLevels()
	{
		// base = 0.25 * (1 + 45 + 0) = 11.5, 0.325 * 91 = 29.575 → floor(41.075) = 41
		assertEquals(41, shortestpath.requirement.PlayerStateSource.computeCombatLevel(1, 1, 1, 45, 1, 61, 1));
		assertEquals(41, shortestpath.requirement.PlayerStateSource.computeCombatLevel(1, 1, 1, 45, 61, 1, 1));
	}

	/**
	 * Typical mid-level account: 70 attack/strength/defence/hp, 43 prayer → level 85.
	 */
	@Test
	public void combatLevelTypicalMeleeAccount()
	{
		// base = 0.25*(70+70+21) = 40.25, melee = 13*140/40 = 45.5 → floor(85.75) = 85
		assertEquals(85, shortestpath.requirement.PlayerStateSource.computeCombatLevel(70, 70, 70, 70, 1, 1, 43));
	}

	/**
	 * Higher prayer must not lower the combat level.
	 */
	@Test
	public void combatLevelHigherPrayerRaisesLevel()
	{
		int withLowPrayer = shortestpath.requirement.PlayerStateSource.computeCombatLevel(60, 60, 60, 60, 1, 1, 1);
		int withHighPrayer = shortestpath.requirement.PlayerStateSource.computeCombatLevel(60, 60, 60, 60, 1, 1, 99);
		assertTrue("Higher prayer should yield a higher or equal combat level",
			withHighPrayer >= withLowPrayer);
	}

	/** Every quest is finished except Cabin Fever, which takes the given state. */
	private static final class CabinFeverPathfinderConfig extends TestPathfinderConfig
	{
		private final QuestState cabinFeverState;

		private CabinFeverPathfinderConfig(Client client, ShortestPathConfig config, QuestState cabinFeverState)
		{
			super(client, config, QuestState.FINISHED, true, true);
			this.cabinFeverState = cabinFeverState;
		}

		@Override
		public QuestState getQuestState(Quest quest)
		{
			return quest == Quest.CABIN_FEVER ? cabinFeverState : QuestState.FINISHED;
		}
	}

	private static final class ChangingTimePathfinderConfig extends TestPathfinderConfig
	{
		private final long refreshTimeMinutes;
		private final long laterTimeMinutes;
		private boolean timeRead;

		private ChangingTimePathfinderConfig(Client client, ShortestPathConfig config,
			QuestState questState, boolean bypassVarbitChecks, boolean bypassVarPlayerChecks,
			long refreshTimeMinutes, long laterTimeMinutes)
		{
			super(client, config, questState, bypassVarbitChecks, bypassVarPlayerChecks);
			this.refreshTimeMinutes = refreshTimeMinutes;
			this.laterTimeMinutes = laterTimeMinutes;
		}

		@Override
		protected long currentTimeMinutes()
		{
			if (!timeRead)
			{
				timeRead = true;
				return refreshTimeMinutes;
			}
			return laterTimeMinutes;
		}
	}

}
