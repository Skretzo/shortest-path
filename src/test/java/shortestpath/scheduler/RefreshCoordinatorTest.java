package shortestpath.scheduler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Set;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.mockito.InOrder;

import net.runelite.api.GameState;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.events.ConfigChanged;

import shortestpath.LogCapture;
import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.items.ItemChange;
import shortestpath.items.TestItemChange;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.Targets;
import shortestpath.poh.*;
import shortestpath.sailing.TestSailingChange;
import shortestpath.settings.ConfigChange;
import shortestpath.settings.Effect;
import shortestpath.settings.Settings;
import shortestpath.spirittree.TestTreeChange;

/**
 * Pins the coordinator's channel contract: every declared fact maps to the
 * scheduler verbs the shell used to apply, null facts and missing searches
 * admit nothing, and the restart reasons keep the literals the debug panel's
 * restart log is read against. The {@link PathScheduler} is a Mockito mock —
 * the class stays non-final for exactly this — so the assertions are on the
 * verb surface, not on search behavior.
 */
public class RefreshCoordinatorTest
{
	@Rule
	public final LogCapture log = new LogCapture("shortestpath.scheduler.RefreshCoordinator");

	private PathScheduler scheduler;
	private TestShortestPathConfig config = new TestShortestPathConfig();
	private Settings settings;
	private RefreshCoordinator coordinator;
	private ActiveSearch search;

	@Before
	public void setUp()
	{
		scheduler = mock(PathScheduler.class);
		config = new TestShortestPathConfig();
		settings = Settings.wrap(config);
		coordinator = new RefreshCoordinator(scheduler, settings);
		search = mock(ActiveSearch.class);
	}

	private void runningSearch(int start, Targets targets)
	{
		when(scheduler.getActiveSearch()).thenReturn(search);
		when(search.getStart()).thenReturn(start);
		when(search.getTargets()).thenReturn(targets);
	}

	/**
	 * A real {@link ConfigChange} fact, classified by the production
	 * settings table — the coordinator reads the declared effects, so the
	 * test feeds it the same facts the shell would.
	 */
	private static ConfigChange configChange(String key)
	{
		Settings settings = Settings.wrap(new TestShortestPathConfig());
		ConfigChanged event = new ConfigChanged();
		event.setGroup("shortestpath");
		event.setKey(key);
		return settings.onConfigChanged(event);
	}

	// ---------------------------------------------------------------
	// Effect → verb mapping
	// ---------------------------------------------------------------

