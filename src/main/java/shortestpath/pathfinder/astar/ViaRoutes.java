package shortestpath.pathfinder.astar;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.experimental.Accessors;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.ViaRoute.Outcome;
import shortestpath.transport.Transport;

/**
 * The fastest route that takes one chosen transport, for answering "why not this?". It is two
 * exact searches joined at the transport: start to where it is taken, then from where it lands
 * to the target, the second starting in the bank layer the first ended in.
 *
 * <p>A transport with an origin is taken there. A teleport is cast at the start when the player
 * carries what it needs and may cast it there, else straight after the nearest bank visit. Each
 * leg is exact; the join only fixes the bank layer at the transport, so a route that would bank
 * after the transport when it could have banked before is not compared.
 */
public final class ViaRoutes
{
	@Getter
	@Accessors(fluent = true)
	@AllArgsConstructor
	public static final class Via
	{
		private final Outcome outcome;
		/** The joined route; null unless {@link Outcome#FOUND}. */
		private final AStarRoute route;
		private final long searchNanos;

		public int duration()
		{
			return ViaRoutes.duration(route);
		}
	}

	private ViaRoutes()
	{
	}

	/**
	 * The fastest route taking any one of {@code vias}: the ways to make one journey, such as the
	 * fairy rings that all dial one code. Their origins are searched together, so when the
	 * journeys cost differently the route ends at the nearest origin, not the cheapest overall.
	 */
	public static Via find(SiteGraph graph, CollisionMap collision, PreparedTarget target, int start,
		StartOverlay startOverlay, Collection<Transport> vias, SearchRestrictions restrictions, GoalTest goal,
		BooleanSupplier cancelled)
	{
		long started = System.nanoTime();
		Search search = new Search(graph, collision, target, start, startOverlay, restrictions, goal, cancelled);
		for (BankVisitState layer : BankVisitState.values())
		{
			if (!search.teleports(vias, layer) || !search.fromOrigins(vias, layer))
				return new Via(Outcome.CANCELLED, null, System.nanoTime() - started);
		}
		long nanos = System.nanoTime() - started;
		return search.best == null ? new Via(search.failure, null, nanos) : new Via(Outcome.FOUND, search.best, nanos);
	}

	/** One {@link #find}: its inputs, the best route so far, and the furthest failure so far. */
	private static final class Search
	{
		private final SiteGraph graph;
		private final CollisionMap collision;
		private final PreparedTarget target;
		private final int start;
		private final StartOverlay startOverlay;
		private final SearchRestrictions restrictions;
		private final GoalTest goal;
		private final BooleanSupplier cancelled;
		private AStarRoute best;
		private Outcome failure = Outcome.UNUSABLE;

		Search(SiteGraph graph, CollisionMap collision, PreparedTarget target, int start, StartOverlay startOverlay,
			SearchRestrictions restrictions, GoalTest goal, BooleanSupplier cancelled)
		{
			this.graph = graph;
			this.collision = collision;
			this.target = target;
			this.start = start;
			this.startOverlay = startOverlay;
			this.restrictions = restrictions;
			this.goal = goal;
			this.cancelled = cancelled;
		}

		private PreparedRoutingAccount account()
		{
			return target.overlay().account();
		}

		/** Tries each teleport in {@code vias}, cast at the start or after the nearest bank; false if cancelled. */
		boolean teleports(Collection<Transport> vias, BankVisitState layer)
		{
			for (Transport via : vias)
			{
				if (via.getOrigin() != Transport.UNDEFINED_ORIGIN
					|| globalCost(account(), TeleportCapability.ALL, layer, via) < 0) continue;
				if (cancelled.getAsBoolean()) return false;
				AStarRoute leg1 = teleportLeg1(graph, collision, account(), start, startOverlay, via, layer,
					restrictions, cancelled);
				int castFrom = leg1 == null ? start : last(leg1);
				int viaCost = leg1 == null ? -1 : globalCost(account(), TeleportCapability.at(castFrom), layer, via);
				if (viaCost < 0)
				{
					fail(Outcome.NO_ROUTE_TO_IT);
					continue;
				}
				finish(leg1, viaCost, via, layer, TeleportCapability.at(castFrom));
			}
			return true;
		}

