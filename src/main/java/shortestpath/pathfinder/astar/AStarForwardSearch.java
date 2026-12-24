package shortestpath.pathfinder.astar;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import lombok.*;
import lombok.experimental.Accessors;
import shortestpath.*;
import shortestpath.pathfinder.*;
import shortestpath.pathfinder.astar.PreparedRoutingAccount.Row;
import shortestpath.transport.Transport;

import static shortestpath.pathfinder.astar.AStarForwardSearch.Counter.*;

/**
 * Correctness-first forward search over tiles, capability hubs, and bank layers.
 *
 * <p>A node is a search tile, by its index, or an extra tile (a site, target, start or start overlay tile off the
 * search tiles) after them. A state is a node in a bank layer: twice the node, plus one once a bank is visited. The
 * hub states, casting the globals one capability allows in one layer, come after every tile state, and the offered
 * transports in the queue after those.
 *
 * <p>An instance is one search. Its relax loop allocates only when a transport improves a state.
 */
@Accessors(fluent = true)
public final class AStarForwardSearch
{
	private static final TeleportCapability[] CAPABILITIES = TeleportCapability.values();
	private static final BankVisitState[] LAYERS = BankVisitState.values();
	private static final byte STATUS_CLEAR = 1, STATUS_WILDERNESS = 2, STATUS_BLOCKED_REGION = 4;

	private final TargetOverlay target;
	private final RoutingStatic stat;
	private final PreparedRoutingAccount account;
	private final PreparedHeuristic heuristic;
	private final int start;
	private final boolean optimized;
	private final double heuristicWeight;
	private final SearchRestrictions restrictions;
	private final StartOverlay startOverlay;
	private final QueryTransports extra;

	private final int baseCount, tileStates, offerStates, startState;
	private final int[] extraTiles;
	private final TeleportCapability capability;
	private final AStarMinHeap queue;
	private final int[] counts = new int[Counter.values().length];
	private final PagedSearchArray best, previous;
	/**
	 * Each tile state's heuristic plus one, so 0 is absent and an infinite one wraps around, filled on first lookup.
	 * The heuristic depends only on the state, but the search asks for it at every improving relaxation, again when the
	 * state pops and for the banked twin of a bank-dominated state.
	 */
	private final PagedSearchArray heuristics;
	/**
	 * The transport behind each state a transport edge last improved, keyed by state. Only those
	 * few states have an entry, so a search does not pay for one slot per reachable tile. An
	 * entry records the cost it set; every later improvement of the state lowers {@code best},
	 * so an entry still applies exactly when its cost equals the state's best cost, and walking
	 * improvements need not touch the map.
	 */
	private final PrimitiveIntHashMap<Win> transportWins = new PrimitiveIntHashMap<>(64);
	/** The least any global is worth by layer, while the start can't cast every one; otherwise null. */
	private final int[] globalBounds;
	/**
	 * Per-node gate status bits, computed on first ask: entering the wilderness or the blocked
	 * league region is asked about on every walking edge, so the lookups are memoised. Only
	 * allocated while a gate is active.
	 */
	private final byte[] gateBits;
	/** The cheapest bank visit so far: arrival at a usable bank plus that bank's visit cost. */
	private int bestBankCost = CostArithmetic.INF;
	/** The least cost any destination has been reached at so far: an offered transport only matters by beating it. */
	private int incumbent = CostArithmetic.INF;
	/** Offered transports in the queue, by their state less offerStates. */
	private final List<Offered> offered = new ArrayList<>();
	// The popped tile nearest to any target: minimum squared Euclidean distance, then travelled cost, then x, then y.
	// Only popped states compete: a state improved by a rekey after its last pop never wins the tie-break, which can
	// shift which partial path a cut-off search returns.
	private int closest, closestCost = CostArithmetic.INF, closestCorner;
	private long closestRank = Long.MAX_VALUE;

