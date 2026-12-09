package shortestpath.pathfinder.astar;

import java.util.*;
import java.util.function.BooleanSupplier;
import lombok.*;
import lombok.experimental.Accessors;
import shortestpath.*;
import shortestpath.pathfinder.*;
import shortestpath.transport.Transport;

import static shortestpath.pathfinder.astar.AStarForwardSearch.Counter.*;

/** Correctness-first forward search over tiles, capability hubs, and bank layers. */
public final class AStarForwardSearch
{
	/** A {@code progressed} callback for a search whose caller does not track progress. */
	public static final Runnable NO_PROGRESS = AStarForwardSearch::ignoreProgress;

	private AStarForwardSearch()
	{
	}

	private static void ignoreProgress()
	{
	}

	public static Result search(TargetOverlay target, PreparedHeuristic heuristic, int start)
	{
		return search(target, heuristic, start, () -> false, true, 1, SearchRestrictions.none(), NO_PROGRESS,
			(tile, banked) -> target.isTarget(tile), StartOverlay.none(target.routingStatic()));
	}

	/**
	 * {@code restrictions} gates individual steps (see {@link SearchRestrictions}): the caller
	 * decides them per search, while the prepared graph and heuristic stay unchanged — gating
	 * only removes edges, so the heuristic can only under-estimate the distances left.
	 * {@code progressed} runs whenever the closest-reached-tile record improves; the caller's
	 * without-progress cutoff restarts then.
	 */
	static Result search(TargetOverlay target, PreparedHeuristic heuristic, int start,
		BooleanSupplier cancelled, boolean optimized, double heuristicWeight, SearchRestrictions restrictions,
		Runnable progressed)
	{
		return search(target, heuristic, start, cancelled, optimized, heuristicWeight, restrictions, progressed,
			target::accepts, StartOverlay.none(target.routingStatic()));
	}

	/**
	 * {@code goal} decides which target states finish the search; it must only accept target
	 * tiles, and leaves the prepared heuristic admissible since it can only accept fewer states.
	 * The search also walks the land {@code startOverlay} adds around the start.
	 */
	public static Result search(TargetOverlay target, PreparedHeuristic heuristic, int start,
		BooleanSupplier cancelled, boolean optimized, double heuristicWeight, SearchRestrictions restrictions,
		Runnable progressed, GoalTest goal, StartOverlay startOverlay)
	{
		return search(target, heuristic, start, cancelled, optimized, heuristicWeight, restrictions, progressed, goal,
			startOverlay, QueryTransports.NONE);
	}

	/** As above, also taking {@code extra}: transports for this query alone, such as sailing to a target at sea. */
	public static Result search(TargetOverlay target, PreparedHeuristic heuristic, int start,
		BooleanSupplier cancelled, boolean optimized, double heuristicWeight, SearchRestrictions restrictions,
		Runnable progressed, GoalTest goal, StartOverlay startOverlay, QueryTransports extra)
	{
		if (target == null || heuristic == null || cancelled == null || restrictions == null || progressed == null
			|| goal == null || startOverlay == null || extra == null)
			throw new NullPointerException();
		if (heuristic.overlay() != target) throw new IllegalArgumentException("heuristic belongs to another target overlay");
		if (!startOverlay.belongsTo(target.routingStatic()))
			throw new IllegalArgumentException("start overlay belongs to other routing data");
		validateHeuristicWeight(heuristicWeight);
		SearchCtx ctx = new SearchCtx(target, heuristic, start, optimized, heuristicWeight, restrictions, startOverlay,
			extra);
		AStarRoute startPath = AStarRoute.of(List.of(new PathStep(start, BankVisitState.CARRIED)), new int[1]);
		Closest closest = new Closest(target);
		if (cancelled.getAsBoolean()) return Result.cancelled(ctx.snapshot(), startPath);

		int startState = ctx.space.state(start, BankVisitState.CARRIED);
		ctx.startState = startState;
		if (extra.startsAboard())
		{
			// Aboard: the start is at sea, off the walking graph, and is left only by the query's transports
			ctx.best.set(startState, 0);
			ctx.push(startState, 0, 0, true, PUSH_INITIAL);
		}
		else
		{
			ctx.updateBestBank(startState, 0);
			int startH = ctx.effectiveHeuristic(startState, 0);
			if (startH != CostArithmetic.INF)
			{
				ctx.best.set(startState, 0);
				ctx.push(startState, 0, priority(0, startH, heuristicWeight), true, PUSH_INITIAL);
			}
			else
			{
				ctx.count(HEURISTIC_UNREACHABLE);
			}
			if (ctx.capability != TeleportCapability.ALL)
			{
				int hub = hub(ctx.tileStates, ctx.capability, BankVisitState.CARRIED);
				ctx.best.set(hub, 0);
				ctx.push(hub, 0, 0, true, PUSH_GLOBAL);
			}
			ctx.seedGlobals(startState, 0);
		}

		while (ctx.queue.poll())
		{
			if (cancelled.getAsBoolean())
				return Result.cancelled(ctx.snapshot(), startPath,
					closest.path(ctx, startState, startPath), closest.cost());
			int state = ctx.queue.state(), cost = ctx.queue.cost(), queuedPriority = ctx.queue.priority();
			if (state >= ctx.offerStates)
			{
				ctx.workOut(state - ctx.offerStates);
				continue;
			}
			if (cost != ctx.best.get(state))
	{ ctx.count(STALE_ENTRIES); continue;
	}
			if (state >= ctx.tileStates)
			{
				ctx.relaxGlobalHub(state, cost);
				continue;
			}
			int node = state / 2;
			BankVisitState banked = (state & 1) != 0 ? BankVisitState.BANKED : BankVisitState.CARRIED;
			int tile = ctx.space.tile(node);
			if (extra.startsAboard() && state == startState)
			{
				ctx.count(STATES_POPPED);
				if (target.isTarget(tile) && goal.accepts(tile, banked))
					return Result.reached(cost, state, ctx.snapshot(), ctx.reconstruct(startState, state));
				ctx.relaxQueryTransports(tile, banked, state, cost);
				continue;
			}
			if (ctx.capability != TeleportCapability.ALL)
				ctx.activateGlobal(tile, state, banked, cost);
			int currentH = ctx.effectiveHeuristic(state, cost);
			// A destination off the walking graph, such as a target at sea, has no walking estimate: nothing is left to go
			if (currentH == CostArithmetic.INF && ctx.isDestination(tile)) currentH = 0;
			if (currentH == CostArithmetic.INF) continue;
			int currentPriority = priority(cost, currentH, heuristicWeight);
			if (currentPriority > queuedPriority)
			{
				ctx.push(state, cost, currentPriority, false, PUSH_REKEY);
				ctx.count(REKEYS);
				continue;
			}
			ctx.count(STATES_POPPED);
			if (target.isTarget(tile) && goal.accepts(tile, banked))
				return Result.reached(cost, state, ctx.snapshot(), ctx.reconstruct(startState, state));
			if (closest.consider(state, tile, cost))
				progressed.run();
			if (ctx.space.isBase(node))
			{
				ctx.walkBase(node, banked, state, cost);
				ctx.addBlockedOrigins(tile, banked, state, cost);
			}
			else
			{
				for (int next : target.collision().ordinaryWalkingNeighbors(tile))
					ctx.relaxWalking(next, banked, state, cost);
				ctx.addBlockedOrigins(tile, banked, state, cost);
			}
			ctx.relaxBank(node, banked, state, cost);
			ctx.relaxLocalTransports(tile, banked, state, cost);
			ctx.relaxQueryTransports(tile, banked, state, cost);
		}
		return Result.unreachable(ctx.snapshot(), startPath,
			closest.path(ctx, startState, startPath), closest.cost());
	}

