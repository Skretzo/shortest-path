package shortestpath.pathfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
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
import shortestpath.settings.TeleportationItem;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.astar.AStarRoutingSession;
import shortestpath.pathfinder.astar.PreparedRoutingAccount;
import shortestpath.pathfinder.astar.RoutingStatic;

/**
 * A* must bank only where {@link PathfinderConfig#bankAccessible(int)} allows, like legacy.
 *
 * <p>The Farming Guild bank needs 85 Farming (bank.tsv); nothing else in the data is gated at 85
 * Farming, so 84 and 85 differ only in whether that bank is usable. The only teleport is a banked
 * camulet, so a route that banks at the guild is cheaper than one that walks to another bank.
 */
public class AStarBankAccessParityTest
{
	private static final int FARMING_GUILD_BANK = WorldPointUtil.packWorldPoint(1248, 3758, 0);
	private static final int START = WorldPointUtil.packWorldPoint(1249, 3752, 0);
	private static final int ENAKHRAS_TEMPLE = WorldPointUtil.packWorldPoint(3105, 9315, 0);
	private static final int BANK_VISIT_COST = 5;

	private static RoutingStatic routingStatic;

	@BeforeClass
	public static void buildRoutingStatic()
	{
		routingStatic = TestWorldData.routingStatic();
	}

	@Test
	public void preparedAccountsShareStaticBanksButDifferInAccess()
	{
		PreparedRoutingAccount without = config(84).prepareAStarRoutingAccount(true, false, shortestpath.WorldPointUtil.UNDEFINED);
		PreparedRoutingAccount with = config(85).prepareAStarRoutingAccount(true, false, shortestpath.WorldPointUtil.UNDEFINED);

		assertTrue("the static data knows the bank", isStaticBank(FARMING_GUILD_BANK));
		assertFalse(without.bankAccessible(FARMING_GUILD_BANK));
		assertTrue(with.bankAccessible(FARMING_GUILD_BANK));
		assertNotEquals("bank access is part of the account identity", without.fingerprint(), with.fingerprint());
	}

	@Test
	public void inaccessibleBankIsNotUsedAndMatchesLegacy()
	{
		PathfinderConfig config = config(84);
		assertFalse(config.bankAccessible(FARMING_GUILD_BANK));

		PathfinderResult legacy = legacy(config);
		AStarPathfinder aStar = aStar(config, null);

		assertTrue(legacy.isReached());
		assertTrue(aStar.getResult().isReached());
		assertFalse("aStar banked at the Farming Guild without 85 Farming", banksAt(aStar.getPath(), FARMING_GUILD_BANK));
		assertEquals(legacy.getPathCost(), aStar.getResult().getPathCost());
	}

	@Test
	public void accessibleBankIsUsedAndMatchesLegacy()
	{
		PathfinderConfig config = config(85);
		assertTrue(config.bankAccessible(FARMING_GUILD_BANK));

		PathfinderResult legacy = legacy(config);
		AStarPathfinder aStar = aStar(config, null);

		assertTrue(legacy.isReached());
		assertTrue(aStar.getResult().isReached());
		assertTrue("aStar should bank at the Farming Guild", banksAt(aStar.getPath(), FARMING_GUILD_BANK));
		assertEquals(legacy.getPathCost(), aStar.getResult().getPathCost());
		assertTrue("banking at the guild should be cheaper than walking to another bank",
			aStar.getResult().getPathCost() < aStar(config(84), null).getResult().getPathCost());
	}