	/**
	 * {@code restrictions} gates individual steps (see {@link SearchRestrictions}): the caller
	 * decides them per search, while the prepared graph and heuristic stay unchanged — gating
	 * only removes edges, so the heuristic can only under-estimate the distances left.
	 * The search also walks the land {@code startOverlay} adds around the start, and takes
	 * {@code extra}: transports for this query alone, such as sailing to a target at sea.
	 */
	public AStarForwardSearch(PreparedHeuristic heuristic, int start, boolean optimized, double heuristicWeight,
		SearchRestrictions restrictions, StartOverlay startOverlay, QueryTransports extra)
	{
		target = heuristic.overlay();
		stat = target.routingStatic();
		account = target.account();
		this.heuristic = heuristic;
		this.start = start;
		this.optimized = optimized;
		this.heuristicWeight = heuristicWeight;
		this.restrictions = restrictions;
		this.startOverlay = startOverlay;
		this.extra = extra;
		baseCount = stat.searchTileCount();
		extraTiles = IntArrays.sortedUnsigned(IntStream.concat(
			IntStream.concat(Arrays.stream(stat.siteTiles), Arrays.stream(startOverlay.tiles())),
			IntStream.concat(IntStream.range(0, target.targetCount()).map(target::packedTarget), IntStream.of(start)))
			.filter(tile -> stat.searchIndex(tile) < 0).toArray());
		int tileCount = baseCount + extraTiles.length;
		tileStates = tileCount * 2;
		offerStates = tileStates + CAPABILITIES.length * 2;
		startState = node(start) * 2;
		closest = startState;
		gateBits = restrictions.anyGate() ? new byte[tileCount] : null;
		best = new PagedSearchArray(offerStates, CostArithmetic.INF);
		previous = new PagedSearchArray(offerStates, 0);
		heuristics = new PagedSearchArray(tileStates, 0);
		queue = new AStarMinHeap(32_768);
		// Aboard, nothing is cast until the boat docks: its hubs then cast what each landing allows
		capability = extra.startsAboard() ? TeleportCapability.NONE : TeleportCapability.at(start);
		// Every capability's globals are among ALL's.
		globalBounds = capability != TeleportCapability.ALL
			&& globals(TeleportCapability.ALL, 0).length + globals(TeleportCapability.ALL, 1).length != 0
			? new int[] {globalBound(0), globalBound(1)} : null;
	}

	/**
	 * {@code goal} decides which target states finish the search; it must only accept target
	 * tiles, and leaves the prepared heuristic admissible since it can only accept fewer states.
	 * {@code progressed} runs whenever the closest-reached-tile record improves; the caller's
	 * without-progress cutoff restarts then.
	 */
	public Result run(BooleanSupplier cancelled, Runnable progressed, GoalTest goal)
	{
		if (extra.startsAboard())
		{
			// Aboard: the start is at sea, off the walking graph, and is left only by the query's transports
			improve(startState, startState, 0, null, 0, null);
		}
		else
		{
			updateBestBank(startState, 0);
			int startH = effectiveHeuristic(startState, 0);
			if (startH == CostArithmetic.INF) count(HEURISTIC_UNREACHABLE);
			else improve(startState, startState, 0, null, priority(0, startH, heuristicWeight), null);
			if (capability != TeleportCapability.ALL)
				improve(hub(capability, 0), startState, 0, null, 0, null);
			// This duplicates the start-capability hub: the hub offers these transports again when
			// it pops, but seeding them here starts their states without a hub round-trip.
			castGlobals(startState, capability, startState, 0);
		}

		while (queue.poll() && !cancelled.getAsBoolean())
		{
			int state = queue.state(), cost = queue.cost();
			if (state >= offerStates)
			{
				workOut(offered.get(state - offerStates));
				continue;
			}
			if (cost != best.get(state))
			{
				count(STALE_ENTRIES);
				continue;
			}
			if (state >= tileStates)
			{
				relaxGlobalHub(state, cost);
				continue;
			}
			int node = state / 2, tile = tile(node);
			boolean aboard = extra.startsAboard() && state == startState;
			if (!aboard)
			{
				if (capability != TeleportCapability.ALL) activateGlobal(tile, state, cost);
				int h = effectiveHeuristic(state, cost);
				// A destination off the walking graph, such as a target at sea, has no walking estimate: nothing is left to go
				if (h == CostArithmetic.INF && isDestination(tile)) h = 0;
				if (h == CostArithmetic.INF) continue;
				int priority = priority(cost, h, heuristicWeight);
				if (priority > queue.priority())
				{
					queue.push(priority, cost, state);
					count(REKEYS);
					continue;
				}
			}
			count(STATES_POPPED);
			if (target.isTarget(tile) && goal.accepts(tile, LAYERS[state & 1]))
				return new Result(true, cost, reconstruct(state), counters());
			if (!aboard)
			{
				if (consider(state, tile, cost)) progressed.run();
				walk(node, tile, state, cost);
				relaxBank(node, tile, state, cost);
				relaxLocalTransports(tile, state, cost);
			}
			relaxQueryTransports(tile, state, cost);
		}
		return new Result(false, closestCost == CostArithmetic.INF ? 0 : closestCost, reconstruct(closest), counters());
	}