	// A transport offered at the least it could cost, queued from state from at cost in layer banked, for state
	private static final class Offered
	{
		final QueryTransports.Offer offer;
		final int from, cost, state;
		final BankVisitState banked;

		Offered(QueryTransports.Offer offer, int from, BankVisitState banked, int cost, int state)
		{
			this.offer = offer;
			this.from = from;
			this.banked = banked;
			this.cost = cost;
			this.state = state;
		}
	}

	/**
	 * The transport behind each state a transport edge last improved, keyed by state. Only those
	 * few states have an entry, so a search does not pay for one slot per reachable tile. An
	 * entry records the cost it set; every later improvement of the state lowers {@code best},
	 * so an entry still applies exactly when its cost equals the state's best cost, and walking
	 * improvements need not touch the map.
	 */
	private static final class TransportWins
	{
		private final PrimitiveIntHashMap<Win> wins = new PrimitiveIntHashMap<>(64);

		void record(int state, Transport transport, int cost)
		{
			if (transport == null) return;
			Win win = wins.get(state);
			if (win == null) wins.put(state, new Win(transport, cost));
			else
			{
				win.transport = transport;
				win.cost = cost;
			}
		}

		/** The transport that reached {@code state} at {@code bestCost}, or null for any other step. */
		Transport at(int state, int bestCost)
		{
			Win win = wins.get(state);
			return win != null && win.cost == bestCost ? win.transport : null;
		}

		private static final class Win
		{
			Transport transport;
			int cost;

			Win(Transport transport, int cost)
			{
				this.transport = transport;
				this.cost = cost;
			}
		}
	}

	/**
	 * The popped tile nearest to any target: minimum squared Euclidean distance, then travelled
	 * cost, then x, then y.
	 *
	 * <p>Only popped states compete: a state improved by a rekey after its last pop never wins
	 * the tie-break, which can shift which partial path a cut-off search returns.
	 */
	private static final class Closest
	{
		private final TargetOverlay target;
		private int state = -1, cost = CostArithmetic.INF, x, y;
		private int distance = Integer.MAX_VALUE;

		Closest(TargetOverlay target)
		{
			this.target = target;
		}

		boolean consider(int state, int tile, int cost)
		{
			int remaining = Integer.MAX_VALUE;
			for (int i = 0; i < target.targetCount(); i++)
				remaining = Math.min(remaining, WorldPointUtil.distanceBetween(target.packedTarget(i), tile,
					WorldPointUtil.EUCLIDEAN_SQUARED_DISTANCE_METRIC));
			int tileX = WorldPointUtil.unpackWorldX(tile), tileY = WorldPointUtil.unpackWorldY(tile);
			if (remaining < distance
				|| (remaining == distance && cost < this.cost)
				|| (remaining == distance && cost == this.cost && tileX < x)
				|| (remaining == distance && cost == this.cost && tileX == x && tileY < y))
			{
				this.state = state;
				this.cost = cost;
				this.distance = remaining;
				this.x = tileX;
				this.y = tileY;
				return true;
			}
			return false;
		}

