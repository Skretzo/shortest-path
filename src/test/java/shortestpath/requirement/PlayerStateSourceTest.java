package shortestpath.requirement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import net.runelite.api.gameval.DBTableID;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import org.junit.Test;
import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.leagues.LeagueModeState;
import shortestpath.requirement.model.DestinationRequirements;
import shortestpath.poh.JewelleryBoxTier;
import shortestpath.requirement.model.TransportItems;
import shortestpath.requirement.model.ItemRequirement;
import shortestpath.requirement.model.SkillLevels;
import shortestpath.requirement.model.Unlock;
import shortestpath.settings.TeleportationItem;
import shortestpath.poh.PohMountedItem;
import shortestpath.poh.PohNexusPortal;
import shortestpath.settings.RespawnPoint;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportCells;
import shortestpath.transport.TransportType;
import shortestpath.transport.parser.Tsv;
import java.util.HashSet;

/**
 * The capture-seam contract: {@link RequirementContext#capture} reads the
 * player only through {@link PlayerStateSource}, so a map-backed source
 * exercises the whole path — var and quest tables, the eligibility
 * snapshot, sailing and league state — with no {@code Client} anywhere.
 * The production source's loud off-thread contract is pinned against a
 * mocked {@code Client} (the only client mock on this path): every getter
 * must throw, and {@code isOnClientThread} must answer without throwing.
 */
public class PlayerStateSourceTest
{
	private static final TeleportationItem MODE = TeleportationItem.INVENTORY;
	private static final int FALADOR = WorldPointUtil.packWorldPoint(2965, 3378, 0);
	private static final int VARROCK = WorldPointUtil.packWorldPoint(3213, 3424, 0);
	private static final int POH = WorldPointUtil.packWorldPoint(1858, 7051, 0);
	private static final int BANK_TILE = WorldPointUtil.packWorldPoint(1804, 9501, 0);

	private static ItemContainer container(Item... items)
	{
		ItemContainer container = mock(ItemContainer.class);
		when(container.getItems()).thenReturn(items);
		return container;
	}

	// ------------------------------------------------------------------
	// RequirementContext.capture end-to-end over the map-backed source.
	// ------------------------------------------------------------------

	@Test
	public void musicDebugLogIncludesLockedCountAndNames()
	{
		Client client = mock(Client.class);
		when(client.getClientThread()).thenReturn(Thread.currentThread());
		when(client.getDBTableRows(DBTableID.Music.ID)).thenReturn(List.of(1, 2));
		for (int row : List.of(1, 2))
		{
			when(client.getDBTableField(row, DBTableID.Music.COL_RELEASE_TYPE, 0)).thenReturn(new Object[]{1});
			when(client.getDBTableField(row, DBTableID.Music.COL_HIDDEN, 0)).thenReturn(new Object[]{0});
			when(client.getDBTableField(row, DBTableID.Music.COL_HOLIDAY, 0)).thenReturn(new Object[]{-1});
			when(client.getDBTableField(row, DBTableID.Music.COL_AUTOMATIC_UNLOCK, 0)).thenReturn(new Object[]{0});
			when(client.getDBTableField(row, DBTableID.Music.COL_VARIABLE, 0)).thenReturn(new Object[]{1});
			when(client.getDBTableField(row, DBTableID.Music.COL_VARIABLE, 1)).thenReturn(new Object[]{row});
		}
		when(client.getIntStack()).thenReturn(new int[]{1 << 2});
		when(client.getDBTableField(1, DBTableID.Music.COL_DISPLAYNAME, 0)).thenReturn(new Object[]{"Adventure"});
		Logger logger = (Logger) LoggerFactory.getLogger(PlayerStateSource.class);
		Level previousLevel = logger.getLevel();
		ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		logger.setLevel(Level.DEBUG);
		try
		{
			assertEquals(1, new PlayerStateSource(client).musicTracks().getUnlocked());
			assertEquals("Music cape: 1 required tracks locked (1 unlocked / 2 required): [Adventure]",
				appender.list.get(0).getFormattedMessage());
			// Both rows share varp index 1, so the script should only run once.
			verify(client, times(1)).runScript(PlayerStateSource.GET_MUSIC_VARP, 1);
		}
		finally
		{
			logger.detachAppender(appender);
			logger.setLevel(previousLevel);
			appender.stop();
		}
	}