	/** A transport offered at the least it could cost, queued from state from at cost, for state. */
	@AllArgsConstructor
	private static final class Offered
	{
		final QueryTransports.Offer offer;
		final int from, cost, state;
	}

	@AllArgsConstructor
	private static final class Win
	{
		final Transport transport;
		final int cost;
	}

	private boolean consider(int state, int tile, int cost)
	{
		int remaining = Integer.MAX_VALUE;
		for (int i = 0; i < target.targetCount(); i++)
			remaining = Math.min(remaining, WorldPointUtil.distanceBetween(target.packedTarget(i), tile,
				WorldPointUtil.EUCLIDEAN_SQUARED_DISTANCE_METRIC));
		long rank = (long) remaining << 32 | cost;
		int corner = WorldPointUtil.unpackWorldX(tile) << 15 | WorldPointUtil.unpackWorldY(tile);
		if (rank > closestRank || rank == closestRank && corner >= closestCorner) return false;
		closest = state;
		closestCost = cost;
		closestRank = rank;
		closestCorner = corner;
		return true;
	}

	private void count(Counter counter)
	{
		counts[counter.ordinal()]++;
	}

	private Counters counters()
	{
		return new Counters(counts, capability.name(), globalBounds == null);
	}

	/** The hub state casting the globals {@code cast} allows, in one bank layer. */
	private int hub(TeleportCapability cast, int layer)
	{
		return tileStates + cast.ordinal() * 2 + layer;
	}

	private Row[] globals(TeleportCapability cast, int layer)
	{
		return account.globalView(cast, LAYERS[layer]).rows;
	}

	private int globalBound(int layer)
	{
		int bound = CostArithmetic.INF;
		for (Row row : globals(TeleportCapability.ALL, layer))
			bound = Math.min(bound, CostArithmetic.add(row.cost, heuristicValue(node(row.destination) * 2 + layer)));
		return bound;
	}

	/**
	 * Makes {@code cost} the best known cost of {@code state}, reached from {@code from}, and queues it.
	 * {@code pushed} counts it, if not null.
	 */
	private void improve(int state, int from, int cost, Transport transport, int priority, Counter pushed)
	{
		if (best.get(state) == CostArithmetic.INF) count(UNIQUE_STATES_REACHED);
		best.set(state, cost);
		previous.set(state, from);
		if (transport != null) transportWins.put(state, new Win(transport, cost));
		queue.push(priority, cost, state);
		if (pushed != null) count(pushed);
	}

	private void walk(int node, int tile, int from, int cost)
	{
		CollisionMap collision = target.collision();
		if (node < baseCount)
		{
			int mask = stat.walkingMask(node);
			int south = stat.southNode(node), north = stat.northNode(node);
			// W, E, S, N, SW, SE, NW, NE: the order GameWalkOrder breaks ties in. A missing row is -1, and the tile east
			// of that would be node 0
			if ((mask & 64) != 0) relaxWalking(node - 1, from, cost);
			if ((mask & 4) != 0) relaxWalking(node + 1, from, cost);
			if ((mask & 16) != 0) relaxWalking(south, from, cost);
			if ((mask & 1) != 0) relaxWalking(north, from, cost);
			if ((mask & 32) != 0) relaxWalking(south - 1, from, cost);
			if ((mask & 8) != 0 && south >= 0) relaxWalking(south + 1, from, cost);
			if ((mask & 128) != 0) relaxWalking(north - 1, from, cost);
			if ((mask & 2) != 0 && north >= 0) relaxWalking(north + 1, from, cost);
		}
		else for (int next : collision.ordinaryWalkingNeighbors(tile)) relaxWalking(node(next), from, cost);
		// A blocked transport origin beside an open tile is stepped onto to take its transport
		if (collision.isBlocked(tile)) return;
		for (int direction = 0; direction < 4; direction++)
		{
			int next = GameWalkOrder.step(tile, direction);
			if (collision.isBlocked(next) && account.localView(LAYERS[from & 1]).leaves(next))
				relaxWalking(node(next), from, cost);
		}
	}

	private void relaxWalking(int node, int from, int cost)
	{
		if (node >= 0 && stepAllowed(from / 2, node))
			relaxState(from, node * 2 + (from & 1), cost, 1, null, WALKING_PQ_PUSHES);
	}