		AStarRoute path(SearchCtx ctx, int startState, AStarRoute startPath)
		{
			return state < 0 ? startPath : ctx.reconstruct(startState, state);
		}

		int cost()
		{
			return state < 0 ? 0 : cost;
		}
	}

	/**
	 * One search's mutable state: the workspace arrays, queue, counters and the per-query
	 * settings the relax helpers share. A single instance lives for the whole search — the
	 * {@code best}/{@code previous} arrays stay final fields and nothing in the relax loop
	 * allocates — so the helpers stay monomorphic private methods the JIT inlines like the
	 * static methods they replace.
	 */
	private static final class SearchCtx
	{
		final TargetOverlay target;
		final SearchSpace space;
		final PreparedHeuristic heuristic;
		final TeleportCapability capability;
		final AStarMinHeap queue;
		final TransportWins transportWins = new TransportWins();
		final int[] counts = new int[COUNTERS.length];
		final PagedSearchArray best, previous;
		final int[] globalBounds;
		final int[] bestBankCost = {CostArithmetic.INF};
		final boolean restrictedHeuristic, optimized;
		final double heuristicWeight;
		final int tileStates;
		final QueryTransports extra;
		int startState = -1;
		// The least cost any destination has been reached at so far, which an offered transport can only matter by
		// beating
		int incumbent = CostArithmetic.INF;
		// Offered transports in the queue, by their state less offerStates: past every tile and hub state
		final int offerStates;
		private final List<Offered> offered = new ArrayList<>();

		SearchCtx(TargetOverlay target, PreparedHeuristic heuristic, int start, boolean optimized,
			double heuristicWeight, SearchRestrictions restrictions, StartOverlay startOverlay, QueryTransports extra)
		{
			this.extra = extra;
			this.target = target;
			this.heuristic = heuristic;
			this.optimized = optimized;
			this.heuristicWeight = heuristicWeight;
			space = SearchSpace.create(target, start, restrictions, startOverlay);
			// Aboard, nothing is cast until the boat docks: its hubs then cast what each landing allows
			capability = extra.startsAboard() ? TeleportCapability.NONE : capabilityAt(start);
			tileStates = space.tileCount * 2;
			int stateCount = tileStates + (capability == TeleportCapability.ALL ? 0 : HUB_STATES);
			offerStates = tileStates + HUB_STATES;
			best = new PagedSearchArray(stateCount, CostArithmetic.INF);
			previous = new PagedSearchArray(stateCount, 0);
			restrictedHeuristic = capability != TeleportCapability.ALL && hasGlobals(target.account());
			globalBounds = restrictedHeuristic ? computeGlobalBounds() : null;
			queue = new AStarMinHeap(Math.min(stateCount, 32_768));
		}

		private void count(Counter counter)
		{
			counts[counter.ordinal()]++;
		}

		private Counters snapshot()
		{
			return new Counters(counts.clone(), capability.name(), !restrictedHeuristic);
		}

		/** Makes {@code cost} the best known cost of {@code state}, reached from {@code from}, and queues it. */
		private void improve(int state, int from, int cost, Transport transport, int priority, int kind)
		{
			boolean newState = best.get(state) == CostArithmetic.INF;
			best.set(state, cost);
			previous.set(state, from);
			transportWins.record(state, transport, cost);
			push(state, cost, priority, newState, kind);
		}

		private void walkBase(int node, BankVisitState banked, int from, int cost)
		{
			int mask = space.stat.walkingMask(node);
			emit(banked, from, mask, 6, node - 1, cost);
			emit(banked, from, mask, 2, node + 1, cost);
			emit(banked, from, mask, 4, space.stat.southNode(node), cost);
			emit(banked, from, mask, 0, space.stat.northNode(node), cost);
			int south = space.stat.southNode(node), north = space.stat.northNode(node);
			emit(banked, from, mask, 5, south < 0 ? -1 : south - 1, cost);
			emit(banked, from, mask, 3, south < 0 ? -1 : south + 1, cost);
			emit(banked, from, mask, 7, north < 0 ? -1 : north - 1, cost);
			emit(banked, from, mask, 1, north < 0 ? -1 : north + 1, cost);
		}

		private void emit(BankVisitState banked, int from, int mask, int bit, int next, int cost)
		{
			if ((mask & (1 << bit)) != 0 && next >= 0 && next < space.baseCount && space.stepAllowed(from / 2, next))
				relaxState(from, stateForNode(next, banked), cost, 1, null, PUSH_WALKING);
		}

