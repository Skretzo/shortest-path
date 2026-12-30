package shortestpath.pathfinder;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;
import shortestpath.leagues.LeagueModeState;
import shortestpath.pathfinder.astar.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.sailing.*;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/** ActiveSearch adapter for the A* core. */
@Slf4j
public final class AStarPathfinder implements ActiveSearch
{
	@Getter private final int start;
	@Getter private final Targets targets;
	// The states the search terminates on: the targets plus the fallback tiles of each one the
	// search cannot end on (issue #640), each in the bank layers where the player holds that
	// target's items. With collision-aware blocked targets on they follow a ReachableGoalRule over
	// the routing static's search tiles, and otherwise the collision rule. Resolved in run(), where
	// the routing static is loaded, from the inputs taken when the search is created. {@code null}
	// until then, and for a search that failed to start.
	private GoalStates goals;
	private Function<StartOverlay, GoalRule> goalRule;
	private IntPredicate transportDestination;
	private HeldItems heldItems;
	private final Runnable completionCallback;
	// Set together when a search is created, and all left unset for one that failed to start.
	private CollisionMap collision;
	private Supplier<RoutingStatic> routingStatic;
	private AStarRoutingSession session;
	private PreparedRoutingAccount account;
	private SearchRestrictions restrictions;
	private long cutoffMillis;
	private double heuristicWeight;
	private String failure;
	@Getter private long accountPrepareNanos;
	@Getter private volatile long routingStaticNanos;
	@Getter private volatile long graphPrepareNanos;
	private volatile boolean cancelled;
	@Getter private volatile boolean done;
	// The route found, or the one shown in its place: until then, just the start
	private volatile DrawnRoute drawn;
	private volatile List<PathStep> provisionalPath;
	@Getter private volatile PathfinderResult result;
	@Getter private volatile AStarForwardSearch.Counters aStarStats = AStarForwardSearch.Counters.empty();
	@Getter private volatile long reverseSearchNanos;
	@Getter private volatile long heuristicPrepareNanos;
	@Getter private volatile long forwardSearchNanos;
	@Getter private volatile long walkNanos;
	// The account's boats and moorings, prepared with the account: a start aboard and targets at sea come from it
	private PreparedSailingCapability sailing = PreparedSailingCapability.NONE;
	// Time planning at sea and drawing the route's stretches at sea
	private volatile long seaNanos;
	@Getter private volatile boolean graphReused;
	// Whether this search's target set was already prepared in the session
	@Getter private volatile boolean targetReused;
	private static final int MAX_ALTERNATIVES = 2;
	// Finds the routes besides the one found, or null when none was
	private Supplier<List<Route>> alternatives;
	@Getter private volatile List<Route> routes = List.of();

	/**
	 * A search that ends at whichever of {@code targets} is cheapest to reach holding that target's
	 * items; see {@link GoalStates}. Static routing data is obtained from {@code routingStatic} when
	 * the search runs, so a first-use build happens on the pathfinding thread rather than here.
	 * {@code session} reuses the account graph and prepared targets across queries; {@code null}
	 * prepares everything for this search alone. With the boats and moorings of {@code sailing}, a
	 * start aboard sails from the boat, and targets at sea are sailed to.
	 */
	public AStarPathfinder(PathfinderConfig config, Supplier<RoutingStatic> routingStatic,
		AStarRoutingSession session, int start, Targets targets, Runnable completionCallback,
		double heuristicWeight, PreparedSailingCapability sailing)
	{
		this(start, targets, completionCallback);
		if (!(heuristicWeight > 0) || !Double.isFinite(heuristicWeight))
			throw new IllegalArgumentException("heuristic weight must be positive and finite");
		this.collision = config.getMap();
		this.routingStatic = routingStatic;
		this.session = session == null ? new AStarRoutingSession() : session;

		this.transportDestination = config::isTransportDestination;
		this.heldItems = config.getHeldItems();
		int unreachableDistance = config.getUnreachableTargetDistance();
		GoalRule collisionRule = TargetGoals.collisionRule(config, start);
		this.goalRule = config.isCollisionAwareBlockedTargets()
			? overlay -> new ReachableGoalRule(collision, transportDestination, overlay::reachable, start, unreachableDistance)
			: overlay -> collisionRule;
		long phaseStarted = System.nanoTime();
		this.account = config.prepareAStarRoutingAccount(GoalStates.needsBank(targets, heldItems), start);
		this.accountPrepareNanos = System.nanoTime() - phaseStarted;
		// A route starts aboard only from the boat: from anywhere else, such as another plugin's start, it is on foot
		SailingFleet.Aboard aboard = sailing.fleet().aboard();
		this.sailing = aboard == null || aboard.tile() == start ? sailing : sailing.onFoot();
		this.restrictions = restrictions(config, targets.points());
		this.cutoffMillis = config.getCalculationCutoffMillis();
		this.heuristicWeight = heuristicWeight;
	}

