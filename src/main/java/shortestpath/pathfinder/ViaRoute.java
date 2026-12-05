package shortestpath.pathfinder;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** The answer to "what if the route took this transport?": the route, or why there is none. */
@AllArgsConstructor
@Getter
public final class ViaRoute
{
	/**
	 * What happened. When several transports are tried, the failure that got furthest is kept,
	 * so the values are ordered from "failed earliest" to "failed latest".
	 */
	public enum Outcome
	{
		FOUND,
		/** The account can't take it in either bank layer. */
		UNUSABLE,
		/** No route reaches where it is taken (or, for a teleport, a bank to fetch its items). */
		NO_ROUTE_TO_IT,
		/** No route from where it lands reaches the target. */
		NO_ROUTE_FROM_IT,
		CANCELLED
	}

	private final Outcome outcome;
	/** The route through the transport, shown as one of the search's routes; null unless found. */
	private final AlternativeRoute route;
	/** Its number among the search's routes, as {@link ActiveSearch#getSelectedRoute()}; -1 unless found. */
	private final int routeNumber;

	/** No route, and why. */
	public static ViaRoute failed(Outcome outcome)
	{
		return new ViaRoute(outcome, null, -1);
	}
}
