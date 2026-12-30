package shortestpath.pathfinder.astar;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.PathStep;
import shortestpath.transport.Transport;

/**
 * Finds other ways to make a trip. Each route found has its journeys charged extra from then on, and the same search
 * runs again with those costs, so it prefers whatever has not been offered yet. The charges only steer the search: a
 * route's reported cost leaves them out.
 */
public final class AlternativeRoutes
{
	private static final int MIN_BUDGET = 20;
	private static final int BUDGET_PERCENT = 25;
	// Tiles this close are one place: a transport within it is a door or a stair, not a choice of route, and teleports
	// landing within it are one choice
	private static final int SAME_PLACE_TILES = 8;
	// A search may find a route over the budget or with nothing new; its journeys are charged and it runs again
	private static final int SEARCHES_PER_ALTERNATIVE = 2;

	private AlternativeRoutes()
	{
	}

	/** A route found, its cost without charges, and the account whose charged costs it was found with. */
	@RequiredArgsConstructor
	public static final class Alternative
	{
		public final AStarForwardSearch.Result result;
		public final int cost;
		public final PreparedRoutingAccount account;
	}

	/**
	 * Up to {@code count} routes besides {@code first}, cheapest first, each going somewhere no route offered before it goes.
	 * {@code search} runs the search that found {@code first} towards the same target at other costs.
	 */
	public static List<Alternative> find(PreparedTarget target, AStarForwardSearch.Result first, int count,
		Function<PreparedTarget, AStarForwardSearch.Result> search)
	{
		int budget = Math.max(MIN_BUDGET, first.cost() * BUDGET_PERCENT / 100);
		// What a journey costs extra, by where it lands
		Map<Integer, Integer> charges = new HashMap<>();
		charge(charges, first.path(), budget);
		// Where the routes offered go: one found but not offered is charged too, but takes nothing from a later one
		Set<Integer> offered = new HashSet<>(charges.keySet());
		List<Alternative> found = new ArrayList<>();
		for (int i = 0; i < count * SEARCHES_PER_ALTERNATIVE && found.size() < count && !charges.isEmpty(); i++)
		{
			// Only the account's transports are charged, not those of this query alone, such as sailing to its target
			Map<Transport, Integer> charged = new IdentityHashMap<>();
			PreparedTarget chargedTarget = target.withExtraCosts(transport ->
			{
				int extra = isJourney(transport) ? chargeAt(charges, transport.getDestination()) : 0;
				if (extra != 0) charged.put(transport, extra);
				return extra;
			});
			AStarForwardSearch.Result result = search.apply(chargedTarget);
			if (!result.reached()) break;
			int cost = result.cost();
			for (Transport journey : journeys(result.path())) cost -= charged.getOrDefault(journey, 0);
			List<Transport> choices = choices(result.path());
			boolean isNew = choices.isEmpty() || choices.stream().anyMatch(journey ->
				offered.stream().noneMatch(tile -> isSamePlace(tile, journey.getDestination())));
			if (isNew && cost <= first.cost() + budget)
			{
				found.add(new Alternative(result, cost, chargedTarget.overlay().account()));
				for (Transport journey : choices) offered.add(journey.getDestination());
			}
			// Walking all the way costs nothing extra, so every later search would find it again
			if (choices.isEmpty()) break;
			charge(charges, result.path(), budget);
		}
		found.sort(Comparator.comparingInt(alternative -> alternative.cost));
		return found;
	}

	/** The teleports and longer transports {@code path} takes, in order. */
	public static List<Transport> journeys(List<PathStep> path)
	{
		return path.stream().map(PathStep::getTransport).filter(transport -> transport != null && isJourney(transport))
			.collect(Collectors.toList());
	}

	/**
	 * The journeys that set {@code path} apart from another route. A route that banks for a journey is chosen for that
	 * journey, not for how it gets to a bank.
	 */
	private static List<Transport> choices(List<PathStep> path)
	{
		List<Transport> banked = journeys(path.stream().filter(step -> step.getBankVisitState() == BankVisitState.BANKED)
			.collect(Collectors.toList()));
		return banked.isEmpty() ? journeys(path) : banked;
	}

	private static boolean isJourney(Transport transport)
	{
		int origin = transport.getOrigin();
		return origin == Transport.UNDEFINED_ORIGIN || origin == Transport.LOCATION_PERMUTATION
			|| WorldPointUtil.distanceBetween2D(origin, transport.getDestination()) > SAME_PLACE_TILES;
	}

	private static boolean isSamePlace(int tile, int other)
	{
		return WorldPointUtil.distanceBetween(tile, other) <= SAME_PLACE_TILES;
	}

	private static int chargeAt(Map<Integer, Integer> charges, int tile)
	{
		int charge = 0;
		for (Map.Entry<Integer, Integer> entry : charges.entrySet())
			if (isSamePlace(entry.getKey(), tile))
				charge = Math.max(charge, entry.getValue());
		return charge;
	}

	private static void charge(Map<Integer, Integer> charges, List<PathStep> path, int extra)
	{
		for (Transport journey : choices(path)) charges.merge(journey.getDestination(), extra, Integer::sum);
	}
}