	private void relaxBank(int node, int tile, int from, int cost)
	{
		if ((from & 1) != 0 || !account.bankPathEnabled() || !isUsableBank(node, tile)) return;
		// A bank counts as reached once its visit is paid, so banks outside the player's
		// preferred set compare by arrival plus their extra cost, like bestBankCost.
		int bankedCost = CostArithmetic.add(cost, account.bankVisitCost(tile));
		relaxState(from, from + 1, bankedCost, 0, null, null);
		// With hubs (a start without every global castable) the banked hub of this tile's
		// capability casts them. Without, they are cast here, as far as this bank tile's own
		// wilderness level allows.
		if (capability != TeleportCapability.ALL) return;
		if (!optimized || bankedCost <= bestBankCost) castGlobals(from, TeleportCapability.at(tile), from + 1, bankedCost);
		else count(BANK_GLOBAL_SUPPRESSED);
	}

	/** The node a transport lands on, or -1 where the step there is not allowed or it is no node. */
	private int landing(int from, int tile)
	{
		// A transport's landing tile is gated exactly like a walked neighbour: crossing the
		// wilderness ditch is a transport, and must not bypass the avoid-wilderness gate.
		int node = node(tile);
		return node >= 0 && stepAllowed(from / 2, node) ? node : -1;
	}

	private void relaxLocalTransports(int tile, int from, int cost)
	{
		PreparedRoutingAccount.View view = account.localView(LAYERS[from & 1]);
		for (int i = view.from(tile); i < view.origins.length && view.origins[i] == tile; i++)
		{
			Row row = view.rows[i];
			relaxTransport(from, landing(from, row.destination), from, cost, row.cost, row.transport, LOCAL_TRANSPORT_PQ_PUSHES);
		}
	}

	private boolean isDestination(int tile)
	{
		int index = target.targetIndex(tile);
		return index >= 0 && target.isDestination(index);
	}

	private void relaxQueryTransports(int tile, int from, int cost)
	{
		for (QueryTransports.Offer offer : extra.offersAt(tile, LAYERS[from & 1]))
		{
			// A transport known already, or worked out for the other layer, is taken at once
			if (offer.known() != null)
			{
				relaxQueryTransport(from, cost, offer.known());
				continue;
			}
			int node = landing(from, offer.least.getDestination());
			if (node < 0) continue;
			int state = node * 2 + (from & 1), least = CostArithmetic.add(cost, offer.least.getDuration());
			if (least >= Math.min(best.get(state), incumbent)) continue;
			int h = effectiveHeuristic(state, least);
			if (h == CostArithmetic.INF) continue;
			// Queued at the least it could cost, apart from the state's own cost, so a route there it doesn't beat is
			// never held back by it
			queue.push(priority(least, h, heuristicWeight), least, offerStates + offered.size());
			count(LOCAL_TRANSPORT_PQ_PUSHES);
			offered.add(new Offered(offer, from, cost, state));
		}
	}

	// The offered transport the queue has reached at the least it could cost: worked out within what could still
	// beat the route to its destination, and to any destination, so far
	private void workOut(Offered o)
	{
		int bound = Math.min(best.get(o.state), incumbent);
		Transport transport = o.offer.workOut(bound == CostArithmetic.INF ? bound : bound - o.cost);
		if (transport != null) relaxQueryTransport(o.from, o.cost, transport);
	}

	private void relaxQueryTransport(int from, int cost, Transport transport)
	{
		int destination = transport.getDestination(), node = landing(from, destination);
		if (node < 0 || !isDestination(destination))
		{
			relaxTransport(from, node, from, cost, transport.getDuration(), transport, LOCAL_TRANSPORT_PQ_PUSHES);
			return;
		}
		// Onto a destination, perhaps one at sea the walking estimate can't see: nothing is left to estimate.
		// A target the estimate is only pointed at, such as a mooring, is relaxed like any other tile
		count(TRANSPORT_CANDIDATES);
		int state = node * 2 + (from & 1), arrived = CostArithmetic.add(cost, transport.getDuration());
		if (arrived < best.get(state)) improve(state, from, arrived, transport, arrived, LOCAL_TRANSPORT_PQ_PUSHES);
		incumbent = Math.min(incumbent, arrived);
	}

	/** Relaxes a transport from state {@code from} onto {@code node}, if there is one, in the layer of {@code layer}. */
	private void relaxTransport(int from, int node, int layer, int cost, int stepCost, Transport transport, Counter pushed)
	{
		if (node < 0) return;
		count(TRANSPORT_CANDIDATES);
		relaxState(from, node * 2 + (layer & 1), cost, stepCost, transport, pushed);
	}