		private void addBlockedOrigins(int tile, BankVisitState banked, int from, int cost)
		{
			CollisionMap collision = target.collision();
			if (collision.isBlocked(WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile), WorldPointUtil.unpackWorldPlane(tile))) return;
			int x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile), plane = WorldPointUtil.unpackWorldPlane(tile);
			for (int direction = 0; direction < 4; direction++)
			{
				int next = WorldPointUtil.packWorldPoint(x + GameWalkOrder.ORDER_DX[direction],
					y + GameWalkOrder.ORDER_DY[direction], plane);
				if (collision.isBlocked(WorldPointUtil.unpackWorldX(next), WorldPointUtil.unpackWorldY(next), WorldPointUtil.unpackWorldPlane(next)) && space.hasLocalOrigin(next, banked))
					relaxWalking(next, banked, from, cost);
			}
		}

		private void relaxWalking(int tile, BankVisitState banked, int from, int cost)
		{
			int node = space.node(tile);
			if (node >= 0 && space.stepAllowed(from / 2, node))
				relaxState(from, stateForNode(node, banked), cost, 1, null, PUSH_WALKING);
		}

		private void relaxBank(int node, BankVisitState banked, int from, int cost)
		{
			if (banked == BankVisitState.BANKED || !target.account().bankPathEnabled() || !space.isUsableBankNode(node)) return;
			// A bank counts as reached once its visit is paid, so banks outside the player's
			// preferred set compare by arrival plus their extra cost, like bestBankCost.
			int bankedCost = CostArithmetic.add(cost, target.account().bankVisitCost(space.tile(node)));
			if (bankedCost == CostArithmetic.INF) return;
			relaxState(from, stateForNode(node, BankVisitState.BANKED), bankedCost, 0, null, PUSH_BANKING);
			// With hubs (a start without every global castable) the banked hub of this tile's
			// capability casts them. Without, they are cast here, as far as this bank tile's own
			// wilderness level allows.
			if (capability == TeleportCapability.ALL)
			{
				TeleportCapability here = capabilityAt(space.tile(node));
				for (int i = 0; i < target.account().globalCount(here, BankVisitState.BANKED); i++)
				{
					int destination = target.account().globalDestination(here, BankVisitState.BANKED, i);
					if (!space.globalAllowed(here, destination)) continue;
					if (!optimized || bankedCost <= bestBankCost[0])
						relaxTransport(from, BankVisitState.BANKED, bankedCost, destination, target.account().globalCost(here, BankVisitState.BANKED, i), target.account().globalTransport(here, BankVisitState.BANKED, i), PUSH_GLOBAL);
					else if (space.node(destination) >= 0)
						count(BANK_GLOBAL_SUPPRESSED);
				}
			}
		}

		private void relaxLocalTransports(int tile, BankVisitState banked, int from, int cost)
		{
			PreparedRoutingAccount.View view = target.account().localView(banked);
			int start = IntArrays.lowerBound(view.origins, tile);
			for (int i = start; i < view.destinations.length && view.origins[i] == tile; i++)
			{
				int node = space.node(view.destinations[i]);
				// A transport's landing tile is gated exactly like a walked neighbour: crossing the
				// wilderness ditch is a transport, and must not bypass the avoid-wilderness gate.
				if (node < 0 || !space.stepAllowed(from / 2, node)) continue;
				relaxTransport(from, banked, cost, view.destinations[i], view.costs[i], view.transports[i], PUSH_LOCAL);
			}
		}

		boolean isDestination(int tile)
		{
			int index = target.targetIndex(tile);
			return index >= 0 && target.isDestination(index);
		}

		private void relaxQueryTransports(int tile, BankVisitState banked, int from, int cost)
		{
			for (QueryTransports.Offer offer : extra.offersAt(tile, banked))
			{
				// A transport known already, or worked out for the other layer, is taken at once
				Transport known = offer.known();
				if (known != null)
				{
					relaxQueryTransport(from, banked, cost, known);
					continue;
				}
				int node = space.node(offer.least.getDestination());
				if (node < 0 || !space.stepAllowed(from / 2, node)) continue;
				int state = stateForNode(node, banked), least = CostArithmetic.add(cost, offer.least.getDuration());
				if (least == CostArithmetic.INF || least >= Math.min(best.get(state), incumbent)) continue;
				int h = effectiveHeuristic(state, least);
				if (h == CostArithmetic.INF) continue;
				// Queued at the least it could cost, apart from the state's own cost, so a route there it doesn't beat is
				// never held back by it
				offered.add(new Offered(offer, from, banked, cost, state));
				push(offerStates + offered.size() - 1, least, priority(least, h, heuristicWeight), false, PUSH_LOCAL);
			}
		}

		// The offered transport the queue has reached at the least it could cost: worked out within what could still
		// beat the route to its destination, and to any destination, so far
		private void workOut(int index)
		{
			Offered o = offered.get(index);
			int bound = Math.min(best.get(o.state), incumbent);
			Transport transport = o.offer.workOut(bound == CostArithmetic.INF ? Integer.MAX_VALUE : bound - o.cost);
			if (transport != null) relaxQueryTransport(o.from, o.banked, o.cost, transport);
		}

		private void relaxQueryTransport(int from, BankVisitState banked, int cost, Transport transport)
		{
			int node = space.node(transport.getDestination());
			if (node < 0 || !space.stepAllowed(from / 2, node)) return;
			if (isDestination(transport.getDestination()))
			{
				// Onto a destination, perhaps one at sea the walking estimate can't see: nothing is left to estimate.
				// A target the estimate is only pointed at, such as a mooring, is relaxed like any other tile
				count(TRANSPORT_CANDIDATES);
				int state = stateForNode(node, banked), arrived = CostArithmetic.add(cost, transport.getDuration());
				if (arrived != CostArithmetic.INF && arrived < best.get(state))
					improve(state, from, arrived, transport, arrived, PUSH_LOCAL);
				if (arrived != CostArithmetic.INF) incumbent = Math.min(incumbent, arrived);
				return;
			}
			relaxTransport(from, banked, cost, transport.getDestination(), transport.getDuration(), transport, PUSH_LOCAL);
		}

		private void relaxTransport(int from, BankVisitState banked, int cost, int destination, int stepCost,
			Transport transport, int pushKind)
		{
			count(TRANSPORT_CANDIDATES);
			int node = space.node(destination);
			if (node >= 0) relaxState(from, stateForNode(node, banked), cost, stepCost, transport, pushKind);
		}

		private void relaxState(int from, int state, int cost, int stepCost, Transport transport, int pushKind)
		{
			int candidate = CostArithmetic.add(cost, stepCost);
			if (candidate == CostArithmetic.INF) return;
			if (pushKind == PUSH_WALKING) count(WALKING_RELAXATIONS); else count(TRANSPORT_RELAXATIONS);
			if (candidate >= best.get(state)) return;
			updateBestBank(state, candidate);
			int h = effectiveHeuristic(state, candidate);
			if (h == CostArithmetic.INF)
	{ count(HEURISTIC_UNREACHABLE); return;
	}
			improve(state, from, candidate, transport, priority(candidate, h, heuristicWeight), pushKind);
		}

		private void seedGlobals(int startState, int startCost)
		{
			int count = target.account().globalCount(capability, BankVisitState.CARRIED);
			for (int i = 0; i < count; i++)
			{
				count(TRANSPORT_CANDIDATES);
				int destination = target.account().globalDestination(capability, BankVisitState.CARRIED, i);
				// This duplicates the start-capability hub: the hub offers these transports again when
				// it pops, but seeding them here starts their states without a hub round-trip.
				if (!space.globalAllowed(capability, destination)) continue;
				int node = space.node(destination);
				if (node < 0) continue;
				relaxState(startState, stateForNode(node, BankVisitState.CARRIED), startCost,
					target.account().globalCost(capability, BankVisitState.CARRIED, i),
					target.account().globalTransport(capability, BankVisitState.CARRIED, i), PUSH_GLOBAL);
			}
		}

		private void activateGlobal(int tile, int from, BankVisitState banked, int cost)
		{
			TeleportCapability tileCapability = capabilityAt(tile);
			if (target.account().globalCount(tileCapability, banked) == 0) return;
			int state = hub(tileStates, tileCapability, banked);
			if (cost < best.get(state)) improve(state, from, cost, null, cost, PUSH_GLOBAL);
		}

		private void relaxGlobalHub(int state, int cost)
		{
			TeleportCapability hubCap = hubCapability(tileStates, state);
			BankVisitState banked = ((state - tileStates) & 1) != 0 ? BankVisitState.BANKED : BankVisitState.CARRIED;
			// A hub stands for every tile in its wilderness band, so the capability doubles as the
			// source position a global teleport is checked against.
			int count = target.account().globalCount(hubCap, banked);
			for (int i = 0; i < count; i++)
			{
				count(TRANSPORT_CANDIDATES);
				int destination = target.account().globalDestination(hubCap, banked, i);
				if (!space.globalAllowed(hubCap, destination)) continue;
				int node = space.node(destination);
				if (node < 0) continue;
				int stepCost = target.account().globalCost(hubCap, banked, i);
				int next = stateForNode(node, banked), candidate = CostArithmetic.add(cost, stepCost);
				if (candidate == CostArithmetic.INF) continue;
				count(TRANSPORT_RELAXATIONS);
				if (candidate < best.get(next))
					improve(next, state, candidate, target.account().globalTransport(hubCap, banked, i), candidate,
						PUSH_GLOBAL);
			}
		}

		private AStarRoute reconstruct(int start, int terminal)
		{
			ArrayList<PathStep> result = new ArrayList<>();
			int[] costs = new int[16];
			byte[] arrivals = new byte[16];
			int count = 0;
			for (int state = terminal; ; state = previous.get(state))
			{
				if (state >= tileStates) continue;
				if (count == costs.length)
				{
					costs = Arrays.copyOf(costs, count * 2);
					arrivals = Arrays.copyOf(arrivals, count * 2);
				}
				result.add(new PathStep(space.tile(state / 2),
					(state & 1) != 0 ? BankVisitState.BANKED : BankVisitState.CARRIED,
					transportWins.at(state, best.get(state))));
				costs[count] = state == start ? 0 : best.get(state);
				int from = state == start ? start : previous.get(state);
				arrivals[count++] = from < tileStates ? AStarRoute.FROM_STEP
					: AStarRoute.fromHub(hubCapability(tileStates, from));
				if (state == start) break;
			}
			java.util.Collections.reverse(result);
			int[] forwardCosts = new int[count];
			byte[] forwardArrivals = new byte[count];
			for (int i = 0; i < count; i++)
			{
				forwardCosts[i] = costs[count - 1 - i];
				forwardArrivals[i] = arrivals[count - 1 - i];
			}
			return new AStarRoute(result, forwardArrivals, forwardCosts);
		}

		private int heuristicValue(int state)
		{
			int[] page = space.heuristicPage(state);
			int slot = state & SearchSpace.HEURISTIC_PAGE_MASK;
			int cached = page[slot];
			if (cached != 0)
			{
				count(HEURISTIC_CACHE_HITS);
				return cached == SearchSpace.CACHED_INF ? CostArithmetic.INF : cached - 1;
			}
			int node = state / 2;
			BankVisitState banked = (state & 1) != 0 ? BankVisitState.BANKED : BankVisitState.CARRIED;
			int value = space.isBase(node)
				? heuristic.estimateBaseNode(space.tile(node), banked, space.stat.routingComponent(node))
				: space.inStartOverlay(node) ? 0
				: heuristic.estimate(space.tile(node), banked, space.components(node));
			page[slot] = value == CostArithmetic.INF ? SearchSpace.CACHED_INF : value + 1;
			return value;
		}

		private int effectiveHeuristic(int state, int cost)
		{
			BankVisitState banked = (state & 1) != 0 ? BankVisitState.BANKED : BankVisitState.CARRIED;
			int resolved;
			if (banked == BankVisitState.BANKED)
			{
				count(HEURISTIC_EVALUATIONS);
				resolved = heuristicValue(state);
			}
			else
			{
				int unbanked = heuristicValue(state);
				count(HEURISTIC_EVALUATIONS);
				if (!optimized || !space.bankGlobalRelevant()
					|| CostArithmetic.add(cost, target.account().bankVisitCost()) <= bestBankCost[0])
					resolved = unbanked;
				else
				{
					int bankedHeuristic = heuristicValue(state | 1);
					count(HEURISTIC_EVALUATIONS);
					count(BANK_DOMINATED);
					resolved = bankedHeuristic == CostArithmetic.INF ? unbanked : Math.max(unbanked, bankedHeuristic);
				}
			}
			boolean allGlobalsActivated = restrictedHeuristic
				&& best.get(hub(tileStates, TeleportCapability.ALL, banked)) <= cost;
			if (restrictedHeuristic && (capabilityAt(space.tile(state / 2)) != TeleportCapability.ALL
				|| !allGlobalsActivated))
			{
				count(RESTRICTED_HEURISTIC_STATES);
				int restricted = Math.min(resolved, globalBounds[banked == BankVisitState.BANKED ? 1 : 0]);
				return restricted;
			}
			count(NORMAL_HEURISTIC_STATES);
			return resolved;
		}

		/** Records the cheapest bank visit so far: arrival at a usable bank plus that bank's visit cost. */
		private void updateBestBank(int state, int cost)
		{
			if (optimized && (state & 1) == 0 && space.bankGlobalRelevant() && cost < bestBankCost[0]
				&& space.isUsableBankNode(state / 2))
			{
				int visited = CostArithmetic.add(cost, target.account().bankVisitCost(space.tile(state / 2)));
				if (visited < bestBankCost[0])
				{
					bestBankCost[0] = visited;
					count(BEST_BANK_UPDATES);
				}
			}
		}

		private void push(int state, int cost, int priority, boolean uniqueState, int kind)
		{
			if (priority == CostArithmetic.INF) return;
			queue.push(priority, cost, state);
			if (kind == PUSH_WALKING) count(WALKING_PQ_PUSHES);
			else if (kind == PUSH_LOCAL) count(LOCAL_TRANSPORT_PQ_PUSHES);
			if (uniqueState) count(UNIQUE_STATES_REACHED);
		}

		private int[] computeGlobalBounds()
		{
			int[] result = {CostArithmetic.INF, CostArithmetic.INF};
			for (int layer = 0; layer < 2; layer++)
			{
				BankVisitState banked = layer != 0 ? BankVisitState.BANKED : BankVisitState.CARRIED;
				for (int i = 0; i < target.account().globalCount(banked); i++)
				{
					int node = space.node(target.account().globalDestination(banked, i));
					if (node >= 0)
						result[layer] = Math.min(result[layer], CostArithmetic.add(target.account().globalCost(banked, i),
							heuristicValue(stateForNode(node, banked))));
				}
			}
			return result;
		}
	}

	static int priority(int cost, int heuristic, double weight)
	{
		if (heuristic == CostArithmetic.INF) return CostArithmetic.INF;
		long weighted = Math.round(weight * heuristic);
		return weighted >= CostArithmetic.INF - cost ? CostArithmetic.INF - 1 : cost + (int) weighted;
	}

	static void validateHeuristicWeight(double weight)
	{
		if (!(weight > 0) || !Double.isFinite(weight))
			throw new IllegalArgumentException("heuristic weight must be positive and finite");
	}

	static int stateForNode(int node, BankVisitState banked)
	{
		return SiteGraph.stateId(node, banked);
	}

	private static boolean hasGlobals(PreparedRoutingAccount account)
	{
		// Every capability's globals are among ALL's.
		return account.allowTransports() && (account.globalCount(BankVisitState.CARRIED) != 0
			|| account.globalCount(BankVisitState.BANKED) != 0);
	}

	private static final int PUSH_INITIAL = 0;
	private static final int PUSH_WALKING = 1;
	private static final int PUSH_LOCAL = 2;
	private static final int PUSH_GLOBAL = 3;
	private static final int PUSH_BANKING = 4;
	private static final int PUSH_REKEY = 5;

	private static TeleportCapability capabilityAt(int tile)
	{
		return TeleportCapability.at(tile);
	}
	private static final TeleportCapability[] CAPABILITIES = TeleportCapability.values();
	private static final int HUB_STATES = CAPABILITIES.length * 2;

	/** The hub state casting the globals {@code capability} allows, in one bank layer. */
	private static int hub(int tileStates, TeleportCapability capability, BankVisitState banked)
	{
		return tileStates + capability.ordinal() * 2 + (banked == BankVisitState.BANKED ? 1 : 0);
	}
	private static TeleportCapability hubCapability(int tileStates, int hubState)
	{
		return CAPABILITIES[(hubState - tileStates) / 2];
	}


	public static final class Result
	{
		@Getter @Accessors(fluent = true) private final boolean reached, cancelled;
		@Getter @Accessors(fluent = true) private final int cost, terminalState, closestCost;
		@Getter @Accessors(fluent = true) private final Counters counters;
		private final AStarRoute path, closestPath;
		private Result(boolean reached, boolean cancelled, int cost, int terminalState, Counters counters, AStarRoute path,
			AStarRoute closestPath, int closestCost)
		{
			this.reached = reached; this.cancelled = cancelled; this.cost = cost; this.terminalState = terminalState; this.counters = counters; this.path = path;
			this.closestPath = closestPath; this.closestCost = closestCost;
		}
		static Result reached(int cost, int state, Counters counters, AStarRoute path)
	{ return new Result(true, false, cost, state, counters, path, path, cost);
	}
		static Result unreachable(Counters counters, AStarRoute path, AStarRoute closestPath, int closestCost)
	{ return new Result(false, false, CostArithmetic.INF, -1, counters, path, closestPath, closestCost);
	}
		static Result cancelled(Counters counters, AStarRoute path)
	{ return cancelled(counters, path, path, 0);
	}
		static Result cancelled(Counters counters, AStarRoute path, AStarRoute closestPath, int closestCost)
	{ return new Result(false, true, CostArithmetic.INF, -1, counters, path, closestPath, closestCost);
	}
		public List<PathStep> path()
	{ return path.steps();
	}
		/** {@link #path()} with the search's knowledge of how each step was reached. */
		public AStarRoute route()
	{ return path;
	}
		/** Route to the popped tile nearest a target; the full route when a target was reached. */
		public List<PathStep> closestPath()
	{ return closestPath.steps();
	}
		/** {@link #closestPath()} with the search's knowledge of how each step was reached. */
		public AStarRoute closestRoute()
	{ return closestPath;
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

	private static final Counter[] COUNTERS = Counter.values();

	public static final class Counters
	{
		private final int[] counts;
		@Getter @Accessors(fluent = true) private final String initialCapability;
		@Getter @Accessors(fluent = true) private final boolean normalHeuristicEnabledAtStart;

		private Counters(int[] counts, String initialCapability, boolean normalHeuristicEnabledAtStart)
		{
			this.counts = counts;
			this.initialCapability = initialCapability;
			this.normalHeuristicEnabledAtStart = normalHeuristicEnabledAtStart;
		}

		public static Counters empty()
		{
			return new Counters(new int[COUNTERS.length], "UNKNOWN", false);
		}

		public int get(Counter counter)
		{
			return counts[counter.ordinal()];
		}
	}

	private static final class SearchSpace
	{
		private static final int STATUS_CLEAR = 1;
		private static final int STATUS_WILDERNESS = 2;
		private static final int STATUS_BLOCKED_REGION = 4;

		final RoutingStatic stat; final int[] extraTiles, extraSites; final int[][] extraComponents;
		/** Which extra tiles the start overlay added, by extra index. */
		private final BitSet startOverlayExtras;
		final int baseCount, tileCount; private final PreparedRoutingAccount account;
		private SearchRestrictions restrictions = SearchRestrictions.none();
		/**
		 * Per-node gate status bits, computed on first ask: entering the wilderness or the blocked
		 * league region is asked about on every walking edge, so the lookups are memoised. Only
		 * allocated while a gate is active.
		 */
		private byte[] gateBits;
		static final int HEURISTIC_PAGE_BITS = 10;
		static final int HEURISTIC_PAGE_MASK = (1 << HEURISTIC_PAGE_BITS) - 1;
		/** Cache encoding of an infinite heuristic; other values are stored plus one, so 0 means absent. */
		static final int CACHED_INF = -1;
		/**
		 * Each tile state's heuristic, filled on first lookup. The heuristic depends only on the
		 * state, but the search asks for it at every improving relaxation, again when the state
		 * pops and for the banked twin of a bank-dominated state. Pages are allocated on first
		 * touch, so a search pays only for the regions it reaches.
		 */
		private int[][] heuristicPages;
		private SearchSpace(RoutingStatic stat, PreparedRoutingAccount account, int[] extraTiles,
			int[][] extraComponents, int[] extraSites, BitSet startOverlayExtras)
	{ this.stat = stat; this.account = account; this.extraTiles = extraTiles; this.extraComponents = extraComponents;
		this.extraSites = extraSites; this.startOverlayExtras = startOverlayExtras; baseCount = stat.searchTileCount(); tileCount = baseCount + extraTiles.length;
	}
		static SearchSpace create(TargetOverlay target, int start, SearchRestrictions restrictions,
			StartOverlay startOverlay)
		{
			RoutingStatic stat = target.routingStatic(); int[] values = new int[stat.siteCount() + target.targetCount() + 1]; int count = 0;
			for (int site = 0; site < stat.siteCount(); site++) count = add(values, count, stat.siteTile(site), stat);
			for (int i = 0; i < target.targetCount(); i++) count = add(values, count, target.packedTarget(i), stat);
			count = add(values, count, start, stat);
			for (int i = 1; i < count; i++)
	{ int value = values[i], j = i - 1; while (j >= 0 && Integer.compareUnsigned(values[j], value) > 0) values[j + 1] = values[j--]; values[j + 1] = value;
	}
			int extraCount = 0; for (int i = 0; i < count; i++) if (stat.searchIndex(values[i]) < 0) values[extraCount++] = values[i];
			int[] extras = IntArrays.union(Arrays.copyOf(values, extraCount), startOverlay.tiles()); extraCount = extras.length;
			BitSet overlayExtras = new BitSet(extraCount);
			if (startOverlay.size() != 0)
				for (int i = 0; i < extraCount; i++) if (startOverlay.contains(extras[i])) overlayExtras.set(i);
			int[][] components = new int[extraCount][];
			int[] sites = new int[extraCount];
			for (int i = 0; i < extraCount; i++)
	{ int tile = extras[i], site = stat.siteIndex(tile), targetIndex = target.targetIndex(tile); sites[i] = site;
		components[i] = targetIndex >= 0 ? target.componentsView(targetIndex) : site >= 0 ? stat.siteComponents(site) : stat.attachments(tile, target.collision());
	}
			SearchSpace space = new SearchSpace(stat, target.account(), extras, components, sites, overlayExtras);
			space.restrictions = restrictions;
			if (restrictions.anyGate())
			{
				space.gateBits = new byte[space.tileCount];
			}
			return space;
		}
		private static int add(int[] values, int count, int value, RoutingStatic stat)
	{ if (stat.searchIndex(value) >= 0) return count; for (int i = 0; i < count; i++) if (values[i] == value) return count; values[count] = value; return count + 1;
	}
		int node(int tile)
	{ int base = stat.searchIndex(tile); if (base >= 0) return base; int extra = IntArrays.binarySearch(extraTiles, tile); return extra < 0 ? -1 : baseCount + extra;
	}
		int state(int tile, BankVisitState banked)
	{ return stateForNode(node(tile), banked);
	}
		int tile(int node)
	{ return node < baseCount ? stat.searchTile(node) : extraTiles[node - baseCount];
	}
		boolean inStartOverlay(int node)
	{ return node >= baseCount && startOverlayExtras.get(node - baseCount);
	}
		int[] components(int node)
	{ return extraComponents[node - baseCount];
	}
		int[] heuristicPage(int state)
		{
			if (heuristicPages == null) heuristicPages = new int[((tileCount * 2) >> HEURISTIC_PAGE_BITS) + 1][];
			int index = state >> HEURISTIC_PAGE_BITS;
			int[] page = heuristicPages[index];
			if (page == null)
			{
				page = new int[1 << HEURISTIC_PAGE_BITS];
				heuristicPages[index] = page;
			}
			return page;
		}
		boolean isBase(int node)
	{ return node < baseCount;
	}
		/** A bank in the world (static topology) that this account may use (prepared account). */
		boolean isUsableBankNode(int node)
	{ return isBankNode(node) && account.bankAccessible(tile(node));
	}
		boolean isBankNode(int node)
	{ return node < baseCount ? stat.isBankNode(node) : stat.isBankSite(extraSites[node - baseCount]);
	}
		boolean bankGlobalRelevant()
		{ return account.allowTransports() && account.bankPathEnabled();
		}
		boolean hasLocalOrigin(int tile, BankVisitState banked)
	{ PreparedRoutingAccount.View view = account.localView(banked); int index = IntArrays.lowerBound(view.origins, tile); return index < view.destinations.length && view.origins[index] == tile;
	}
		/** The node's wilderness/blocked-region status bits, computed on first ask. */
		private int gateStatus(int node)
		{
			int value = gateBits[node];
			if (value == 0)
			{
				int tile = tile(node);
				value = STATUS_CLEAR
					| (WildernessChecker.isInWilderness(tile) ? STATUS_WILDERNESS : 0)
					| (restrictions.inBlockedRegion(tile) ? STATUS_BLOCKED_REGION : 0);
				gateBits[node] = (byte) value;
			}
			return value;
		}
		/** The tile-to-tile gate: a step may not enter the wilderness or the blocked region. */
		boolean stepAllowed(int fromNode, int toNode)
		{
			if (gateBits == null) return true;
			int from = gateStatus(fromNode), to = gateStatus(toNode);
			return restrictions.stepAllowed((from & STATUS_WILDERNESS) != 0, (to & STATUS_WILDERNESS) != 0,
				(from & STATUS_BLOCKED_REGION) != 0, (to & STATUS_BLOCKED_REGION) != 0);
		}
		/** Whether a global cast with {@code capability} (the source band) may land on the tile. */
		boolean globalAllowed(TeleportCapability capability, int destination)
		{
			return restrictions.globalAllowed(capability, destination);
		}
	}
}
