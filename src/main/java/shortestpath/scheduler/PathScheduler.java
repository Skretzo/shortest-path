package shortestpath.scheduler;

import shortestpath.settings.*;
import com.google.common.util.concurrent.ThreadFactoryBuilder;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;
import javax.inject.*;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.ui.overlay.worldmap.*;
import net.runelite.client.util.ImageUtil;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.*;
import shortestpath.pathfinder.sailing.*;
import shortestpath.pathfinder.astar.AStarRoutingSession;
import shortestpath.sailing.*;

/**
 * Owns the plugin's pathfinding concurrency: the single-worker executor, the mutex that pairs
 * the displayed search with its future and the queued queries, the deferred-tick work queue,
 * and the target/start marker state. The plugin shell forwards user and plugin-message intents
 * here and answers callers through the narrow {@link QueryResponder} seam. This package is a
 * leaf: nothing here may reference the plugin type.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PathScheduler
{
	private static final BufferedImage MARKER_IMAGE = ImageUtil.loadImageResource(PathScheduler.class, "/shortestpath/marker.png");
	private final List<Integer> pendingTasks = new ArrayList<>(3);
	private final Object pathfinderMutex = new Object();

	private final Client client;
	private final ClientThread clientThread;
	private final Settings settings;
	private final WorldMapPointManager worldMapPointManager;
	private final DebugState debugState;

	// Late-bound by attach(): the shell still owns PathfinderConfig construction and the
	// plugin-message surface, so they cannot ride the constructor. The sailing service
	// joins them for the same reason — injecting it here would close the
	// SailingService -> RefreshCoordinator -> PathScheduler Guice cycle.
	private PathfinderConfig pathfinderConfig;
	private SailingService sailing;
	private QueryResponder responder;

	private WorldMapPoint marker;
	// Where the open world map draws a tile; the plugin sets it, as the scheduler stays clear of widgets
	@Setter
	private IntUnaryOperator mapPosition = IntUnaryOperator.identity();
	private int lastLocation = WorldPointUtil.packWorldPoint(0, 0, 0);
	private ExecutorService pathfindingExecutor = Executors.newSingleThreadExecutor();
	private Future<?> pathfinderFuture;
	// Queries in flight or still queued, guarded by pathfinderMutex. Used both to answer callers
	// whose query never ran and to know whether a search is reading the transport availability.
	private final Map<ActiveSearch, QueryTask> queries = new LinkedHashMap<>();
	// Volatile because the render thread reads it (through getActiveSearch() and friends)
	// while restarts write it on the client thread under pathfinderMutex.
	private volatile ActiveSearch pathfinder;
	private AStarRoutingStaticProvider aStarRoutingStatic;
	private final AStarRoutingSession aStarRoutingSession = new AStarRoutingSession();
	@Getter(AccessLevel.PACKAGE) private boolean startPointSet = false;
	// Where the boat sat within its tile when the sailing search started, in local units from the tile centre
	@Getter private volatile int sailingPivotX;
	@Getter private volatile int sailingPivotY;

	/**
	 * Binds the shell-owned pieces the scheduler needs: the pathfinder config the shell builds in
	 * startUp, the sailing service, and the plugin-message responder. Called
	 * before anything can elicit a search.
	 */
	public void attach(PathfinderConfig pathfinderConfig, SailingService sailing, QueryResponder responder)
	{
		this.pathfinderConfig = pathfinderConfig;
		this.sailing = sailing;
		this.responder = responder;
	}

	/**
	 * Starts a search for {@code ends} once the client thread is free, which is after every plugin has handled the tick.
	 *
	 * @param keepsTargets whether this plans the shown path again or adds to it, instead of replacing it. Such a restart is
	 *     dropped when a newer path or a clear gets in first, as the path it was for is gone
	 */
	void restart(String reason, int start, Targets ends, boolean keepsTargets)
	{
		debugState.restartRequested(reason, client.getTickCount());
		List<PathStep> previousPath;
		Targets previousTargets;
		synchronized (pathfinderMutex)
		{
			previousPath = pathfinder == null ? null : pathfinder.getPath();
			previousTargets = shownTargets();
			if (pathfinder != null)
			{
				pathfinder.cancel();
				// pathfinderFuture is null when a submit threw before the
				// assignment (e.g. executor shutting down mid-restart).
				if (pathfinderFuture != null)
				{
					pathfinderFuture.cancel(true);
				}
				debugState.searchCancelled(pathfinder);
			}
			// The displayed path wins over pending queries: it refreshes the transport
			// availability, which a running query would otherwise read mid-search, and queued
			// queries would delay it on the shared single thread.
			cancelQueries("CANCELLED");

			ensurePathfindingExecutor();
		}

		clientThread.invokeLater(() ->
		{
			try
			{
				startPathfinding(start, ends, keepsTargets, previousPath, previousTargets);
			}
			catch (RuntimeException error)
			{
				debugState.clientError(error, client.getTickCount());
				debugState.restartOutcome("failed: " + DebugState.describe(error));
				throw error;
			}
		});
	}

	private void startPathfinding(int start, Targets requestedEnds, boolean keepsTargets,
		List<PathStep> previousPath, Targets previousTargets)
	{
		synchronized (pathfinderMutex)
		{
			if (keepsTargets && !Objects.equals(shownTargets(), previousTargets))
			{
				debugState.restartOutcome("dropped for a newer path or clear");
				return;
			}
			pathfinderConfig.refresh();
			Targets ends = pathfinderConfig.filterLocations(requestedEnds, keepsTargets);
			if (ends.isEmpty())
			{
				debugState.restartOutcome("no targets left after filtering");
				setTarget(WorldPointUtil.UNDEFINED);
			}
			else
			{
				// One router whether or not the player is aboard: on a boat with "Sail on boats" on, the account's
				// sailing capability starts the route from the boat (see PathfinderConfig#sailingFleet), which needs
				// the boat in the scene: the boarded-boat varbit can lag the world entity, stale across a teleport or
				// login. A start point the user set is a walking start.
				try
				{
					PreparedSailingCapability sailingCapability = pathfinderConfig.prepareSailingCapability();
					if (startPointSet) sailingCapability = sailingCapability.onFoot();
					SailingFleet.Aboard aboard = sailingCapability.fleet().aboard();
					// Routing has the boat at its tile's centre; the line drawn for it goes through where it really sits
					sailingPivotX = aboard == null ? 0 : sailing.getState().getPivotX();
					sailingPivotY = aboard == null ? 0 : sailing.getState().getPivotY();
					AStarPathfinder aStar = new AStarPathfinder(pathfinderConfig, aStarRoutingStatic(),
						aStarRoutingSession, aboard == null ? start : aboard.tile(), ends, responder::postPluginMessages,
						pathfinderConfig.getAStarHeuristicWeight(), sailingCapability);
					// Aboard, the old route may have been planned for a different hull.
					if (aboard == null && ends.equals(previousTargets))
						aStar.showUntilDone(previousPath);
					pathfinder = aStar;
				}
				catch (RuntimeException error)
				{
					debugState.clientError(error, client.getTickCount());
					pathfinder = AStarPathfinder.failed(start, ends, responder::postPluginMessages, error);
				}
				ActiveSearch search = pathfinder;
				debugState.searchStarted(search);
				pathfinderFuture = pathfindingExecutor.submit(() ->
				{
					try
					{
						search.run();
					}
					catch (RuntimeException error)
					{
						debugState.searchError(error, client.getTickCount());
						throw error;
					}
				});
			}
		}
	}

	/** Where the shown path leads and the items needed there, or null when there is none. */
	private Targets shownTargets()
	{
		return pathfinder == null ? null : pathfinder.getTargets();
	}

	private void ensurePathfindingExecutor()
	{
		synchronized (pathfinderMutex)
		{
			if (pathfindingExecutor == null)
			{
				ThreadFactory shortestPathNaming = new ThreadFactoryBuilder().setNameFormat("shortest-path-%d").build();
				pathfindingExecutor = Executors.newSingleThreadExecutor(shortestPathNaming);
			}
		}
	}

	private AStarRoutingStaticProvider aStarRoutingStatic()
	{
		synchronized (pathfinderMutex)
		{
			if (aStarRoutingStatic == null)
				aStarRoutingStatic = new AStarRoutingStaticProvider(pathfinderConfig::getMap);
			return aStarRoutingStatic;
		}
	}

	/**
	 * Builds the A* backend's static routing data in the background, so the first route does
	 * not pay for it. The build runs on the pathfinding thread, so a search submitted
	 * meanwhile simply queues behind it; a failed build is remembered by the provider and
	 * reported by that search.
	 */
	public void prepareBackend()
	{
		if (pathfinderConfig == null)
		{
			return;
		}
		AStarRoutingStaticProvider provider = aStarRoutingStatic();
		ensurePathfindingExecutor();
		synchronized (pathfinderMutex)
		{
			pathfindingExecutor.submit(() ->
			{
				try
				{
					provider.get();
				}
				catch (RuntimeException error)
				{
					log.warn("Failed to build A* routing data", error);
				}
			});
		}
	}

	void restart(String reason, int start, Targets ends)
	{
		restart(reason, start, ends, true);
	}

	/**
	 * Whether boarding or leaving a boat leaves the shown route as it was: aboard, it boards that kind of boat at a
	 * mooring whose docking range the boat is in; ashore, the player is where it lands. Recalculating then would only
	 * swap the route's stored leg for a line drawn from the boat, which the search makes once the boat is at sea.
	 *
	 * @param playerLocation where the player is, or the boat they are aboard
	 */
	boolean routeStillFits(int playerLocation)
	{
		ActiveSearch search = pathfinder;
		List<PathStep> path = search == null || !search.isDone() ? null : search.getPath();
		if (path == null) return false;
		SailingFleet.Aboard aboard = SailingFleet.aboardIn(sailing.getState());
		boolean onBoat = sailing.getState().isAboard();
		if (onBoat && aboard == null) return false;
		for (int i = 0; i + 1 < path.size(); i++)
		{
			PathStep step = path.get(i), next = path.get(i + 1);
			if (step.isSailing()) continue;
			if (onBoat && next.isSailing())
			{
				SailingMooring mooring = SailingMoorings.atLand(step.getPackedPosition());
				if (mooring != null && mooring.inDockingRange(aboard.tile()) && SailingTransports.boards(path, i, aboard.vessel()))
				{
					return true;
				}
			}
			if (!onBoat && i > 0 && path.get(i - 1).isSailing()
				&& WorldPointUtil.distanceBetween(playerLocation, step.getPackedPosition()) <= 1)
			{
				return true;
			}
		}
		return false;
	}

	boolean isNearPath(int location)
	{
		List<PathStep> path;
		// The previous route is only on screen until its recalculation finishes; the player is
		// expected to be off it, so it must not trigger yet another recalculation.
		if (pathfinder.isShowingProvisionalPath())
		{
			return true;
		}
		boolean sameLocation = lastLocation == location;
		lastLocation = location;
		if (pathfinder == null || (path = pathfinder.getPath()) == null || path.isEmpty() ||
			settings.num(ConfigKey.RECALCULATE_DISTANCE) < 0 || sameLocation)
		{
			return true;
		}
		path = beforeBankVisit(path);

		for (PathStep pathStep : path)
		{
			if (WorldPointUtil.distanceBetween(location, pathStep.getPackedPosition()) < settings.num(ConfigKey.RECALCULATE_DISTANCE))
			{
				return true;
			}
		}

		// A sailing leg has a point at the end of each move, up to a dozen tiles apart, so the boat can be between them.
		// Casting off and coming in, the boat goes where it can round the mooring the route boards or lands at.
		for (int i = 1; i < path.size(); i++)
		{
			if (path.get(i - 1).isSailing() != path.get(i).isSailing())
			{
				PathStep land = path.get(i - 1).isSailing() ? path.get(i) : path.get(i - 1);
				SailingMooring mooring = SailingMoorings.atLand(land.getPackedPosition());
				if (mooring != null && mooring.inDockingRange(location)) return true;
			}
			if (PathStep.sailedInto(path, i)
				&& distanceToLine(location, path.get(i - 1).getPackedPosition(), path.get(i).getPackedPosition())
				< settings.num(ConfigKey.RECALCULATE_DISTANCE))
			{
				return true;
			}
		}

		return false;
	}

	// The part of the route the player can be on before banking. The steps after the bank visit need its items,
	// so a player who reaches them without banking (such as teleporting to their house) is off the route.
	// Banking changes the items, which re-plans the route without the bank visit.
	private static List<PathStep> beforeBankVisit(List<PathStep> path)
	{
		for (int i = 0; i < path.size(); i++)
		{
			if (path.get(i).getBankVisitState() == BankVisitState.BANKED)
			{
				return path.subList(0, i);
			}
		}
		return path;
	}

	// How far a point is from the closest point on the straight line between two others, in tiles counted like
	// WorldPointUtil#distanceBetween, or Integer.MAX_VALUE on another plane
	private static int distanceToLine(int point, int from, int to)
	{
		if (WorldPointUtil.unpackWorldPlane(point) != WorldPointUtil.unpackWorldPlane(from))
		{
			return Integer.MAX_VALUE;
		}
		final double px = WorldPointUtil.unpackWorldX(point);
		final double py = WorldPointUtil.unpackWorldY(point);
		final double ax = WorldPointUtil.unpackWorldX(from);
		final double ay = WorldPointUtil.unpackWorldY(from);
		final double dx = WorldPointUtil.unpackWorldX(to) - ax;
		final double dy = WorldPointUtil.unpackWorldY(to) - ay;
		final double lengthSquared = dx * dx + dy * dy;
		final double t = lengthSquared == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / lengthSquared));
		return (int) Math.round(Math.max(Math.abs(px - (ax + t * dx)), Math.abs(py - (ay + t * dy))));
	}

	/**
	 * Finds a path for another plugin without touching the displayed one, and answers with a
	 * {@code result} plugin message carrying the caller's {@code id}.
	 *
	 * <p>Queries share the single pathfinding thread with the displayed path, so the two never
	 * search at the same time. The transport availability is only refreshed when no search is
	 * queued or running, since a search reads it while it runs; otherwise the query uses what the
	 * previous search was started with. A new displayed path cancels pending queries, so a query
	 * never runs concurrently with a refresh triggered by {@code restart} either.
	 */
	public void queryPath(Object id, int start, Targets targets)
	{
		clientThread.invokeLater(() ->
		{
			synchronized (pathfinderMutex)
			{
				if (pathfindingExecutor == null)
				{
					responder.postQueryFailure(id, "SHUTDOWN");
					return;
				}
				if (queries.isEmpty() && (pathfinder == null || pathfinder.isDone()))
				{
					pathfinderConfig.refresh();
				}
				// The plugin's only engine serves external callers too: queries run on the
				// same A* backend as the displayed path and reuse its session cache.
				ActiveSearch query = querySearch(start, targets);
				QueryTask task = new QueryTask(id);
				queries.put(query, task);
				task.future = pathfindingExecutor.submit(() -> runQuery(query, task));
			}
		});
	}

	/**
	 * The engine a plugin-message query runs. A constructor failure still owes the caller a
	 * result, so it becomes a finished {@code failed()} search carrying BACKEND_FAILURE
	 * rather than an uncaught exception thrown across the client-thread hop.
	 */
	private ActiveSearch querySearch(int start, Targets targets)
	{
		try
		{
			return new AStarPathfinder(pathfinderConfig, aStarRoutingStatic(), aStarRoutingSession,
				start, targets, null, pathfinderConfig.getAStarHeuristicWeight(), pathfinderConfig.prepareSailingCapability());
		}
		catch (RuntimeException error)
		{
			return AStarPathfinder.failed(start, targets, null, error);
		}
	}

	private void runQuery(ActiveSearch query, QueryTask task)
	{
		try
		{
			query.run();
			responder.postQueryResult(task.id, query);
		}
		catch (RuntimeException | Error e)
		{
			responder.postQueryFailure(task.id, "ERROR");
			throw e;
		}
		finally
		{
			synchronized (pathfinderMutex)
			{
				queries.remove(query);
			}
		}
	}

	/**
	 * Cancels every pending query while holding {@link #pathfinderMutex}. Queries still in the
	 * executor queue are dequeued and answered here since their runnable will never execute;
	 * queries already running are signalled and answer for themselves once they stop.
	 */
	private void cancelQueries(String reason)
	{
		for (Iterator<Map.Entry<ActiveSearch, QueryTask>> it = queries.entrySet().iterator(); it.hasNext();)
		{
			Map.Entry<ActiveSearch, QueryTask> entry = it.next();
			QueryTask task = entry.getValue();
			if (task.future != null && task.future.cancel(false))
			{
				it.remove();
				responder.postQueryFailure(task.id, reason);
			}
			else
			{
				entry.getKey().cancel();
			}
		}
	}

	/**
	 * Cancels pending queries and tears the executor down for plugin shutdown. The executor is
	 * nulled rather than left stopped so a late restart lazily recreates it.
	 */
	public void shutdown()
	{
		synchronized (pathfinderMutex)
		{
			cancelQueries("SHUTDOWN");
			if (pathfindingExecutor != null)
			{
				pathfindingExecutor.shutdownNow();
				pathfindingExecutor = null;
			}
		}
	}

	/**
	 * Queues a config refresh to run on a later client tick, after the triggering state change
	 * has fully settled. No-ops before {@code startUp} attaches the config — the pre-init
	 * guard lives here so callers may declare events unconditionally.
	 */
	void deferRefresh(int tick)
	{
		if (pathfinderConfig == null)
		{
			return;
		}
		pendingTasks.add(tick);
	}

	/**
	 * Runs each pending task whose tick has arrived, in submission order.
	 */
	void drainDueTasks(int tick)
	{
		for (int i = 0; i < pendingTasks.size(); i++)
		{
			if (tick >= pendingTasks.get(i))
			{
				pendingTasks.remove(i--);
				pathfinderConfig.refresh();
			}
		}
	}

	/**
	 * Marks the eligibility snapshot stale; the next config refresh rebuilds it.
	 */
	void invalidateEligibility()
	{
		pathfinderConfig.invalidateEligibility();
	}

	/**
	 * Removes the shown path and any path asked for before this, for a player or plugin that wants none. Arriving at the
	 * target or leaving the route only ends the shown path, with {@link #setTarget(int)}: a new one asked for in that
	 * tick still starts.
	 */
	public void clear()
	{
		setTarget(WorldPointUtil.UNDEFINED);
		// A path asked for in this tick is still queued, so remove its search once it has started. Not the marker, which
		// can already be that of a newer target
		clientThread.invokeLater(this::removeSearch);
	}

	private void removeSearch()
	{
		synchronized (pathfinderMutex)
		{
			if (pathfinder != null)
			{
				pathfinder.cancel();
			}
			pathfinder = null;
		}
	}

	public void setTarget(int target)
	{
		setTarget(target, false);
	}

	public void setTarget(int target, boolean append)
	{
		Set<Integer> targets = new HashSet<>();
		if (target != WorldPointUtil.UNDEFINED)
		{
			targets.add(target);
		}
		setTargets(targets, append);
	}

	public void setTargets(Set<Integer> targets, boolean append)
	{
		if (targets == null || targets.isEmpty())
		{
			removeSearch();
			worldMapPointManager.removeIf(x -> x == marker);
			marker = null;
			startPointSet = false;
		}
		else
		{
			Player localPlayer = client.getLocalPlayer();
			if (!startPointSet && localPlayer == null)
			{
				return;
			}
			worldMapPointManager.removeIf(x -> x == marker);
			if (targets.size() == 1)
			{
				int target = targets.iterator().next();
				marker = new WorldMapPoint(WorldPointUtil.unpackWorldPoint(target), MARKER_IMAGE)
				{
					// Where the open world map draws the target; RuneLite draws the marker there and, with
					// no target set, jumps there on click
					@Override
					public WorldPoint getWorldPoint()
					{
						return WorldPointUtil.unpackWorldPoint(mapPosition.applyAsInt(target));
					}
				};
				marker.setName("Target");
				marker.setJumpOnClick(true);
				worldMapPointManager.add(marker);
			}

			// fromLocalInstance needs a live player; during a world hop it is
			// null, so fall back to the running search's start and bail when
			// there is nothing to anchor to.
			int start;
			if (localPlayer != null)
			{
				start = WorldPointUtil.fromLocalInstance(client, localPlayer);
				lastLocation = start;
			}
			else if (startPointSet && pathfinder != null)
			{
				start = pathfinder.getStart();
			}
			else
			{
				return;
			}
			if (startPointSet && pathfinder != null)
			{
				start = pathfinder.getStart();
			}
			// Targets the player picks need no items; adding one keeps the items of those already set.
			Targets destinations = Targets.at(targets);
			if (pathfinder != null && append)
			{
				destinations = pathfinder.getTargets().plus(destinations);
			}
			restart(append ? "add target" : "set target", start, destinations, append);
		}
	}

	public void setStart(int start)
	{
		if (pathfinder == null)
		{
			return;
		}
		startPointSet = true;
		restart("set start", start, pathfinder.getTargets());
	}

	public ActiveSearch getActiveSearch()
	{
		return pathfinder;
	}

	/**
	 * Runs {@code action} while holding the scheduler mutex, for shell callers that must pair
	 * their own state writes with the search snapshot.
	 */
	public <T> T withSchedulerLock(Supplier<T> action)
	{
		synchronized (pathfinderMutex)
		{
			return action.get();
		}
	}

	/**
	 * {@link #withSchedulerLock(Supplier)} for bodies that have nothing to return; the same
	 * monitor guards both overloads.
	 */
	public void withSchedulerLock(Runnable action)
	{
		withSchedulerLock(() ->
		{
			action.run();
			return null;
		});
	}
}
