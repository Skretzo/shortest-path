package shortestpath.pathfinder.astar;

import java.util.*;
import java.util.function.*;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.transport.Transport;

/**
 * Transports for one route query only, by bank layer and origin tile, taken beside the account's own: sailing to a
 * target at sea, or leaving the boat the route starts aboard. A route that starts aboard ({@link #startsAboard}) leaves
 * its start only by these. Each is offered at the least it could cost and worked out only if the search gets that far
 * ({@link #offer}); one known already ({@link #add}) is taken as soon as the search reaches its origin.
 */
public final class QueryTransports
{
	public static final QueryTransports NONE = new QueryTransports(false);
	private static final Offer[] NO_OFFERS = new Offer[0];

	private final boolean startsAboard;
	@SuppressWarnings("unchecked")
	private final PrimitiveIntHashMap<List<Offer>>[] offers = new PrimitiveIntHashMap[] {
		new PrimitiveIntHashMap<>(8), new PrimitiveIntHashMap<>(8)};
	// Every offer once, whatever its layers
	private final List<Offer> all = new ArrayList<>();

	/**
	 * A transport whose cost is only known once it is worked out: {@link #least} has its origin and destination, and
	 * costs the least it could. Working it out is given the most it may cost to matter, and gives the quickest such
	 * transport, or null if there is none within that. Each answer is remembered, whichever layer asks: once found, the
	 * transport is known ({@link #known}); once none is found within some cost, none is within less.
	 */
	public static final class Offer
	{
		final Transport least;
		private final IntFunction<Transport> workOut;
		private Transport found;
		private int noneWithin = -1;

		Offer(Transport least, IntFunction<Transport> workOut, Transport found)
		{
			this.least = least;
			this.workOut = workOut;
			this.found = found;
		}

		/** The transport, once known; otherwise null. */
		Transport known()
		{
			return found;
		}

		/** The quickest transport, if it costs at most {@code most}; otherwise perhaps null. */
		Transport workOut(int most)
		{
			if (found != null) return found;
			if (most <= noneWithin) return null;
			found = workOut.apply(most);
			if (found == null) noneWithin = most;
			return found;
		}
	}

	public QueryTransports(boolean startsAboard)
	{
		this.startsAboard = startsAboard;
	}

	/**
	 * Offers a transport in bank layers {@code layers} at {@code least}'s cost, the least it could cost: the search works
	 * it out ({@code workOut}) only once no route it has yet could beat that, so the transports it never needs are never
	 * worked out, and none cheaper is missed. It is worked out once for every layer.
	 */
	public QueryTransports offer(Collection<BankVisitState> layers, Transport least, IntFunction<Transport> workOut)
	{
		return offer(layers, new Offer(least, workOut, null));
	}

	/** Offers {@code transport}, known already, in bank layers {@code layers}. */
	public QueryTransports add(Collection<BankVisitState> layers, Transport transport)
	{
		return offer(layers, new Offer(transport, null, transport));
	}

	private QueryTransports offer(Collection<BankVisitState> layers, Offer offer)
	{
		all.add(offer);
		for (BankVisitState banked : layers) at(banked, offer.least.getOrigin()).add(offer);
		return this;
	}

	/**
	 * For the search's estimate, the least the rest of a route costs from each origin of an offer onto a
	 * {@code destination}: one the walking estimate can't see, such as a target at sea, is approached through them.
	 */
	public Map<Integer, Integer> leastOnto(IntPredicate destination)
	{
		Map<Integer, Integer> least = new LinkedHashMap<>();
		for (Offer offer : all)
			if (destination.test(offer.least.getDestination()))
				least.merge(offer.least.getOrigin(), offer.least.getDuration(), Math::min);
		return least;
	}

	public boolean startsAboard()
	{
		return startsAboard;
	}

	/** The transports offered from {@code origin}. */
	Offer[] offersAt(int origin, BankVisitState banked)
	{
		List<Offer> here = offers[layer(banked)].get(origin);
		return here == null ? NO_OFFERS : here.toArray(NO_OFFERS);
	}

	private List<Offer> at(BankVisitState banked, int origin)
	{
		PrimitiveIntHashMap<List<Offer>> layer = offers[layer(banked)];
		List<Offer> here = layer.get(origin);
		if (here == null)
		{
			here = new ArrayList<>();
			layer.put(origin, here);
		}
		return here;
	}

	private static int layer(BankVisitState banked)
	{
		return banked == BankVisitState.BANKED ? 1 : 0;
	}
}