	@Test
	public void itemsChangedIsInvalidateOnly()
	{
		runningSearch(7, Targets.at(Set.of(9)));

		coordinator.itemsChanged(
			TestItemChange.of("container:95", Set.of(Effect.ELIGIBILITY_STALE)));

		verify(scheduler).invalidateEligibility();
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class), anyBoolean());
	}

	@Test
	public void itemsChangedWithoutEligibilityStaleDoesNothing()
	{
		coordinator.itemsChanged(TestItemChange.of("x", Set.of(Effect.DISPLAY_ONLY)));

		verifyNoInteractions(scheduler);
	}

	@Test
	public void treeSetChangedRestartsTheRunningSearch()
	{
		runningSearch(42, Targets.at(Set.of(7, 8)));

		coordinator.treeSetChanged(
			TestTreeChange.of("varbit:Port Sarim", Set.of(Effect.ROUTE_INVALIDATING)));

		verify(scheduler).restart("spirit tree varbit", 42, Targets.at(Set.of(7, 8)));
	}

	@Test
	public void treeSetChangedWithoutRouteInvalidatingDoesNothing()
	{
		coordinator.treeSetChanged(TestTreeChange.of("profile", Set.of(Effect.DISPLAY_ONLY)));

		verifyNoInteractions(scheduler);
	}

	@Test
	public void sailingChangedRestartsTheRunningSearch()
	{
		runningSearch(42, Targets.at(Set.of(7, 8)));

		coordinator.sailingChanged(TestSailingChange.of(
			"varbit:" + VarbitID.SAILING_BOARDED_BOAT, Set.of(Effect.ROUTE_INVALIDATING)), WorldPointUtil.UNDEFINED);

		verify(scheduler).restart("sailing varbit", 42, Targets.at(Set.of(7, 8)));
	}

	@Test
	public void sailingChangedRestartsFromWhereThePlayerStands()
	{
		runningSearch(42, Targets.at(Set.of(7, 8)));

		coordinator.sailingChanged(TestSailingChange.of(
			"varbit:" + VarbitID.SAILING_BOARDED_BOAT, Set.of(Effect.ROUTE_INVALIDATING)), 21);

		verify(scheduler).restart("sailing varbit", 21, Targets.at(Set.of(7, 8)));
	}

	@Test
	public void sailingChangedKeepsARouteThatStillFits()
	{
		runningSearch(42, Targets.at(Set.of(7, 8)));
		when(scheduler.routeStillFits(21)).thenReturn(true);

		coordinator.sailingChanged(TestSailingChange.of(
			"varbit:" + VarbitID.SAILING_BOARDED_BOAT, Set.of(Effect.ROUTE_INVALIDATING)), 21);

		verify(scheduler, never()).restart(anyString(), anyInt(), any());
	}

	@Test
	public void sailingChangedKeepsAStartThePlayerSet()
	{
		runningSearch(42, Targets.at(Set.of(7, 8)));
		when(scheduler.isStartPointSet()).thenReturn(true);

		coordinator.sailingChanged(TestSailingChange.of(
			"varbit:" + VarbitID.SAILING_BOARDED_BOAT, Set.of(Effect.ROUTE_INVALIDATING)), 21);

		verify(scheduler).restart("sailing varbit", 42, Targets.at(Set.of(7, 8)));
	}

	@Test
	public void sailingChangedKeepsTheKeyForNonVarbitFacts()
	{
		runningSearch(1, Targets.at(Set.of(2)));

		coordinator.sailingChanged(TestSailingChange.of("unlisted-key", Set.of(Effect.ROUTE_INVALIDATING)), WorldPointUtil.UNDEFINED);

		verify(scheduler).restart("unlisted-key", 1, Targets.at(Set.of(2)));
	}

	@Test
	public void sailingChangedWithoutRouteInvalidatingDoesNothing()
	{
		// An empty effect set — the identical re-read case — and a non-route
		// effect both admit nothing.
		coordinator.sailingChanged(TestSailingChange.of("varbit:" + VarbitID.SAILING_BOARDED_BOAT, Set.of()), WorldPointUtil.UNDEFINED);
		coordinator.sailingChanged(TestSailingChange.of("varbit:" + VarbitID.SAILING_BOARDED_BOAT, Set.of(Effect.DISPLAY_ONLY)), WorldPointUtil.UNDEFINED);

		verifyNoInteractions(scheduler);
	}

	@Test
	public void configChangedRestartsWithoutBackendPrepForThresholdKeys()
	{
		runningSearch(11, Targets.at(Set.of(13)));

		coordinator.configChanged(configChange("calculationCutoff"));

		verify(scheduler).restart("config: calculationCutoff", 11, Targets.at(Set.of(13)));
		verify(scheduler, never()).prepareBackend();
	}

	@Test
	public void playerStateChangedRestartsFromWhereThePlayerStands()
	{
		runningSearch(11, Targets.at(Set.of(13)));

		coordinator.playerStateChanged(21);

		verify(scheduler).restart("player state change", 21, Targets.at(Set.of(13)));
	}

	@Test
	public void playerStateChangedKeepsAStartThePlayerSet()
	{
		runningSearch(11, Targets.at(Set.of(13)));
		when(scheduler.isStartPointSet()).thenReturn(true);

		coordinator.playerStateChanged(21);

		verify(scheduler).restart("player state change", 11, Targets.at(Set.of(13)));
	}

	@Test
	public void playerStateChangedWithoutASearchDoesNothing()
	{
		coordinator.playerStateChanged(21);

		verify(scheduler, never()).restart(anyString(), anyInt(), any());
	}

	@Test
	public void configChangedRestartsWithoutBackendPrepForPlainRoutingKeys()
	{
		runningSearch(11, Targets.at(Set.of(13)));

		coordinator.configChanged(configChange("avoidWilderness"));

		verify(scheduler).restart("config: avoidWilderness", 11, Targets.at(Set.of(13)));
		verify(scheduler, never()).prepareBackend();
	}

	@Test
	public void configChangedDisplayOnlyDoesNothing()
	{
		coordinator.configChanged(configChange("cancelInstead"));

		verifyNoInteractions(scheduler);
	}

	// ---------------------------------------------------------------
	// Null facts and the benign-early guard
	// ---------------------------------------------------------------

	@Test
	public void nullFactsAreIgnoredByEveryProducerChannel()
	{
		coordinator.itemsChanged(null);
		coordinator.treeSetChanged(null);
		coordinator.sailingChanged(null, 21);
		coordinator.pohChanged(null);

		verifyNoInteractions(scheduler);
	}

	@Test
	public void restartCapableChannelsNoOpWithoutARunningSearch()
	{
		coordinator.treeSetChanged(
			TestTreeChange.of("profile", Set.of(Effect.ROUTE_INVALIDATING)));
		coordinator.sailingChanged(TestSailingChange.of(
			"varbit:" + VarbitID.SAILING_BOARDED_BOAT, Set.of(Effect.ROUTE_INVALIDATING)), WorldPointUtil.UNDEFINED);
		coordinator.configChanged(configChange("avoidWilderness"));
		coordinator.offRouteTick(WorldPointUtil.packWorldPoint(3100, 3200, 0), false, WorldPointUtil.UNDEFINED);

		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class), anyBoolean());
		verify(scheduler, never()).setTarget(anyInt());
	}

	// ---------------------------------------------------------------
	// Reason literals — the restart-log text the fact keys map to
	// ---------------------------------------------------------------

	@Test
	public void treeRestartReasonsKeepTheirLiterals()
	{
		runningSearch(1, Targets.at(Set.of(2)));

		coordinator.treeSetChanged(TestTreeChange.of("profile", Set.of(Effect.ROUTE_INVALIDATING)));
		coordinator.treeSetChanged(TestTreeChange.of("menu", Set.of(Effect.ROUTE_INVALIDATING)));
		coordinator.treeSetChanged(TestTreeChange.of("varbit:Etceteria", Set.of(Effect.ROUTE_INVALIDATING)));
		coordinator.treeSetChanged(TestTreeChange.of("unlisted-key", Set.of(Effect.ROUTE_INVALIDATING)));

		verify(scheduler).restart("profile change", 1, Targets.at(Set.of(2)));
		verify(scheduler).restart("spirit trees", 1, Targets.at(Set.of(2)));
		verify(scheduler).restart("spirit tree varbit", 1, Targets.at(Set.of(2)));
		verify(scheduler).restart("unlisted-key", 1, Targets.at(Set.of(2)));
	}

	@Test
	public void houseChangeReplansOnceFromThePlayerOnTheNextTick()
	{
		int player = WorldPointUtil.packWorldPoint(3100, 3200, 0);
		Targets targets = Targets.at(Set.of(WorldPointUtil.packWorldPoint(3300, 3300, 0)));
		runningSearch(1, targets);
		when(scheduler.isNearPath(anyInt())).thenReturn(true);

		coordinator.houseChanged();
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
		coordinator.offRouteTick(player, false, WorldPointUtil.UNDEFINED);
		coordinator.offRouteTick(player, false, WorldPointUtil.UNDEFINED);

		verify(scheduler, times(1)).restart("items changed", player, targets);
	}

	@Test
	public void houseChangeWithoutARunningSearchQueuesNothing()
	{
		coordinator.houseChanged();
		runningSearch(1, Targets.at(Set.of(2)));
		when(scheduler.isNearPath(anyInt())).thenReturn(true);
		coordinator.offRouteTick(WorldPointUtil.packWorldPoint(3100, 3200, 0), false, WorldPointUtil.UNDEFINED);

		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
	}

	@Test
	public void pohChangedIsLogOnlyAndNeverTouchesTheScheduler()
	{
		// Every POH label feeds the debug/warn log lines, not a scheduler
		// verb — including the contract-violating unhandled effect and the
		// empty-effects fact an identical re-read produces.
		coordinator.pohChanged(TestPohChange.of("profile", Set.of(Effect.DISPLAY_ONLY)));
		coordinator.pohChanged(TestPohChange.of("dialog", Set.of(Effect.DISPLAY_ONLY)));
		coordinator.pohChanged(TestPohChange.of("dialogLine", Set.of(Effect.DISPLAY_ONLY)));
		coordinator.pohChanged(TestPohChange.of("unlisted-key", Set.of(Effect.DISPLAY_ONLY)));
		coordinator.pohChanged(TestPohChange.of("dialog", Set.of(Effect.ELIGIBILITY_STALE)));
		coordinator.pohChanged(TestPohChange.of("dialog", Set.of()));

		verifyNoInteractions(scheduler);
	}

	// ---------------------------------------------------------------
	// Deferred work and tick ordering
	// ---------------------------------------------------------------

	@Test
	public void worldChangedDefersRefreshToTheNextTick()
	{
		coordinator.worldChanged(100);

		verify(scheduler).deferRefresh(101);
		verifyNoMoreInteractions(scheduler);
	}

	@Test
	public void gameTickDrainsDueTasks()
	{
		coordinator.gameTick(55);

		verify(scheduler).drainDueTasks(55);
		verifyNoMoreInteractions(scheduler);
	}

	@Test
	public void loginTransitionPrepsTheBackendAndDefersRefreshToTheNextTick()
	{
		coordinator.gameStateChanged(GameState.LOGGING_IN, 10);
		coordinator.gameStateChanged(GameState.LOADING, 11);
		coordinator.gameStateChanged(GameState.LOGGED_IN, 12);

		verify(scheduler).prepareBackend();
		verify(scheduler).deferRefresh(13);
	}

	@Test
	public void otherTransitionsOnlyUpdateTheMemory()
	{
		// Not LOGGING_IN -> LOADING -> LOGGED_IN, so no defer — and the
		// memory update means a following LOGGED_IN is still not a login.
		coordinator.gameStateChanged(GameState.LOGIN_SCREEN, 10);
		coordinator.gameStateChanged(GameState.LOADING, 11);
		coordinator.gameStateChanged(GameState.LOGGED_IN, 12);

		verify(scheduler, never()).prepareBackend();
		verify(scheduler, never()).deferRefresh(anyInt());
	}

	@Test
	public void offRouteTickDrainsNothingButKeepsTheOffRouteVerbs()
	{
		// The player is off the displayed route and cancel-instead is off:
		// the search restarts from the current position.
		int target = WorldPointUtil.packWorldPoint(3200, 3200, 0);
		int location = WorldPointUtil.packWorldPoint(1000, 1000, 0);
		runningSearch(50, Targets.at(Set.of(target)));
		when(scheduler.isStartPointSet()).thenReturn(false);
		when(scheduler.isNearPath(location)).thenReturn(false);
		config.set("cancelInstead", false);

		coordinator.offRouteTick(location, false, WorldPointUtil.UNDEFINED);

		verify(scheduler).restart("off route", location, Targets.at(Set.of(target)));
		verify(scheduler, never()).drainDueTasks(anyInt());
	}

	@Test
	public void offRouteCheckResumesWhenTheAnimationEnds()
	{
		int target = WorldPointUtil.packWorldPoint(3200, 3200, 0);
		int location = WorldPointUtil.packWorldPoint(1000, 1000, 0);
		Targets targets = Targets.at(Set.of(target));
		runningSearch(50, targets);
		when(scheduler.isNearPath(location)).thenReturn(false);

		coordinator.offRouteTick(location, true, WorldPointUtil.UNDEFINED);

		verify(scheduler, never()).isNearPath(location);
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
		verify(scheduler, never()).setTarget(anyInt());

		coordinator.offRouteTick(location, false, WorldPointUtil.UNDEFINED);

		verify(scheduler).restart("off route", location, targets);
	}

	@Test
	public void landingBackOnTheRouteKeepsThePath()
	{
		int start = WorldPointUtil.packWorldPoint(3295, 2704, 0);
		int midCrossing = WorldPointUtil.packWorldPoint(3295, 2706, 0);
		int landing = WorldPointUtil.packWorldPoint(3295, 2708, 0);
		int target = WorldPointUtil.packWorldPoint(3300, 2720, 0);
		runningSearch(start, Targets.at(Set.of(target)));
		when(scheduler.isNearPath(landing)).thenReturn(true);

		coordinator.offRouteTick(midCrossing, true, WorldPointUtil.UNDEFINED);
		coordinator.offRouteTick(landing, false, WorldPointUtil.UNDEFINED);

		verify(scheduler, never()).isNearPath(midCrossing);
		verify(scheduler).isNearPath(landing);
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
		verify(scheduler, never()).setTarget(anyInt());
	}

	@Test
	public void drainRunsBeforeTheOffRouteDecision()
	{
		// The tick's drain position precedes the off-route decision, matching
		// the shell's call order — the spirit-tree observation between them is
		// the producer's own declare, not part of either verb.
		int target = WorldPointUtil.packWorldPoint(3200, 3200, 0);
		int location = WorldPointUtil.packWorldPoint(1000, 1000, 0);
		runningSearch(50, Targets.at(Set.of(target)));
		when(scheduler.isStartPointSet()).thenReturn(false);
		when(scheduler.isNearPath(location)).thenReturn(false);
		config.set("cancelInstead", false);

		coordinator.gameTick(20);
		coordinator.offRouteTick(location, false, WorldPointUtil.UNDEFINED);

		InOrder order = inOrder(scheduler);
		order.verify(scheduler).drainDueTasks(20);
		order.verify(scheduler).isNearPath(location);
		order.verify(scheduler).restart("off route", location, Targets.at(Set.of(target)));
	}

	@Test
	public void reachingATargetTileClearsThePathEvenDuringAnAnimation()
	{
		int target = WorldPointUtil.packWorldPoint(3200, 3200, 0);
		int location = WorldPointUtil.packWorldPoint(3200, 3201, 0);
		runningSearch(50, Targets.at(Set.of(target)));
		config.set("finishDistance", 10);

		coordinator.offRouteTick(location, true, WorldPointUtil.UNDEFINED);

		verify(scheduler).setTarget(WorldPointUtil.UNDEFINED);
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class), anyBoolean());
	}

	@Test
	public void cancelInsteadClearsRatherThanRestarts()
	{
		int target = WorldPointUtil.packWorldPoint(3200, 3200, 0);
		int location = WorldPointUtil.packWorldPoint(1000, 1000, 0);
		runningSearch(50, Targets.at(Set.of(target)));
		when(scheduler.isStartPointSet()).thenReturn(false);
		when(scheduler.isNearPath(location)).thenReturn(false);
		config.set("cancelInstead", true);
		ConfigChanged republish = new ConfigChanged();
		republish.setGroup("shortestpath");
		republish.setKey("cancelInstead");
		settings.onConfigChanged(republish);

		coordinator.offRouteTick(location, true, WorldPointUtil.UNDEFINED);
		verify(scheduler, never()).setTarget(anyInt());

		coordinator.offRouteTick(location, false, WorldPointUtil.UNDEFINED);

		verify(scheduler).setTarget(WorldPointUtil.UNDEFINED);
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class), anyBoolean());
	}

	// ---------------------------------------------------------------
	// The sailing reached-verdict branch
	// ---------------------------------------------------------------

	@Test
	public void sailingSearchReachedItsTargetClearsThePath()
	{
		// A route ending at sea arrives once the live boat's hull covers a target —
		// the search's own verdict is not trusted, so the coordinator checks
		// the boat's position and heading supplied by the shell.
		int target = WorldPointUtil.packWorldPoint(3200, 3200, 0);
		int location = WorldPointUtil.packWorldPoint(1000, 1000, 0);
		int boat = WorldPointUtil.packWorldPoint(3200, 3201, 0);
		ActiveSearch sailingSearch = mock(ActiveSearch.class);
		search = sailingSearch;
		runningSearch(50, Targets.at(Set.of(target)));
		config.set("finishDistance", 10);
		when(sailingSearch.sailingArrivedTarget(boat)).thenReturn(target);

		coordinator.offRouteTick(location, false, boat);

		verify(scheduler).setTarget(WorldPointUtil.UNDEFINED);
		verify(scheduler, never()).isNearPath(anyInt());
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class), anyBoolean());
	}

	@Test
	public void sailingSearchNotArrivedFallsThroughToTheDistanceCheck()
	{
		// Without hull coverage of a target the sailing branch declines and
		// the ordinary target-distance check decides — here the player is
		// close enough to the target to clear.
		int target = WorldPointUtil.packWorldPoint(3200, 3200, 0);
		int location = WorldPointUtil.packWorldPoint(3200, 3201, 0);
		int boat = WorldPointUtil.packWorldPoint(1500, 1500, 0);
		ActiveSearch sailingSearch = mock(ActiveSearch.class);
		search = sailingSearch;
		runningSearch(50, Targets.at(Set.of(target)));
		config.set("finishDistance", 10);
		when(sailingSearch.sailingArrivedTarget(boat)).thenReturn(WorldPointUtil.UNDEFINED);

		coordinator.offRouteTick(location, false, boat);

		verify(scheduler).setTarget(WorldPointUtil.UNDEFINED);
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class), anyBoolean());
	}

	// ---------------------------------------------------------------
	// Plugin-message target requests
	// ---------------------------------------------------------------

	@Test
	public void targetRequestRestartsFromTheMessageStart()
	{
		coordinator.targetRequest(5, Targets.at(Set.of(9)));

		verify(scheduler).restart("plugin message", 5, Targets.at(Set.of(9)), false);
	}

	@Test
	public void targetRequestWithEmptyTargetsReusesTheRunningOnes()
	{
		runningSearch(5, Targets.at(Set.of(3, 4)));

		coordinator.targetRequest(5, Targets.NONE);

		verify(scheduler).restart("plugin message", 5, Targets.at(Set.of(3, 4)), true);
	}

	// ---------------------------------------------------------------
	// Item panels: item changes while one is open re-plan from the player's tile
	// ---------------------------------------------------------------

	private static final int TARGET = WorldPointUtil.packWorldPoint(3200, 3200, 0);
	private static final int AT_BANK = WorldPointUtil.packWorldPoint(3185, 3436, 0);

	private void standingOnTheRoute()
	{
		runningSearch(50, Targets.at(Set.of(TARGET)));
		when(scheduler.isNearPath(AT_BANK)).thenReturn(true);
	}

	private static ItemChange inventoryChanged()
	{
		return TestItemChange.of("container:" + InventoryID.INV, Set.of(Effect.ELIGIBILITY_STALE));
	}

	/** One off-route tick with the player standing at the bank. */
	private void tick()
	{
		coordinator.offRouteTick(AT_BANK, false, WorldPointUtil.UNDEFINED);
	}

	@Test
	public void depositingReplansOnceOnTheNextTick()
	{
		standingOnTheRoute();

		coordinator.widgetLoaded(InterfaceID.BANK_DEPOSITBOX);
		coordinator.itemsChanged(inventoryChanged());
		coordinator.itemsChanged(inventoryChanged());
		tick();
		tick();

		verify(scheduler).restart("items changed", AT_BANK, Targets.at(Set.of(TARGET)));
	}

	@Test
	public void openingTheBankReplans()
	{
		// The bank's contents are only known once it opens
		standingOnTheRoute();

		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		tick();

		verify(scheduler).restart("items changed", AT_BANK, Targets.at(Set.of(TARGET)));
	}

	@Test
	public void buyingThenClosingTheShopInOneTickStillReplans()
	{
		standingOnTheRoute();

		coordinator.widgetLoaded(InterfaceID.SHOPMAIN);
		coordinator.itemsChanged(inventoryChanged());
		coordinator.widgetClosed(InterfaceID.SHOPMAIN);
		tick();

		verify(scheduler).restart("items changed", AT_BANK, Targets.at(Set.of(TARGET)));
	}

	@Test
	public void aBankChangeWhileTheBankIsOpenReplansOnTheNextTick()
	{
		standingOnTheRoute();

		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		tick();
		coordinator.itemsChanged(TestItemChange.of("container:" + InventoryID.BANK, Set.of(Effect.ELIGIBILITY_STALE)));
		tick();

		verify(scheduler, times(2)).restart("items changed", AT_BANK, Targets.at(Set.of(TARGET)));
	}

	@Test
	public void theDrainAfterTheBankClosesDoesNotReplan()
	{
		standingOnTheRoute();

		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		tick();
		coordinator.widgetClosed(InterfaceID.BANKMAIN);
		coordinator.itemsChanged(TestItemChange.of("container:" + InventoryID.BANK, Set.of(Effect.ELIGIBILITY_STALE)));
		tick();

		verify(scheduler, times(1)).restart("items changed", AT_BANK, Targets.at(Set.of(TARGET)));
	}

	@Test
	public void itemChangesWithNoPanelOpenDoNotReplan()
	{
		// Eating or drinking along the route changes the inventory too
		standingOnTheRoute();

		coordinator.itemsChanged(inventoryChanged());
		tick();

		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
	}

	@Test
	public void itemReplansKeepASetStartPoint()
	{
		standingOnTheRoute();
		when(scheduler.isStartPointSet()).thenReturn(true);

		coordinator.widgetLoaded(InterfaceID.SHOPMAIN);
		coordinator.itemsChanged(inventoryChanged());
		tick();

		verify(scheduler).restart("items changed", 50, Targets.at(Set.of(TARGET)));
	}

	@Test
	public void openingAPanelWithNoRouteLeavesNoReplanForTheNextRoute()
	{
		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		standingOnTheRoute();
		tick();

		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
	}

	@Test
	public void itemChangesInAPanelWithNoRouteLeaveNoReplanForTheNextRoute()
	{
		// The panel is already tracked when the route starts, so only the search check stops the flag
		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		coordinator.itemsChanged(inventoryChanged());
		standingOnTheRoute();
		tick();

		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
	}

	@Test
	public void anItemReplanOutranksCancellingAnOffRouteRoute()
	{
		runningSearch(50, Targets.at(Set.of(TARGET)));
		when(scheduler.isNearPath(AT_BANK)).thenReturn(false);
		config.set("cancelInstead", true);

		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		tick();

		verify(scheduler).restart("items changed", AT_BANK, Targets.at(Set.of(TARGET)));
		verify(scheduler, never()).setTarget(anyInt());
	}

	@Test
	public void anItemReplanOffRouteIsTheOnlyRestart()
	{
		runningSearch(50, Targets.at(Set.of(TARGET)));
		when(scheduler.isNearPath(AT_BANK)).thenReturn(false);
		config.set("cancelInstead", false);

		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		tick();

		verify(scheduler).restart("items changed", AT_BANK, Targets.at(Set.of(TARGET)));
		verify(scheduler, times(1)).restart(anyString(), anyInt(), any(Targets.class));
	}

	private void assertStateForgetsOpenPanels(GameState state)
	{
		standingOnTheRoute();

		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		coordinator.gameStateChanged(state, 10);
		coordinator.itemsChanged(inventoryChanged());
		tick();

		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
	}

	@Test
	public void loggingOutForgetsOpenPanels()
	{
		assertStateForgetsOpenPanels(GameState.LOGIN_SCREEN);
	}

	@Test
	public void hoppingForgetsOpenPanels()
	{
		assertStateForgetsOpenPanels(GameState.HOPPING);
	}

	@Test
	public void losingTheConnectionForgetsOpenPanels()
	{
		assertStateForgetsOpenPanels(GameState.CONNECTION_LOST);
	}

	@Test
	public void ordinaryStateChangesKeepOpenPanels()
	{
		standingOnTheRoute();

		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		tick();
		coordinator.gameStateChanged(GameState.LOADING, 21);
		coordinator.gameStateChanged(GameState.LOGGED_IN, 22);
		coordinator.itemsChanged(inventoryChanged());
		tick();

		verify(scheduler, times(2)).restart("items changed", AT_BANK, Targets.at(Set.of(TARGET)));
	}

	/**
	 * Opening the panel re-plans, an item change while it is open re-plans
	 * again, and once it is closed item changes no longer do.
	 */
	private void assertPanelTracksItemChanges(int panel)
	{
		standingOnTheRoute();

		coordinator.widgetLoaded(panel);
		tick();
		coordinator.itemsChanged(inventoryChanged());
		tick();
		coordinator.widgetClosed(panel);
		coordinator.itemsChanged(inventoryChanged());
		tick();

		verify(scheduler, times(2)).restart("items changed", AT_BANK, Targets.at(Set.of(TARGET)));
	}

	@Test
	public void theBankIsAnItemPanel()
	{
		assertPanelTracksItemChanges(InterfaceID.BANKMAIN);
	}

	@Test
	public void theDepositBoxIsAnItemPanel()
	{
		assertPanelTracksItemChanges(InterfaceID.BANK_DEPOSITBOX);
	}

	@Test
	public void theSharedBankIsAnItemPanel()
	{
		assertPanelTracksItemChanges(InterfaceID.SHARED_BANK);
	}

	@Test
	public void theShopIsAnItemPanel()
	{
		assertPanelTracksItemChanges(InterfaceID.SHOPMAIN);
	}

	@Test
	public void theGrandExchangeOffersAreAnItemPanel()
	{
		assertPanelTracksItemChanges(InterfaceID.GE_OFFERS);
	}

	@Test
	public void theGrandExchangeCollectionIsAnItemPanel()
	{
		assertPanelTracksItemChanges(InterfaceID.GE_COLLECT);
	}

	@Test
	public void otherInterfacesAreNotItemPanels()
	{
		standingOnTheRoute();

		coordinator.widgetLoaded(InterfaceID.TOPLEVEL);
		coordinator.itemsChanged(inventoryChanged());
		tick();

		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
	}

	// ---------------------------------------------------------------
	// Inside the player-owned house: routes model it as its landing tile
	// ---------------------------------------------------------------

	private static final int POH_LANDING = WorldPointUtil.packWorldPoint(PohService.POH_LANDING_X, PohService.POH_LANDING_Y, 0);
	private static final int IN_THE_HOUSE = WorldPointUtil.packWorldPoint(1922, 7051, 1);

	@Test
	public void arrivingInTheHouseDoesNotRestartARouteThroughTheLanding()
	{
		runningSearch(50, Targets.at(Set.of(TARGET)));
		when(scheduler.isNearPath(POH_LANDING)).thenReturn(true);
		config.set("cancelInstead", false);

		coordinator.offRouteTick(IN_THE_HOUSE, false, WorldPointUtil.UNDEFINED);

		verify(scheduler).isNearPath(POH_LANDING);
		verify(scheduler, never()).isNearPath(IN_THE_HOUSE);
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
		verify(scheduler, never()).setTarget(anyInt());
	}

	@Test
	public void reachingATargetInsideTheHouseClearsTheRouteOnTheRealTile()
	{
		// The arrival check runs before the house counts as its landing tile, so a target inside it can be reached
		runningSearch(50, Targets.at(Set.of(IN_THE_HOUSE)));
		config.set("finishDistance", 10);

		coordinator.offRouteTick(IN_THE_HOUSE, false, WorldPointUtil.UNDEFINED);

		verify(scheduler).setTarget(WorldPointUtil.UNDEFINED);
		verify(scheduler, never()).isNearPath(anyInt());
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
	}

	@Test
	public void anOffRouteRestartInsideTheHouseStartsAtTheLanding()
	{
		runningSearch(50, Targets.at(Set.of(TARGET)));
		when(scheduler.isNearPath(POH_LANDING)).thenReturn(false);
		config.set("cancelInstead", false);

		coordinator.offRouteTick(IN_THE_HOUSE, false, WorldPointUtil.UNDEFINED);

		verify(scheduler).restart("off route", POH_LANDING, Targets.at(Set.of(TARGET)));
	}

	@Test
	public void anItemReplanInsideTheHouseStartsAtTheLanding()
	{
		runningSearch(50, Targets.at(Set.of(TARGET)));
		when(scheduler.isNearPath(POH_LANDING)).thenReturn(true);

		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		coordinator.offRouteTick(IN_THE_HOUSE, false, WorldPointUtil.UNDEFINED);

		verify(scheduler).restart("items changed", POH_LANDING, Targets.at(Set.of(TARGET)));
	}

	@Test
	public void insideTheHouseWhileBusyDoesNotRestartOrCheckTheRoute()
	{
		runningSearch(50, Targets.at(Set.of(TARGET)));

		coordinator.offRouteTick(IN_THE_HOUSE, true, WorldPointUtil.UNDEFINED);

		verify(scheduler, never()).isNearPath(anyInt());
		verify(scheduler, never()).restart(anyString(), anyInt(), any(Targets.class));
	}

	@Test
	public void anItemReplanRunsWhileBusyAndStartsAtTheLanding()
	{
		runningSearch(50, Targets.at(Set.of(TARGET)));

		coordinator.widgetLoaded(InterfaceID.BANKMAIN);
		coordinator.offRouteTick(IN_THE_HOUSE, true, WorldPointUtil.UNDEFINED);

		verify(scheduler).restart("items changed", POH_LANDING, Targets.at(Set.of(TARGET)));
	}

	@Test
	public void aTileJustOutsideTheHouseKeepsItsOwnLocation()
	{
		int outside = WorldPointUtil.packWorldPoint(2048, 7051, 0);
		runningSearch(50, Targets.at(Set.of(TARGET)));
		when(scheduler.isNearPath(outside)).thenReturn(false);
		config.set("cancelInstead", false);

		coordinator.offRouteTick(outside, false, WorldPointUtil.UNDEFINED);

		verify(scheduler).restart("off route", outside, Targets.at(Set.of(TARGET)));
	}
}