	@Test
	public void bankVisitCostIsChargedLikeLegacy()
	{
		for (int farmingLevel : new int[] {84, 85})
		{
			PathfinderConfig free = config(farmingLevel, 0);
			PathfinderConfig costed = config(farmingLevel, BANK_VISIT_COST);
			PathfinderResult legacy = legacy(costed);
			AStarPathfinder aStar = aStar(costed, null);

			assertTrue(aStar.getResult().isReached());
			assertEquals("Farming " + farmingLevel, legacy.getPathCost(), aStar.getResult().getPathCost());
			assertTrue(aStar.getPath().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
			assertEquals("the route still banks, so it pays the visit once",
				aStar(free, null).getResult().getPathCost() + BANK_VISIT_COST, aStar.getResult().getPathCost());
		}
	}

	@Test
	public void sessionDoesNotReuseStaleBankAccess()
	{
		AStarRoutingSession session = new AStarRoutingSession();
		int withCost = aStar(config(85), session).getResult().getPathCost();

		AStarPathfinder without = aStar(config(84), session);
		assertFalse("the account graph must be rebuilt when bank access changes", without.isGraphReused());
		assertFalse(banksAt(without.getPath(), FARMING_GUILD_BANK));
		assertEquals(legacy(config(84)).getPathCost(), without.getResult().getPathCost());

		AStarPathfinder with = aStar(config(85), session);
		assertFalse(with.isGraphReused());
		assertEquals(withCost, with.getResult().getPathCost());
		assertTrue(aStar(config(85), session).isGraphReused());

		AStarPathfinder costed = aStar(config(85, BANK_VISIT_COST), session);
		assertFalse("the account graph must be rebuilt when the bank visit cost changes", costed.isGraphReused());
		assertEquals(withCost + BANK_VISIT_COST, costed.getResult().getPathCost());
	}

	@Test
	public void mixedModeRoutesThroughBankedPermanentTeleport()
	{
		PathfinderConfig mixed = config(85, 0, TeleportationItem.INVENTORY_ALL_AND_BANK_NON_CONSUMABLE);
		PathfinderConfig inventoryOnly = config(85, 0, TeleportationItem.INVENTORY);

		AStarPathfinder aStar = aStar(mixed, null);

		assertTrue(aStar.getResult().isReached());
		assertTrue("the mixed mode should bank to collect the permanent camulet",
			banksAt(aStar.getPath(), FARMING_GUILD_BANK));
		assertEquals(legacy(mixed).getPathCost(), aStar.getResult().getPathCost());
		assertEquals("the permanent camulet is as usable as under the plain bank mode",
			aStar(config(85), null).getResult().getPathCost(), aStar.getResult().getPathCost());
		assertTrue("without bank items the camulet route is unavailable",
			aStar.getResult().getPathCost() < aStar(inventoryOnly, null).getResult().getPathCost());
	}

	private static boolean isStaticBank(int tile)
	{
		for (int i = 0; i < routingStatic.reachableBankCount(); i++)
			if (routingStatic.reachableBankTile(i) == tile) return true;
		return false;
	}

	private static boolean banksAt(List<PathStep> path, int tile)
	{
		for (int i = 1; i < path.size(); i++)
		{
			if (path.get(i - 1).getBankVisitState() != BankVisitState.BANKED && path.get(i).getBankVisitState() == BankVisitState.BANKED)
				return path.get(i - 1).getPackedPosition() == tile || path.get(i).getPackedPosition() == tile;
		}
		return false;
	}

	private static PathfinderResult legacy(PathfinderConfig config)
	{
		Pathfinder pathfinder = new Pathfinder(config, START, Set.of(ENAKHRAS_TEMPLE));
		pathfinder.run();
		return pathfinder.getResult();
	}

	private static AStarPathfinder aStar(PathfinderConfig config, AStarRoutingSession session)
	{
		AStarPathfinder pathfinder = new AStarPathfinder(config, () -> routingStatic, session, START,
			Targets.at(Set.of(ENAKHRAS_TEMPLE)), null, 1, shortestpath.pathfinder.sailing.PreparedSailingCapability.NONE);
		pathfinder.run();
		return pathfinder;
	}

	private static PathfinderConfig config(int farmingLevel)
	{
		return config(farmingLevel, 0);
	}

	/** A logged-in account with 99 in every skill except Farming and a camulet in the bank. */
	private static PathfinderConfig config(int farmingLevel, int bankVisitCost)
	{
		return config(farmingLevel, bankVisitCost, TeleportationItem.INVENTORY_AND_BANK);
	}

	private static PathfinderConfig config(int farmingLevel, int bankVisitCost, TeleportationItem mode)
	{
		Client client = mock(Client.class);
		TestShortestPathConfig settings = new TestShortestPathConfig();
		ItemContainer empty = mock(ItemContainer.class);
		ItemContainer bank = mock(ItemContainer.class);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getClientThread()).thenReturn(Thread.currentThread());
		when(client.getDBTableRows(DBTableID.Quest.ID)).thenReturn(List.of());
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(99);
		when(client.getBoostedSkillLevel(Skill.FARMING)).thenReturn(farmingLevel);
		doReturn(new Item[0]).when(empty).getItems();
		doReturn(empty).when(client).getItemContainer(InventoryID.INV);
		doReturn(empty).when(client).getItemContainer(InventoryID.WORN);
		doReturn(new Item[] {new Item(ItemID.CAMULET, 1)}).when(bank).getItems();
		settings.set("calculationCutoff", 500);
		settings.set("currencyThreshold", 10000000);
		settings.set("useTeleportationItems", mode);
		settings.set("costBankVisit", bankVisitCost);

		PathfinderConfig config = new TestPathfinderConfig(client, settings, QuestState.FINISHED, true, true);
		shortestpath.items.ItemStateService itemState = shortestpath.items.ItemStateTestServices.forTesting();
		config.setItemStateService(itemState);
		itemState.onContainerChanged(net.runelite.api.gameval.InventoryID.BANK, bank);
		config.refresh();
		return config;
	}
}