		/**
		 * Tries the transports in {@code vias} that have an origin: one search to whichever origin is
		 * nearest, then on from each landing there. False if cancelled.
		 */
		boolean fromOrigins(Collection<Transport> vias, BankVisitState layer)
		{
			Map<Integer, List<Transport>> byOrigin = new HashMap<>();
			Map<Transport, Integer> costs = new HashMap<>();
			for (Transport via : vias)
			{
				if (via.getOrigin() == Transport.UNDEFINED_ORIGIN) continue;
				int cost = localCost(account(), layer, via);
				if (cost < 0) continue;
				costs.put(via, cost);
				byOrigin.computeIfAbsent(via.getOrigin(), o -> new ArrayList<>()).add(via);
			}
			if (byOrigin.isEmpty()) return true;
			if (cancelled.getAsBoolean()) return false;
			PreparedTarget origins = PreparedTarget.prepare(graph, collision,
				byOrigin.keySet().stream().mapToInt(Integer::intValue).toArray());
			AStarForwardSearch.Result toOrigin = origins.search(start, cancelled, 1, restrictions,
				AStarForwardSearch.NO_PROGRESS, (tile, banked) -> banked == layer, startOverlay);
			if (!toOrigin.reached())
			{
				fail(Outcome.NO_ROUTE_TO_IT);
				return true;
			}
			AStarRoute leg1 = toOrigin.route();
			int reached = duration(leg1);
			// One origin can lead to many landings (a fairy ring dials every code). Try them by the
			// heuristic's lower bound and stop once none can beat the best found.
			List<Transport> fromThere = new ArrayList<>(byOrigin.get(last(leg1)));
			Map<Transport, Integer> bounds = new HashMap<>();
			for (Transport via : fromThere)
				bounds.put(via, CostArithmetic.add(costs.get(via),
					target.heuristic().estimate(collision, via.getDestination(), layer)));
			fromThere.sort(Comparator.comparingInt(bounds::get));
			for (Transport via : fromThere)
			{
				// An infinite estimate doesn't prove the landing unreachable (a tile the estimate
				// can't attach), so those are tried last rather than skipped.
				int bound = bounds.get(via);
				if (best != null && bound != CostArithmetic.INF
					&& CostArithmetic.add(reached, bound) >= duration(best)) continue;
				finish(leg1, costs.get(via), via, layer, null);
			}
			return true;
		}

		/** Leg 1, the transport, then the fastest route on from where it lands, kept if it is the best. */
		private void finish(AStarRoute leg1, int viaCost, Transport via, BankVisitState layer,
			TeleportCapability castWith)
		{
			AStarForwardSearch.Result leg2 = AStarForwardSearch.search(target.overlay(), target.heuristic(),
				via.getDestination(), cancelled, true, 1, restrictions, AStarForwardSearch.NO_PROGRESS, goal,
				StartOverlay.none(target.overlay().routingStatic()), layer);
			if (!leg2.reached())
			{
				fail(Outcome.NO_ROUTE_FROM_IT);
				return;
			}
			AStarRoute route = join(leg1, viaCost, via, layer, castWith, leg2.route());
			if (best == null || duration(route) < duration(best)) best = route;
		}

		/** Keeps the failure that got furthest; see {@link Outcome}. A cancelled search says so. */
		private void fail(Outcome outcome)
		{
			Outcome actual = cancelled.getAsBoolean() ? Outcome.CANCELLED : outcome;
			if (actual.ordinal() > failure.ordinal()) failure = actual;
		}
	}

	private static int duration(AStarRoute route)
	{
		return route.cost(route.size() - 1);
	}