	private void relaxState(int from, int state, int cost, int stepCost, Transport transport, Counter pushed)
	{
		int candidate = CostArithmetic.add(cost, stepCost);
		count(pushed == WALKING_PQ_PUSHES ? WALKING_RELAXATIONS : TRANSPORT_RELAXATIONS);
		if (candidate >= best.get(state)) return;
		updateBestBank(state, candidate);
		int h = effectiveHeuristic(state, candidate);
		if (h == CostArithmetic.INF) count(HEURISTIC_UNREACHABLE);
		else improve(state, from, candidate, transport, priority(candidate, h, heuristicWeight), pushed);
	}

	/** Casts the globals {@code cast} allows from state {@code from}, in the layer of {@code layer}. */
	private void castGlobals(int from, TeleportCapability cast, int layer, int cost)
	{
		for (Row row : globals(cast, layer & 1))
			if (restrictions.globalAllowed(cast, row.destination))
				relaxTransport(from, node(row.destination), layer, cost, row.cost, row.transport, null);
	}

	private void activateGlobal(int tile, int from, int cost)
	{
		TeleportCapability here = TeleportCapability.at(tile);
		int hub = hub(here, from & 1);
		if (cost < best.get(hub) && globals(here, from & 1).length != 0) improve(hub, from, cost, null, cost, null);
	}

	private void relaxGlobalHub(int hub, int cost)
	{
		// A hub stands for every tile in its wilderness band, so the capability doubles as the
		// source position a global teleport is checked against.
		TeleportCapability cast = hubCapability(hub);
		for (Row row : globals(cast, hub & 1))
		{
			count(TRANSPORT_CANDIDATES);
			if (!restrictions.globalAllowed(cast, row.destination)) continue;
			int state = node(row.destination) * 2 + (hub & 1), candidate = CostArithmetic.add(cost, row.cost);
			count(TRANSPORT_RELAXATIONS);
			if (candidate < best.get(state)) improve(state, hub, candidate, row.transport, candidate, null);
		}
	}

	private TeleportCapability hubCapability(int hub)
	{
		return CAPABILITIES[(hub - tileStates) / 2];
	}

	private AStarRoute reconstruct(int terminal)
	{
		int count = 1;
		for (int state = terminal; state != startState; state = previous.get(state))
			if (state < tileStates) count++;
		PathStep[] steps = new PathStep[count];
		TeleportCapability[] casts = new TeleportCapability[count];
		int[] costs = new int[count];
		for (int state = terminal; count > 0; state = previous.get(state))
		{
			if (state >= tileStates)
			{
				casts[count] = hubCapability(state);
				continue;
			}
			Win win = transportWins.get(state);
			steps[--count] = new PathStep(tile(state / 2), LAYERS[state & 1],
				win != null && win.cost == best.get(state) ? win.transport : null);
			costs[count] = best.get(state);
		}
		return new AStarRoute(List.of(steps), casts, costs);
	}

	private int heuristicValue(int state)
	{
		int cached = heuristics.get(state);
		if (cached != 0)
		{
			count(HEURISTIC_CACHE_HITS);
			return cached - 1;
		}
		int node = state / 2, tile = tile(node), value = 0;
		BankVisitState banked = LAYERS[state & 1];
		if (node < baseCount) value = heuristic.estimateBaseNode(tile, banked, stat.routingComponent(node));
		else if (!startOverlay.contains(tile))
		{
			int site = stat.siteIndex(tile);
			value = heuristic.estimate(tile, banked,
				site >= 0 ? stat.siteComponents(site) : stat.attachments(tile, target.collision()));
		}
		heuristics.set(state, value + 1);
		return value;
	}

	private int effectiveHeuristic(int state, int cost)
	{
		int layer = state & 1, resolved = heuristicValue(state);
		count(HEURISTIC_EVALUATIONS);
		if (layer == 0 && optimized && account.bankPathEnabled()
			&& CostArithmetic.add(cost, account.bankVisitCost()) > bestBankCost)
		{
			int banked = heuristicValue(state | 1);
			count(HEURISTIC_EVALUATIONS);
			count(BANK_DOMINATED);
			if (banked != CostArithmetic.INF) resolved = Math.max(resolved, banked);
		}
		if (globalBounds != null && (best.get(hub(TeleportCapability.ALL, layer)) > cost
			|| TeleportCapability.at(tile(state / 2)) != TeleportCapability.ALL))
		{
			count(RESTRICTED_HEURISTIC_STATES);
			return Math.min(resolved, globalBounds[layer]);
		}
		count(NORMAL_HEURISTIC_STATES);
		return resolved;
	}

