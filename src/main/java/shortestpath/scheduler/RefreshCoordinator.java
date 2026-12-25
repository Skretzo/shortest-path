package shortestpath.scheduler;

import java.util.*;
import javax.inject.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.GameState;
import net.runelite.api.gameval.InterfaceID;
import shortestpath.settings.*;
import shortestpath.WorldPointUtil;
import shortestpath.items.ItemChange;
import shortestpath.pathfinder.*;
import shortestpath.poh.*;
import shortestpath.sailing.SailingChange;
import shortestpath.spirittree.TreeChange;

/**
 * Owns the "state changed, so what recomputes" policy: producer-declared change
 * facts and client events arrive on the typed channels below and are mapped to
 * scheduler verbs. This is the scheduler's sole policy caller — the verbs it
 * invokes are package-private so the rule is compiler-enforced. The
 * coordinator holds no lock; every channel runs on the client thread where the
 * shell's event handlers ran before it, and the only state it carries is the
 * game-state transition memory that moved with the login gate and the open
 * item panels, whose item re-plans it queues for the next tick.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class RefreshCoordinator
{
	/**
	 * The restart reasons the tree channel reproduces, keyed by the
	 * {@link TreeChange} key. {@code "varbit:<patch>"} keys match by prefix in
	 * {@link #treeRestartReason}, not by this map.
	 */
	private static final Map<String, String> TREE_RESTART_REASONS = Map.of(
		"profile", "profile change",
		"menu", "spirit trees");

	/**
	 * The log labels the POH channel reproduces, keyed by the {@link PohChange}
	 * key. The channel is log-only — the labels feed the debug/warn lines, not
	 * restarts.
	 */
	private static final Map<String, String> POH_LOG_LABELS = Map.of(
		"profile", "profile load",
		"dialog", "nexus dialog",
		"dialogLine", "nexus dialog line");

	/**
	 * While one of these is open, any item change re-plans the route on the next tick, since the
	 * route may rely on items that were put away or could use ones taken out. Opening one re-plans
	 * too, since that is when its contents become known.
	 */
	private static final Set<Integer> ITEM_PANELS = Set.of(InterfaceID.BANKMAIN, InterfaceID.BANK_DEPOSITBOX,
		InterfaceID.SHARED_BANK, InterfaceID.SHOPMAIN, InterfaceID.GE_OFFERS, InterfaceID.GE_COLLECT);

	private static final int POH_LANDING = WorldPointUtil.packWorldPoint(PohService.POH_LANDING_X, PohService.POH_LANDING_Y, 0);

	private final PathScheduler scheduler;
	private final Settings settings;

	private final Set<Integer> openItemPanels = new HashSet<>();
	// Item re-plans wait for the next tick, which knows where the player stands and folds the
	// changes of one tick into a single restart
	private boolean itemReplanPending = false;

	// The login transition memory for gameStateChanged's three-state gate.
	private GameState lastGameState = null;
	private GameState lastLastGameState = null;

	/**
	 * Maps an item-state change fact to its follow-up actions: the declared
	 * {@link Effect#ELIGIBILITY_STALE} effect lazily rebuilds the eligibility
	 * snapshot, and any item change while an item panel is open queues a re-plan
	 * for the next tick. {@code null} facts admit nothing and map to no action.
	 */
	public void itemsChanged(ItemChange change)
	{
		if (change == null)
		{
			return;
		}
		if (change.getEffects().contains(Effect.ELIGIBILITY_STALE))
		{
			scheduler.invalidateEligibility();
		}
		if (!openItemPanels.isEmpty() && scheduler.getActiveSearch() != null)
		{
			itemReplanPending = true;
		}
	}

	/**
	 * What the player's house has changed. Re-plans on the next tick like an item change, since the
	 * house is read while the player stands in it, far from where the route started.
	 */
	public void houseChanged()
	{
		itemReplanPending |= scheduler.getActiveSearch() != null;
	}

	/**
	 * Tracks open item panels. Opening any of them also re-plans the route, since that's when its
	 * contents become known.
	 */
	public void widgetLoaded(int groupId)
	{
		if (ITEM_PANELS.contains(groupId))
		{
			openItemPanels.add(groupId);
			itemReplanPending |= scheduler.getActiveSearch() != null;
		}
	}

	/**
	 * Stops tracking a closed item panel. A re-plan already queued for the next tick still runs.
	 */
	public void widgetClosed(int groupId)
	{
		openItemPanels.remove(groupId);
	}

	/**
	 * Maps a spirit-tree change fact to its follow-up actions: the declared
	 * {@link Effect#ROUTE_INVALIDATING} effect restarts pathfinding with the
	 * running search's own start and targets. {@code null} facts admit nothing
	 * and map to no action, and with no search running the declare is a no-op.
	 */
	public void treeSetChanged(TreeChange change)
	{
		if (change != null
			&& change.getEffects().contains(Effect.ROUTE_INVALIDATING)
			&& scheduler.getActiveSearch() != null)
		{
			ActiveSearch pathfinder = scheduler.getActiveSearch();
			scheduler.restart(treeRestartReason(change.getKey()), pathfinder.getStart(), pathfinder.getTargets());
		}
	}

	/**
	 * Maps a sailing-state change fact to its follow-up actions: boarding,
	 * disembarking, or a hull/speed change invalidates the shown route, so
	 * the declared {@link Effect#ROUTE_INVALIDATING} effect restarts
	 * pathfinding with the running search's targets, from where the player
	 * stands now: the old start may be far behind, and a route from there is
	 * dropped as off route at once. A start the player set is kept. {@code
	 * null} facts admit nothing and map to no action, and with no search
	 * running the declare is a no-op.
	 */
	public void sailingChanged(SailingChange change, int playerLocation)
	{
		if (change != null
			&& change.getEffects().contains(Effect.ROUTE_INVALIDATING)
			&& scheduler.getActiveSearch() != null)
		{
			// A boat-state change is not an off-route drift, so the
			// cancelInstead config does not gate this channel — the restart
			// mapping mirrors treeSetChanged exactly.
			// Boarding the boat the route sails, where it boards, or leaving it where the route lands, keeps the route
			if (!scheduler.isStartPointSet() && scheduler.routeStillFits(playerLocation))
			{
				log.debug("Sailing change keeps the route: {}", change.getKey());
				return;
			}
			ActiveSearch pathfinder = scheduler.getActiveSearch();
			int start = scheduler.isStartPointSet() || playerLocation == WorldPointUtil.UNDEFINED
				? pathfinder.getStart() : playerLocation;
			scheduler.restart(sailingRestartReason(change.getKey()), start, pathfinder.getTargets());
		}
	}

	/**
	 * Maps a POH change fact to its follow-up actions. {@link
	 * Effect#DISPLAY_ONLY} carries no action — the keybind map is read lazily
	 * by the display path, which sees it hot by reference — so it is logged and
	 * nothing else runs; any other effect violates the service contract and is
	 * surfaced rather than silently swallowed.
	 */
	public void pohChanged(PohChange change)
	{
		if (change == null || change.getEffects().isEmpty())
		{
			return;
		}
		String why = POH_LOG_LABELS.getOrDefault(change.getKey(), change.getKey());
		for (Effect effect : change.getEffects())
		{
			if (Effect.DISPLAY_ONLY.equals(effect))
			{
				log.debug("POH display refresh: {}", why);
			}
			else
			{
				log.warn("Unhandled POH change effect {} ({})", effect, why);
			}
		}
	}

	/**
	 * Maps a config change fact to its follow-up actions: a routing-input
	 * change restarts the running search. {@link Effect#DISPLAY_ONLY} maps to no action.
	 */
	public void configChanged(ConfigChange change)
	{
		Set<Effect> effects = change.getEffects();

		// A routing input changed; rerun pathfinding
		if (effects.contains(Effect.ROUTE_INVALIDATING) && scheduler.getActiveSearch() != null)
		{
			ActiveSearch pathfinder = scheduler.getActiveSearch();
			scheduler.restart("config: " + change.getKey(), pathfinder.getStart(), pathfinder.getTargets());
		}
	}

	/**
	 * The player did something that changes which transports the route may
	 * use: switched spellbook, or put on or took off the penguin suit. The
	 * running search restarts from where the player stands now — the change
	 * happens there, and the old start may be far behind — unless the player
	 * set the start themselves.
	 */
	public void playerStateChanged(int playerLocation)
	{
		ActiveSearch pathfinder = scheduler.getActiveSearch();
		if (pathfinder == null)
		{
			return;
		}
		int start = scheduler.isStartPointSet() || playerLocation == WorldPointUtil.UNDEFINED
			? pathfinder.getStart() : playerLocation;
		scheduler.restart("player state change", start, pathfinder.getTargets());
	}

	/**
	 * A config-profile switch: warms the backend again and restarts the
	 * running search, if any. Returns whether a search was restarted so the
	 * shell can queue its no-search config refresh fallback itself.
	 */
	public boolean profileChanged()
	{
		scheduler.prepareBackend();
		ActiveSearch pathfinder = scheduler.getActiveSearch();
		if (pathfinder == null)
		{
			return false;
		}
		scheduler.restart("configuration profile change", pathfinder.getStart(), pathfinder.getTargets());
		return true;
	}

	/**
	 * A world hop queues a config refresh for the next client tick, once the
	 * new world's type (e.g. seasonal) has settled and league-mode
	 * auto-detection can re-resolve.
	 */
	public void worldChanged(int tick)
	{
		scheduler.deferRefresh(tick + 1);
	}

	/**
	 * A {@code LOGGING_IN} → {@code LOADING} → {@code LOGGED_IN} login
	 * transition warms the backend and queues a config refresh for the next
	 * client tick, once the fresh profile's state is readable — the statics
	 * build needs resources that only exist after login. Reaching the login
	 * screen, hopping or losing the connection also forgets the open item
	 * panels and any queued item re-plan, since panels can vanish without a
	 * closed event. Other transitions only update the transition memory.
	 */
	public void gameStateChanged(GameState state, int tick)
	{
		// Panels can close without a closed event when the client logs out or hops, so start over
		if (GameState.LOGIN_SCREEN.equals(state) || GameState.HOPPING.equals(state)
			|| GameState.CONNECTION_LOST.equals(state))
		{
			openItemPanels.clear();
			itemReplanPending = false;
		}

		GameState previousGameState = lastGameState;
		GameState previousPreviousGameState = lastLastGameState;
		lastLastGameState = lastGameState;
		lastGameState = state;

		if (!GameState.LOGGING_IN.equals(previousPreviousGameState)
			|| !GameState.LOADING.equals(previousGameState)
			|| !GameState.LOGGED_IN.equals(lastGameState))
		{
			return;
		}

		scheduler.prepareBackend();
		scheduler.deferRefresh(tick + 1);
	}

	/**
	 * Runs the deferred-work queue at the tick's drain position. The spirit-tree
	 * observation and the off-route decision occupy their own positions in the
	 * shell's tick sequence, before and after this call respectively.
	 */
	public void gameTick(int tick)
	{
		scheduler.drainDueTasks(tick);
	}

	/**
	 * The tick's off-route decision: when the player reaches a target tile the
	 * path is cleared, and when the player strays too far from the displayed
	 * route the search either clears or restarts from the current position,
	 * per config. With no running search there is nothing to guard — the shell
	 * already declined the tick, and the re-read below keeps that no-op exact.
	 * It also runs the item re-plans queued since the last tick. A player inside
	 * the house counts as standing on its landing tile for the off-route decision
	 * and for every restart start.
	 */
	public void offRouteTick(int currentLocation, boolean inAction, int boatLocation)
	{
		boolean itemReplan = itemReplanPending;
		itemReplanPending = false;
		ActiveSearch pathfinder = scheduler.getActiveSearch();
		if (pathfinder == null)
		{
			return;
		}

		// A route that ends at sea arrives with the boat within its hull's reach of the target, which on
		// a long hull is farther than the reached distance — check the live boat rather than the
		// player's tile, and not the search's verdict: that says a route was found, not that it sailed
		// there. The reached-distance check below still runs for goal-tile arrivals and disembarking.
		// Aboard, the boat moves the player along the route whatever animation they are in
		boolean sailing = boatLocation != WorldPointUtil.UNDEFINED;
		if (settings.num(ConfigKey.FINISH_DISTANCE) >= 0
			&& sailing && pathfinder.sailingArrivedTarget(boatLocation) != WorldPointUtil.UNDEFINED)
		{
			scheduler.setTarget(WorldPointUtil.UNDEFINED);
			return;
		}

		for (int target : pathfinder.getTargets().points())
		{
			if (WorldPointUtil.distanceBetween(currentLocation, target) < settings.num(ConfigKey.FINISH_DISTANCE))
			{
				scheduler.setTarget(WorldPointUtil.UNDEFINED);
				return;
			}
		}

		// Routes model the whole house as its landing tile, so inside the house the player counts as
		// standing there: arriving by tablet is on the route, and a re-plan never starts from a house
		// tile that would send the search back through the house
		int location = PohService.isInsidePoh(WorldPointUtil.unpackWorldX(currentLocation),
			WorldPointUtil.unpackWorldY(currentLocation)) ? POH_LANDING : currentLocation;

		if (itemReplan)
		{
			// From where the player stands, like an off-route restart: they walked to the panel
			// after the route was planned
			int start = scheduler.isStartPointSet() ? pathfinder.getStart() : location;
			scheduler.restart("items changed", start, pathfinder.getTargets());
			return;
		}

		// Shortcuts can move the player through tiles omitted from the route, even between animations.
		if ((!inAction || sailing) && !scheduler.isStartPointSet() && !scheduler.isNearPath(location))
		{
			if (settings.bool(ConfigKey.CANCEL_INSTEAD))
			{
				scheduler.setTarget(WorldPointUtil.UNDEFINED);
				return;
			}
			scheduler.restart("off route", location, pathfinder.getTargets());
		}
	}

	/**
	 * A plugin message asking for a path to {@code targets} from {@code start}.
	 * An empty target set re-uses the running search's targets — the
	 * recompute-on-same-targets restart the message surface relies on.
	 */
	public void targetRequest(int start, Targets targets)
	{
		ActiveSearch pathfinder = scheduler.getActiveSearch();
		boolean useOld = targets.isEmpty() && pathfinder != null;
		scheduler.restart("plugin message", start, useOld ? pathfinder.getTargets() : targets, useOld);
	}

	/**
	 * The restart reason for a spirit-tree fact: the literal the shell used to
	 * supply at the declare site, derived from the fact's key so the debug
	 * panel's restart log keeps its familiar text.
	 */
	private static String treeRestartReason(String key)
	{
		if (key.startsWith("varbit:"))
		{
			return "spirit tree varbit";
		}
		return TREE_RESTART_REASONS.getOrDefault(key, key);
	}

	/**
	 * The restart reason for a sailing fact: the literal the debug panel's
	 * restart log is read against, derived from the fact's key so the log
	 * keeps its familiar text.
	 */
	private static String sailingRestartReason(String key)
	{
		if (key.startsWith("varbit:"))
		{
			return "sailing varbit";
		}
		return key;
	}
}