	/**
	 * The positional gates checked per edge: {@code avoidWilderness} and the league's
	 * always-blocked region, each lifted when a target lies inside the gated area (the user asked
	 * for that tile, so the route must be allowed to reach it).
	 */
	private static SearchRestrictions restrictions(PathfinderConfig config, Set<Integer> targets)
	{
		boolean avoidWilderness = config.isAvoidWilderness() && !WildernessChecker.isInWilderness(targets);
		LeagueModeState league = config.getLeagueModeState();
		IntPredicate blockedRegion = null;
		if (league != null && league.snapshot().isSeasonal())
		{
			boolean targetInBlockedRegion = false;
			for (int target : targets)
			{
				targetInBlockedRegion |= league.snapshot().isInBlockedRegion(target);
			}
			if (!targetInBlockedRegion)
			{
				blockedRegion = league.snapshot()::isInBlockedRegion;
			}
		}
		return SearchRestrictions.of(avoidWilderness, blockedRegion);
	}

	private AStarPathfinder(int start, Targets targets, Runnable completionCallback)
	{
		this.start = start;
		this.targets = targets;
		this.completionCallback = completionCallback;
		this.drawn = new DrawnRoute(List.of(new PathStep(start, BankVisitState.CARRIED)), List.of(), List.of(),
			WorldPointUtil.UNDEFINED);
	}

	public static AStarPathfinder failed(int start, Targets targets, Runnable completionCallback, Throwable error)
	{
		AStarPathfinder search = new AStarPathfinder(start, targets, completionCallback);
		search.failure = "A* backend unavailable: " + detail(error);
		return search;
	}

	private static String detail(Throwable error)
	{
		return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
	}

	@Override
	public void cancel()
	{
		cancelled = true;
	}

	@Override
	public TargetGoals getTargetGoals()
	{
		return goals == null ? null : goals.targetTiles();
	}

	@Override
	public GoalStates getGoalStates()
	{
		return goals;
	}

	@Override
	public List<PathStep> getPath()
	{
		List<PathStep> shown = provisionalPath;
		return shown != null ? shown : drawn.getPath();
	}

	/**
	 * Shows {@code previous} as this search's path until the search completes, so recalculating a
	 * route keeps the old one on screen instead of collapsing it to the start tile. Call before
	 * running the search; a cancelled search keeps showing it.
	 */
	public void showUntilDone(List<PathStep> previous)
	{
		provisionalPath = previous == null || previous.size() < 2 ? null : List.copyOf(previous);
	}

	/** Whether {@link #getPath()} is still the previous route passed to {@link #showUntilDone}. */
	@Override
	public boolean isShowingProvisionalPath()
	{
		return provisionalPath != null;
	}

	@Override
	public String backendName()
	{
		return "A*";
	}

	/**
	 * For a route that ends aboard at a target at sea, that target if a boat on {@code boatTile} has arrived at it,
	 * within its hull's reach, by the boat the player is aboard.
	 */
	@Override
	public int sailingArrivedTarget(int boatTile)
	{
		int target = getSeaTarget();
		SailingFleet.Aboard aboard = sailing.fleet().aboard();
		if (target == WorldPointUtil.UNDEFINED || aboard == null) return WorldPointUtil.UNDEFINED;
		return aboard.vessel().reaches(target, boatTile) ? target : WorldPointUtil.UNDEFINED;
	}

