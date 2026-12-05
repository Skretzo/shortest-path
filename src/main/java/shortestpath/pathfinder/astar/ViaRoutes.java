package shortestpath.pathfinder.astar;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.experimental.Accessors;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.PathStep;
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
	/** Why no route through the transport was found. */
	public enum Outcome
	{
		FOUND,
		/** The account cannot take it in either bank layer. */
		UNUSABLE,
		/** No route reaches where it is taken (or, for a teleport, a bank to fetch its items). */
		NO_ROUTE_TO_IT,
		/** No route from where it lands reaches the target. */
		NO_ROUTE_FROM_IT,
		CANCELLED
	}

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
			return route.cost(route.size() - 1);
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
		PreparedRoutingAccount account = target.overlay().account();
		Outcome failure = Outcome.UNUSABLE;
		AStarRoute best = null;
		for (BankVisitState layer : BankVisitState.values())
		{
			// Teleports: each is cast where leg 1 ends, at the start or the nearest bank.
			for (Transport via : vias)
			{
				if (via.getOrigin() != Transport.UNDEFINED_ORIGIN
					|| globalCost(account, TeleportCapability.ALL, layer, via) < 0) continue;
				if (cancelled.getAsBoolean()) return new Via(Outcome.CANCELLED, null, System.nanoTime() - started);
				AStarRoute leg1 = teleportLeg1(graph, collision, account, start, startOverlay, via, layer,
					restrictions, cancelled);
				int castFrom = leg1 == null ? start : leg1.steps().get(leg1.size() - 1).getPackedPosition();
				int viaCost = leg1 == null ? -1 : globalCost(account, TeleportCapability.at(castFrom), layer, via);
				if (viaCost < 0)
				{
					failure = worse(failure, Outcome.NO_ROUTE_TO_IT);
					continue;
				}
				AStarRoute route = finish(target, leg1, viaCost, via, layer, TeleportCapability.at(castFrom),
					restrictions, goal, cancelled);
				if (route != null) best = better(best, route);
				else failure = worse(failure, cancelled.getAsBoolean() ? Outcome.CANCELLED : Outcome.NO_ROUTE_FROM_IT);
			}
			// Transports with origins: one search to whichever origin is nearest.
			Map<Integer, List<Transport>> byOrigin = new HashMap<>();
			Map<Transport, Integer> costs = new HashMap<>();
			for (Transport via : vias)
			{
				if (via.getOrigin() == Transport.UNDEFINED_ORIGIN) continue;
				int cost = localCost(account, layer, via);
				if (cost < 0) continue;
				costs.put(via, cost);
				byOrigin.computeIfAbsent(via.getOrigin(), o -> new ArrayList<>()).add(via);
			}
			if (byOrigin.isEmpty()) continue;
			if (cancelled.getAsBoolean()) return new Via(Outcome.CANCELLED, null, System.nanoTime() - started);
			PreparedTarget leg = PreparedTarget.prepare(graph, collision,
				byOrigin.keySet().stream().mapToInt(Integer::intValue).toArray());
			AStarForwardSearch.Result toOrigin = leg.search(start, cancelled, 1, restrictions,
				AStarForwardSearch.NO_PROGRESS, (tile, banked) -> banked == layer, startOverlay);
			if (!toOrigin.reached())
			{
				failure = worse(failure, cancelled.getAsBoolean() ? Outcome.CANCELLED : Outcome.NO_ROUTE_TO_IT);
				continue;
			}
			AStarRoute leg1 = toOrigin.route();
			int reached = leg1.cost(leg1.size() - 1);
			// One origin can lead to many landings (a fairy ring dials every code). Try them by the
			// heuristic's lower bound and stop once none can beat the best found.
			List<Transport> fromThere = new ArrayList<>(byOrigin.get(leg1.steps().get(leg1.size() - 1).getPackedPosition()));
			Map<Transport, Integer> bounds = new HashMap<>();
			for (Transport via : fromThere)
				bounds.put(via, CostArithmetic.add(costs.get(via),
					target.heuristic().estimate(collision, via.getDestination(), layer)));
			fromThere.sort(java.util.Comparator.comparingInt(bounds::get));
			for (Transport via : fromThere)
			{
				// An infinite estimate doesn't prove the landing unreachable (a tile the estimate
				// can't attach), so those are tried last rather than skipped.
				int bound = bounds.get(via);
				if (best != null && bound != CostArithmetic.INF
					&& CostArithmetic.add(reached, bound) >= best.cost(best.size() - 1)) continue;
				AStarRoute route = finish(target, leg1, costs.get(via), via, layer, null, restrictions, goal, cancelled);
				if (route != null) best = better(best, route);
				else failure = worse(failure, cancelled.getAsBoolean() ? Outcome.CANCELLED : Outcome.NO_ROUTE_FROM_IT);
			}
		}
		long nanos = System.nanoTime() - started;
		return best == null ? new Via(failure, null, nanos) : new Via(Outcome.FOUND, best, nanos);
	}

	/** Leg 1, the transport, then the fastest route on from where it lands; null when there is none. */
	private static AStarRoute finish(PreparedTarget target, AStarRoute leg1, int viaCost, Transport via,
		BankVisitState layer, TeleportCapability castWith, SearchRestrictions restrictions, GoalTest goal,
		BooleanSupplier cancelled)
	{
		AStarForwardSearch.Result leg2 = AStarForwardSearch.search(target.overlay(), target.heuristic(),
			via.getDestination(), cancelled, true, 1, restrictions, AStarForwardSearch.NO_PROGRESS, goal,
			StartOverlay.none(target.overlay().routingStatic()), layer);
		return leg2.reached() ? join(leg1, viaCost, via, layer, castWith, leg2.route()) : null;
	}

	private static AStarRoute better(AStarRoute best, AStarRoute candidate)
	{
		return best == null || candidate.cost(candidate.size() - 1) < best.cost(best.size() - 1) ? candidate : best;
	}

	/** The more telling of two failures: getting further along beats failing sooner. */
	private static Outcome worse(Outcome a, Outcome b)
	{
		return a.ordinal() >= b.ordinal() ? a : b;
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
			&& java.util.Objects.equals(row.getDisplayInfo(), via.getDisplayInfo())
			&& java.util.Objects.equals(row.getObjectInfo(), via.getObjectInfo());
	}
}