	@Test
	public void mixologyUsesBaseHerbloreWhileOtherSkillsKeepBoosts()
	{
		for (int base : new int[]{59, 60})
		{
			MapPlayerStateSource source = new MapPlayerStateSource()
				.realSkillLevel(Skill.HERBLORE, base).boostedSkillLevel(Skill.HERBLORE, 64)
				.realSkillLevel(Skill.MAGIC, 59).boostedSkillLevel(Skill.MAGIC, 64);
			Transport mixology = new Transport.TransportBuilder().type(TransportType.TELEPORTATION_MINIGAME)
				.skillLevels(TransportCells.skills("60 Herblore")).build();
			RequirementContext context = RequirementContext.capture(source, new TestRequirementHooks(),
				RequirementTestFixtures.policy(MODE), 0L, List.of(mixology), List.of(), null,
				Set.of(), RespawnPoint.LUMBRIDGE, new LeagueModeState(), null, Set.of());
			assertEquals(base, context.getBoostedSkillLevelsAndMore().get(Skill.HERBLORE));
			assertEquals(64, context.getBoostedSkillLevelsAndMore().get(Skill.MAGIC));
			assertEquals(base >= 60, RequirementTestFixtures.requirements(context,
				RequirementTestFixtures.policy(MODE)).check(mixology) == RejectionReason.NONE);
		}
	}

	@Test
	public void capturePopulatesTheContextWithoutAClient()
	{
		MapPlayerStateSource source = new MapPlayerStateSource()
			.varbit(1234, 7)
			.varp(4130, 2000)
			.varp(VarPlayerID.QP, 42)
			.boostedSkillLevel(Skill.COOKING, 99)
			.totalLevel(1500)
			.maximumQuestPoints(200)
			.itemContainer(InventoryID.INV, container(new Item(ItemID.LAWRUNE, 5)));

		TestRequirementHooks hooks = new TestRequirementHooks()
			.questState(QuestState.FINISHED);

		Transport gated = new Transport.TransportBuilder()
			.type(TransportType.TRANSPORT)
			.origin(FALADOR).destination(VARROCK)
			.varRequirements(TransportCells.vars("1234=7", null))
			.quests(Set.of(Quest.TREE_GNOME_VILLAGE))
			.itemRequirements(new TransportItems(List.of(
				new ItemRequirement(new int[]{ItemID.LAWRUNE}, null, null, 1))))
			.build();
		DestinationRequirements bankGated = RequirementTestFixtures.bankRequirements(
			null, Set.of(Quest.BONE_VOYAGE), null,
			Tsv.vars(Map.of("VarPlayers", "4130>1999")));

		RequirementContext context = RequirementContext.capture(source, hooks,
			RequirementTestFixtures.policy(MODE), 0L,
			List.of(gated), List.of(bankGated), null,
			Set.of(), RespawnPoint.LUMBRIDGE, new LeagueModeState(), null, Set.of());

		// Round-trip: the declared varbit, varplayer and quests landed in the
		// snapshot the gates read.
		assertEquals(Integer.valueOf(7), context.getVarbitValues().get(1234));
		assertEquals(Integer.valueOf(2000), context.getVarPlayerValues().get(4130));
		assertEquals(QuestState.FINISHED, context.getQuestStates().get(Quest.TREE_GNOME_VILLAGE));
		assertEquals(QuestState.FINISHED, context.getQuestStates().get(Quest.BONE_VOYAGE));
		assertEquals(99, context.getBoostedSkillLevelsAndMore().get(Skill.COOKING));
		assertEquals(1500, context.getBoostedSkillLevelsAndMore().get(SkillLevels.TOTAL_LEVEL_INDEX));
		assertEquals(42, context.getBoostedSkillLevelsAndMore().get(SkillLevels.QUEST_POINTS_INDEX));
		assertEquals(200, context.getCurrentMaxQuestPoints());
		assertFalse(context.isOnSailingBoat());

		// The verdicts prove the captured facts reached the gates: the varbit,
		// the hook-fed quest states, and the carried item through the
		// eligibility snapshot all evaluate satisfied.
		Requirements requirements = new Requirements(context,
			RequirementTestFixtures.policy(MODE), new TestRequirementHooks());
		assertEquals(RejectionReason.NONE, requirements.check(gated));
		assertTrue(requirements.satisfied(bankGated));

		// A carried-item shortfall is equally visible: the eligibility
		// snapshot only holds what the containers supplied.
		Transport missingItem = new Transport.TransportBuilder()
			.type(TransportType.BOAT)
			.origin(FALADOR).destination(VARROCK)
			.itemRequirements(new TransportItems(List.of(
				new ItemRequirement(new int[]{ItemID.WATERRUNE}, null, null, 1))))
			.build();
		assertEquals(RejectionReason.ITEM_REQUIREMENT, requirements.check(missingItem));
	}