	/** The target at sea a route found ends aboard at, or {@link WorldPointUtil#UNDEFINED}. */
	public int getSeaTarget()
	{
		return drawn.getSeaTarget();
	}

	@Override
	public List<Integer> getClickPoints()
	{
		return drawn.getClickPoints();
	}

	/**
	 * Ascending indices into the route's steps of the walking steps that kept the canonical step because no in-game click
	 * realises them; empty until a route is found.
	 */
	public List<Integer> getKeptStepIndices()
	{
		return drawn.getKeptStepIndices();
	}

	@Override
	public void findAlternatives()
	{
		if (alternatives == null || cancelled) return;
		List<Route> found = new ArrayList<>(alternatives.get());
		if (cancelled || found.isEmpty()) return;
		found.add(0, new Route(result, drawn, AlternativeRoutes.journeys(drawn.getPath())));
		routes = List.copyOf(found);
	}

	@Override
	public void show(Route route)
	{
		result = route.getResult();
		drawn = route.getDrawn();
	}

	// Static data is built once; only the search that built it spends measurable time on it.
	private static final long STATIC_BUILD_THRESHOLD_NANOS = 1_000_000;

	@Override
	public Map<String, String> debugStats()
	{
		Map<String, String> entries = new LinkedHashMap<>();
		entries.put("Forward search", millis(getForwardSearchNanos()));
		int keptSteps = getKeptStepIndices().size();
		entries.put("Walk rewrite", millis(getWalkNanos())
			+ (keptSteps > 0 ? ", " + keptSteps + " kept" : ""));
		if (seaNanos > 0)
		{
			entries.put("Sea", millis(seaNanos));
		}
		entries.put("Target prep", isTargetReused() ? "reused"
			: millis(getReverseSearchNanos() + getHeuristicPrepareNanos()));
		entries.put("Graph prep", isGraphReused() ? "reused"
			: millis(getGraphPrepareNanos()));
		entries.put("Account prep", millis(getAccountPrepareNanos()));
		if (getRoutingStaticNanos() >= STATIC_BUILD_THRESHOLD_NANOS)
		{
			entries.put("Static data", millis(getRoutingStaticNanos()));
		}
		return entries;
	}

	private static String millis(long nanos)
	{
		return String.format("%.2fms", nanos / 1_000_000.0);
	}

	@Override
	public void run()
	{
		long started = System.nanoTime();
		PathfinderResult outcome = null;
		try
		{
			outcome = failure != null ? unreached(started, drawn.getPath(),
				PathTerminationReason.BACKEND_FAILURE, failure) : search(started);
		}
		// Errors too: the static build allocates the large search arrays, where OOM is the most
		// plausible fatal failure; an uncaught Error would leave result null and display as
		// "unreachable" rather than a backend failure. Matches runQuery's catch.
		catch (RuntimeException | Error error)
		{
			outcome = unreached(started, drawn.getPath(),
				PathTerminationReason.BACKEND_FAILURE, "A* backend failed: " + detail(error));
		}
		finally
		{
			// Before done: another thread that sees the search finished may read the result at once
			result = outcome;
			if (!cancelled) provisionalPath = null;
			done = !cancelled;
			if (completionCallback != null) completionCallback.run();
		}
	}

	private PathfinderResult unreached(long started, List<PathStep> steps, PathTerminationReason reason, String message)
	{
		return result(started, steps, firstTarget(), false, PathfinderResult.NO_PATH_COST, reason, message);
	}

