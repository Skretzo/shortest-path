package shortestpath.pathfinder.astar;

import java.util.*;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.transport.Transport;

/**
 * Transports for one route query only, by bank layer and origin tile, taken beside the account's own: sailing to a
 * target at sea, or leaving the boat the route starts aboard. A route that starts aboard ({@link #startsAboard}) leaves
 * its start only by these, and its teleports are cast once it is ashore.
 */
public final class QueryTransports
{
	public static final QueryTransports NONE = new QueryTransports(false);
	private static final Transport[] EMPTY = new Transport[0];

	private final boolean startsAboard;
	@SuppressWarnings("unchecked")
	private final PrimitiveIntHashMap<List<Transport>>[] byLayer = new PrimitiveIntHashMap[] {
		new PrimitiveIntHashMap<>(8), new PrimitiveIntHashMap<>(8)};

	public QueryTransports(boolean startsAboard)
	{
		this.startsAboard = startsAboard;
	}

	/** Adds {@code transport}, costing its duration, in bank layer {@code banked}. */
	public QueryTransports add(BankVisitState banked, Transport transport)
	{
		PrimitiveIntHashMap<List<Transport>> layer = byLayer[layer(banked)];
		List<Transport> here = layer.get(transport.getOrigin());
		if (here == null)
		{
			here = new ArrayList<>();
			layer.put(transport.getOrigin(), here);
		}
		here.add(transport);
		return this;
	}

	public boolean startsAboard()
	{
		return startsAboard;
	}

	Transport[] at(int origin, BankVisitState banked)
	{
		List<Transport> here = byLayer[layer(banked)].get(origin);
		return here == null ? EMPTY : here.toArray(EMPTY);
	}

	private static int layer(BankVisitState banked)
	{
		return banked == BankVisitState.BANKED ? 1 : 0;
	}
}