	@Test
	public void aQuestWithoutAStateCountsAsUnfinished()
	{
		Transport quested = new Transport.TransportBuilder().type(TransportType.TRANSPORT)
			.quests(Set.of(Quest.TREE_GNOME_VILLAGE)).build();
		RequirementContext context = RequirementContext.capture(new MapPlayerStateSource(),
			new TestRequirementHooks().questState(null), RequirementTestFixtures.policy(MODE), 0L,
			List.of(quested), List.of(), null, Set.of(), RespawnPoint.LUMBRIDGE, new LeagueModeState(), null, Set.of());

		assertEquals(Map.of(), context.getQuestStates());
		assertEquals(RejectionReason.QUEST, RequirementTestFixtures.requirements(context,
			RequirementTestFixtures.policy(MODE)).check(quested));
	}

	@Test
	public void capturedMapsAndSetsRejectWrites()
	{
		Transport gated = new Transport.TransportBuilder().type(TransportType.TRANSPORT)
			.quests(Set.of(Quest.TREE_GNOME_VILLAGE)).varRequirements(TransportCells.vars("1234=7", "4130>1999")).build();
		RequirementContext context = RequirementContext.capture(new MapPlayerStateSource(), new TestRequirementHooks(),
			RequirementTestFixtures.policy(MODE), 0L, List.of(gated), List.of(), null,
			new HashSet<>(Set.of(Unlock.CANOE_AXE)), RespawnPoint.LUMBRIDGE, new LeagueModeState(),
			new HashSet<>(Set.of("Port Sarim")), Set.of());

		assertThrows(UnsupportedOperationException.class, context.getQuestStates()::clear);
		assertThrows(UnsupportedOperationException.class, context.getVarbitValues()::clear);
		assertThrows(UnsupportedOperationException.class, context.getVarPlayerValues()::clear);
		assertThrows(UnsupportedOperationException.class, context.getUnlocks()::clear);
		assertThrows(UnsupportedOperationException.class, context.getAvailableSpiritTrees()::clear);
	}

	@Test
	public void captureReflectsTheSailingVarbit()
	{
		MapPlayerStateSource ashore = new MapPlayerStateSource();
		assertFalse(RequirementContext.capture(ashore, new TestRequirementHooks(),
			RequirementTestFixtures.policy(MODE), 0L, List.of(), List.of(), null,
			Set.of(), RespawnPoint.LUMBRIDGE, new LeagueModeState(), null, Set.of()).isOnSailingBoat());

		MapPlayerStateSource aboard = new MapPlayerStateSource()
			.varbit(VarbitID.SAILING_BOARDED_BOAT, 1);
		assertTrue(RequirementContext.capture(aboard, new TestRequirementHooks(),
			RequirementTestFixtures.policy(MODE), 0L, List.of(), List.of(), null,
			Set.of(), RespawnPoint.LUMBRIDGE, new LeagueModeState(), null, Set.of()).isOnSailingBoat());
	}

	// ------------------------------------------------------------------
	// The map fake's own contract: configurable thread predicate.
	// ------------------------------------------------------------------

	@Test
	public void mapSourceHonoursTheThreadContract()
	{
		MapPlayerStateSource source = new MapPlayerStateSource();
		assertTrue(source.isOnClientThread());
		source.checkOnClientThread();

		source.offClientThread();
		assertFalse(source.isOnClientThread());
		assertThrows(IllegalStateException.class, source::checkOnClientThread);
	}

	// ------------------------------------------------------------------
	// PlayerStateSource loud off-thread contract — the single
	// sanctioned client-mock test on this path.
	// ------------------------------------------------------------------

	private static Client offThreadClient()
	{
		Client client = mock(Client.class);
		Thread clientThread = new Thread("fake-client-thread");
		// The contract under test only holds because the reported client
		// thread is a different object than the calling thread — pin that.
		assertNotSame(Thread.currentThread(), clientThread);
		when(client.getClientThread()).thenReturn(clientThread);
		return client;
	}