	private PathfinderResult result(long started, List<PathStep> steps, int target, boolean reached, int cost,
		PathTerminationReason reason, String message)
	{
		PathStep end = steps.get(steps.size() - 1);
		return new PathfinderResult(start, target, reached, steps, end.getPackedPosition(), cost,
			aStarStats.get(AStarForwardSearch.Counter.STATES_POPPED),
			aStarStats.get(AStarForwardSearch.Counter.TRANSPORT_CANDIDATES),
			System.nanoTime() - started, reason, message,
			reached ? goals.arrival(end.getPackedPosition(), end.getBankVisitState()) : null);
	}

	private PathfinderResult search(long started)
	{
		long phaseStarted = System.nanoTime();
		RoutingStatic staticData = routingStatic.get();
		routingStaticNanos = System.nanoTime() - phaseStarted;
		StartOverlay startOverlay = StartOverlay.of(staticData, collision, start);
		SailingQuery sea = new SailingQuery(collision, sailing, start, targets.points());
		goals = GoalStates.resolve(TargetGoals.resolve(sea.landTargets(), transportDestination,
			goalRule.apply(startOverlay)), targets, heldItems);
		phaseStarted = System.nanoTime();
		AStarRoutingSession.Lookup<SiteGraph> graph = session.graph(staticData, account);
		graphPrepareNanos = System.nanoTime() - phaseStarted;
		graphReused = graph.reused();
		AtomicBoolean timedOut = new AtomicBoolean();
		// The cutoff counts time without progress — and a zero cutoff expires at the
		// first clock read.
		SearchDeadline deadline = new SearchDeadline(cutoffMillis);
		// Blocked targets attach to neighbouring components in the relaxed graph, but only
		// transport landings can actually end a route on them. Keep their snapped goals instead.
		int[] packedTargets = goals.tiles().stream()
			.filter(tile -> !collision.isBlocked(tile) || transportDestination.test(tile))
			.mapToInt(Integer::intValue).toArray();
		boolean reached = false;
		int bestTarget = firstTarget();
		int cost = PathfinderResult.NO_PATH_COST;
		// When every target is a blocked tile that no transport lands on and
		// no walkable tile exists within the unreachable distance, no state can
		// satisfy the goal set — skip the search.
		boolean landGoals = goals.hasViableGoal() && packedTargets.length != 0;
		if (!cancelled && (landGoals || sea.sailsToTarget()))
		{
			// One search towards every target at once; it ends at the cheapest one to reach.
			phaseStarted = System.nanoTime();
			// Targets at sea are approached through the moorings a boat can be boarded at
			int[] landTargets = landGoals ? packedTargets : new int[0];
			SailingQuery.HeuristicTargets heuristicTargets = sea.heuristicTargets(landTargets,
				Arrays.stream(landTargets).map(goals::acceptedLayers).toArray());
			AStarRoutingSession.Lookup<PreparedTarget> prepared = session.target(graph.value(), collision,
				heuristicTargets.tiles(), heuristicTargets.layers(), heuristicTargets.seedCosts());
			targetReused = prepared.reused();
			if (targetReused)
			{
				heuristicPrepareNanos = System.nanoTime() - phaseStarted;
			}
			else
			{
				reverseSearchNanos = prepared.value().reverseSearchNanos();
				heuristicPrepareNanos = prepared.value().heuristicPrepareNanos();
			}
			phaseStarted = System.nanoTime();
			Function<PreparedTarget, AStarForwardSearch.Result> forwardSearch = target ->
				new AStarForwardSearch(target.heuristic(), start, true, heuristicWeight, restrictions, startOverlay,
					sea.transports()).run(() ->
					{
						if (!cancelled && deadline.expired()) timedOut.set(true);
						return cancelled || timedOut.get();
					}, deadline::progressed, (tile, banked) -> sea.isSeaTarget(tile) || goals.accepts(tile, banked));
			AStarForwardSearch.Result current = forwardSearch.apply(prepared.value());
			forwardSearchNanos = System.nanoTime() - phaseStarted;
			aStarStats = current.counters();
			// A cut-off search still routes to the tile it got closest to.
			if (current.reached() || timedOut.get() && !cancelled)
			{
				cost = current.cost();
				// Publish only the final path, so the render thread never shows the raw one
				phaseStarted = System.nanoTime();
				drawn = draw(current.route(), account, sea);
				walkNanos = System.nanoTime() - phaseStarted;
				seaNanos = sea.nanos();
				if (current.reached())
				{
					bestTarget = targetOf(drawn);
					reached = true;
					alternatives = () -> alternatives(prepared.value(), current, sea, target ->
					{
						deadline.progressed();
						return forwardSearch.apply(target);
					});
				}
			}
		}
		return cancelled ? unreached(started, List.of(new PathStep(start, BankVisitState.CARRIED)),
				PathTerminationReason.CANCELLED, null)
			: result(started, drawn.getPath(), bestTarget, reached, cost, timedOut.get() ? PathTerminationReason.CUTOFF_REACHED
				: reached ? PathTerminationReason.TARGET_REACHED : PathTerminationReason.SEARCH_EXHAUSTED, null);
	}