	private static int last(AStarRoute route)
	{
		return route.steps().get(route.size() - 1).getPackedPosition();
	}

	/**
	 * Where teleport {@code via} is cast in {@code layer}: the start when carried and castable
	 * there, else the nearest bank; null when neither.
	 */
	private static AStarRoute teleportLeg1(SiteGraph graph, CollisionMap collision, PreparedRoutingAccount account,
		int start, StartOverlay startOverlay, Transport via, BankVisitState layer, SearchRestrictions restrictions,
		BooleanSupplier cancelled)
	{
		if (layer == BankVisitState.CARRIED)
		{
			return globalCost(account, TeleportCapability.at(start), layer, via) < 0 ? null
				: AStarRoute.of(List.of(new PathStep(start, layer)), new int[1]);
		}
		if (!account.bankPathEnabled()) return null;
		int[] banks = account.accessibleBankTiles();
		if (banks.length == 0) return null;
		AStarForwardSearch.Result result = PreparedTarget.prepare(graph, collision, banks).search(start, cancelled, 1,
			restrictions, AStarForwardSearch.NO_PROGRESS, (tile, banked) -> banked == BankVisitState.BANKED,
			startOverlay);
		return result.reached() ? result.route() : null;
	}

	private static AStarRoute join(AStarRoute leg1, int viaCost, Transport via, BankVisitState layer,
		TeleportCapability castWith, AStarRoute leg2)
	{
		int offset = leg1.cost(leg1.size() - 1) + viaCost;
		int size = leg1.size() + leg2.size();
		List<PathStep> steps = new ArrayList<>(size);
		byte[] arrivals = new byte[size];
		int[] costs = new int[size];
		for (int i = 0; i < leg1.size(); i++)
		{
			steps.add(leg1.steps().get(i));
			arrivals[i] = leg1.arrival(i);
			costs[i] = leg1.cost(i);
		}
		for (int i = 0; i < leg2.size(); i++)
		{
			int at = leg1.size() + i;
			steps.add(i == 0 ? new PathStep(via.getDestination(), layer, via) : leg2.steps().get(i));
			arrivals[at] = i == 0 ? (castWith == null ? AStarRoute.FROM_STEP : AStarRoute.fromHub(castWith))
				: leg2.arrival(i);
			costs[at] = offset + leg2.cost(i);
		}
		return new AStarRoute(steps, arrivals, costs);
	}

	/** What taking local transport {@code via} costs in {@code layer}, or -1 when the account cannot. */
	private static int localCost(PreparedRoutingAccount account, BankVisitState layer, Transport via)
	{
		PreparedRoutingAccount.View view = account.localView(layer);
		for (int i = IntArrays.lowerBound(view.origins, via.getOrigin());
			i < view.destinations.length && view.origins[i] == via.getOrigin(); i++)
			if (same(view.transports[i], via)) return view.costs[i];
		return -1;
	}

	/** What casting {@code via} with {@code capability} costs in {@code layer}, or -1 when it cannot. */
	private static int globalCost(PreparedRoutingAccount account, TeleportCapability capability, BankVisitState layer,
		Transport via)
	{
		for (int i = 0; i < account.globalCount(capability, layer); i++)
			if (same(account.globalTransport(capability, layer, i), via)) return account.globalCost(capability, layer, i);
		return -1;
	}

	/**
	 * Whether the account's row is the chosen transport. Display transports can be copies (the
	 * house's are remapped), so equal endpoints, type, duration and menu text also count.
	 */
	public static boolean same(Transport row, Transport via)
	{
		return row == via || row != null && row.getOrigin() == via.getOrigin()
			&& row.getDestination() == via.getDestination() && row.getType() == via.getType()
			&& row.getDuration() == via.getDuration()
			&& Objects.equals(row.getDisplayInfo(), via.getDisplayInfo())
			&& Objects.equals(row.getObjectInfo(), via.getObjectInfo());
	}
}