	@Test
	public void everyCaptureGetterThrowsOffTheClientThread()
	{
		PlayerStateSource source = new PlayerStateSource(offThreadClient());
		Map<Integer, Integer> owned = new HashMap<>();

		assertThrows(IllegalStateException.class, source::checkOnClientThread);
		assertThrows(IllegalStateException.class, source::gameState);
		assertThrows(IllegalStateException.class, () -> source.varbit(1));
		assertThrows(IllegalStateException.class, () -> source.varp(1));
		assertThrows(IllegalStateException.class, () -> source.boostedSkillLevel(Skill.COOKING));
		assertThrows(IllegalStateException.class, () -> source.realSkillLevel(Skill.COOKING));
		assertThrows(IllegalStateException.class, source::totalLevel);
		assertThrows(IllegalStateException.class, () -> source.questState(Quest.TREE_GNOME_VILLAGE));
		assertThrows(IllegalStateException.class, source::maximumQuestPoints);
		assertThrows(IllegalStateException.class, source::musicTracks);
		assertThrows(IllegalStateException.class, source::localPlayerWorldLocation);
		assertThrows(IllegalStateException.class, source::modalWidgetOpen);
		assertThrows(IllegalStateException.class, () -> source.itemContainer(InventoryID.INV));
		assertThrows(IllegalStateException.class, source::runePouchContents);
		assertThrows(IllegalStateException.class, () -> source.addRunePouchContents(owned));
		assertThrows(IllegalStateException.class, source::worldType);
	}

	@Test
	public void captureEntryFailsLoudlyOffTheClientThread()
	{
		PlayerStateSource source = new PlayerStateSource(offThreadClient());
		assertThrows(IllegalStateException.class, () -> RequirementContext.capture(
			source, new TestRequirementHooks(),
			RequirementTestFixtures.policy(MODE), 0L, List.of(), List.of(), null,
			Set.of(), RespawnPoint.LUMBRIDGE, new LeagueModeState(), null, Set.of()));
	}

	@Test
	public void isOnClientThreadAnswersWithoutThrowing()
	{
		// Off the client thread the predicate reports false; it must not
		// throw — the stale-eligibility envelope depends on it.
		PlayerStateSource offThread = new PlayerStateSource(offThreadClient());
		assertFalse(offThread.isOnClientThread());

		Client onThread = mock(Client.class);
		when(onThread.getClientThread()).thenReturn(Thread.currentThread());
		PlayerStateSource on = new PlayerStateSource(onThread);
		assertTrue(on.isOnClientThread());
		on.checkOnClientThread();
	}

	// ------------------------------------------------------------------
	// Snapshot immutability: a chain built before a mutation keeps the
	// frozen verdict — the policy copies its sets, and capture builds the
	// context's maps itself.
	// ------------------------------------------------------------------

	@Test
	public void aBuiltPolicyIsUnmovedByMutatingTheSourceSets()
	{
		Set<TransportType> enabledTypes = EnumSet.allOf(TransportType.class);
		Set<PohNexusPortal> portals = new HashSet<>(java.util.Arrays.asList(PohNexusPortal.values()));
		Set<PohMountedItem> mounted = new HashSet<>(java.util.Arrays.asList(PohMountedItem.values()));
		RoutingPolicy policy = new RoutingPolicy(enabledTypes, TestShortestPathConfig.policy(MODE), true, true, true, true,
			portals, mounted, JewelleryBoxTier.BASIC, Integer.MAX_VALUE,
			Set.of(), Map.of());

		RequirementContext context = RequirementTestFixtures.context().build();
		Requirements requirements = new Requirements(context, policy,
			new TestRequirementHooks());

		Transport canoe = new Transport.TransportBuilder()
			.type(TransportType.CANOE).origin(FALADOR).destination(VARROCK).build();
		Transport faladorPortal = new Transport.TransportBuilder()
			.type(TransportType.TELEPORTATION_PORTAL_POH).origin(POH).destination(VARROCK)
			.displayInfo("Falador Portal").build();
		Transport mountedGlory = new Transport.TransportBuilder()
			.type(TransportType.TELEPORTATION_BOX).origin(POH).destination(VARROCK)
			.objectInfo("Edgeville Amulet of Glory 13523").build();

		assertEquals(RejectionReason.NONE, requirements.check(canoe));
		assertEquals(RejectionReason.NONE, requirements.check(faladorPortal));
		assertEquals(RejectionReason.NONE, requirements.check(mountedGlory));

		// Mutate everything the policy was built from — the existing chain's
		// verdicts cannot move.
		enabledTypes.clear();
		portals.clear();
		mounted.clear();

		assertEquals(RejectionReason.NONE, requirements.check(canoe));
		assertEquals(RejectionReason.NONE, requirements.check(faladorPortal));
		assertEquals(RejectionReason.NONE, requirements.check(mountedGlory));

		// The sets the policy hands out are themselves immutable.
		assertThrows(UnsupportedOperationException.class, policy.enabledPohNexusPortals()::clear);
		assertThrows(UnsupportedOperationException.class, policy.enabledPohMountedItems()::clear);
	}
}