	private List<Route> alternatives(PreparedTarget target, AStarForwardSearch.Result first, SailingQuery sea,
		Function<PreparedTarget, AStarForwardSearch.Result> search)
	{
		List<Route> found = new ArrayList<>();
		for (AlternativeRoutes.Alternative alternative : AlternativeRoutes.find(target, first, MAX_ALTERNATIVES, search))
		{
			DrawnRoute route = draw(alternative.result.route(), alternative.account, sea);
			AStarForwardSearch.Counters counters = alternative.result.counters();
			List<PathStep> path = route.getPath();
			PathStep end = path.get(path.size() - 1);
			found.add(new Route(new PathfinderResult(start, targetOf(route), true, path, end.getPackedPosition(),
				alternative.cost, counters.get(AStarForwardSearch.Counter.STATES_POPPED),
				counters.get(AStarForwardSearch.Counter.TRANSPORT_CANDIDATES), 0, PathTerminationReason.TARGET_REACHED, null,
				goals.arrival(end.getPackedPosition(), end.getBankVisitState())), route, AlternativeRoutes.journeys(path)));
		}
		return found;
	}

	private static int targetOf(DrawnRoute route)
	{
		return route.getSeaTarget() != WorldPointUtil.UNDEFINED ? route.getSeaTarget() : last(route.getPath());
	}

	/**
	 * A route found with {@code costs}, as shown: each walking leg turned into the clicks along it and the paths the
	 * game's own walking takes between them, and each stretch at sea drawn.
	 */
	private DrawnRoute draw(AStarRoute found, PreparedRoutingAccount costs, SailingQuery sea)
	{
		List<PathStep> steps = found.steps();
		List<Integer> clicks = List.of();
		List<Integer> kept = List.of();
		// The rewrite changes no cost and no non-walking step, so if it fails the search's own route is still a valid
		// answer: keep it rather than report the search as failed.
		try
		{
			AStarWalkCanonicalizer walked = new AStarWalkCanonicalizer(collision, costs, restrictions, found);
			steps = walked.path();
			clicks = walked.clickPoints();
			kept = walked.keptStepIndices();
		}
		catch (RuntimeException e)
		{
			log.warn("Walk canonicalization failed; keeping the search's own route", e);
		}
		// A route that ends at sea ends on its target
		int end = last(steps);
		SailingQuery.Filled withLegs = sea.fill(steps);
		return new DrawnRoute(withLegs.path, moved(clicks, withLegs.indices), moved(kept, withLegs.indices),
			sea.isSeaTarget(end) ? end : WorldPointUtil.UNDEFINED);
	}

	// Indices into a route as indices of the same steps in the route made from it, by where each step went
	private static List<Integer> moved(List<Integer> indices, int[] to)
	{
		List<Integer> moved = new ArrayList<>(indices.size());
		for (int index : indices) moved.add(to[index]);
		return List.copyOf(moved);
	}

	private int firstTarget()
	{
		return targets.points().stream().min(Integer::compareUnsigned).orElse(Integer.MIN_VALUE);
	}

	private static int last(List<PathStep> steps)
	{
		return steps.get(steps.size() - 1).getPackedPosition();
	}
}