	private void updateBestBank(int state, int cost)
	{
		if (!optimized || (state & 1) != 0 || !account.bankPathEnabled() || cost >= bestBankCost) return;
		int tile = tile(state / 2);
		if (!isUsableBank(state / 2, tile)) return;
		int visited = CostArithmetic.add(cost, account.bankVisitCost(tile));
		if (visited >= bestBankCost) return;
		bestBankCost = visited;
		count(BEST_BANK_UPDATES);
	}

	/** A bank in the world (static topology) that this account may use (prepared account). */
	private boolean isUsableBank(int node, int tile)
	{
		return (node < baseCount ? stat.isBankNode(node) : IntArrays.binarySearch(stat.bankTiles, tile) >= 0)
			&& account.bankAccessible(tile);
	}

	static int priority(int cost, int heuristic, double weight)
	{
		if (heuristic == CostArithmetic.INF) return CostArithmetic.INF;
		long weighted = Math.round(weight * heuristic);
		return weighted >= CostArithmetic.INF - cost ? CostArithmetic.INF - 1 : cost + (int) weighted;
	}

	private int node(int tile)
	{
		int base = stat.searchIndex(tile);
		if (base >= 0) return base;
		int extra = IntArrays.binarySearch(extraTiles, tile);
		return extra < 0 ? -1 : baseCount + extra;
	}

	private int tile(int node)
	{
		return node < baseCount ? stat.searchTile(node) : extraTiles[node - baseCount];
	}

	/** The tile-to-tile gate: a step may not enter the wilderness or the blocked region. */
	private boolean stepAllowed(int fromNode, int toNode)
	{
		if (gateBits == null) return true;
		int from = gateStatus(fromNode), to = gateStatus(toNode);
		return restrictions.stepAllowed((from & STATUS_WILDERNESS) != 0, (to & STATUS_WILDERNESS) != 0,
			(from & STATUS_BLOCKED_REGION) != 0, (to & STATUS_BLOCKED_REGION) != 0);
	}

	private int gateStatus(int node)
	{
		if (gateBits[node] == 0)
		{
			int tile = tile(node);
			gateBits[node] = (byte) (STATUS_CLEAR | (WildernessChecker.isInWilderness(tile) ? STATUS_WILDERNESS : 0)
				| (restrictions.inBlockedRegion(tile) ? STATUS_BLOCKED_REGION : 0));
		}
		return gateBits[node];
	}

	@Getter
	@Accessors(fluent = true)
	@AllArgsConstructor
	public static final class Result
	{
		private final boolean reached;
		/** The route's. */
		private final int cost;
		/**
		 * The route to the target reached, or to the popped tile nearest a target, with the search's knowledge of how each
		 * step was reached.
		 */
		private final AStarRoute route;
		private final Counters counters;

		public List<PathStep> path()
		{
			return route.steps();
		}
	}

	/** Search diagnostics. Tests read them to check that pruning and caching happen. */
	public enum Counter
	{
		STATES_POPPED, STALE_ENTRIES, UNIQUE_STATES_REACHED, WALKING_RELAXATIONS, TRANSPORT_RELAXATIONS,
		TRANSPORT_CANDIDATES, HEURISTIC_EVALUATIONS, HEURISTIC_UNREACHABLE, HEURISTIC_CACHE_HITS,
		RESTRICTED_HEURISTIC_STATES, NORMAL_HEURISTIC_STATES, BEST_BANK_UPDATES, BANK_DOMINATED,
		BANK_GLOBAL_SUPPRESSED, REKEYS, WALKING_PQ_PUSHES, LOCAL_TRANSPORT_PQ_PUSHES
	}

	public static final class Counters
	{
		private final int[] counts;
		@Getter private final String initialCapability;
		@Getter private final boolean normalHeuristicEnabledAtStart;

		private Counters(int[] counts, String initialCapability, boolean normalHeuristicEnabledAtStart)
		{
			this.counts = counts;
			this.initialCapability = initialCapability;
			this.normalHeuristicEnabledAtStart = normalHeuristicEnabledAtStart;
		}

		public static Counters empty()
		{
			return new Counters(new int[Counter.values().length], "UNKNOWN", false);
		}

		public int get(Counter counter)
		{
			return counts[counter.ordinal()];
		}
	}
}
