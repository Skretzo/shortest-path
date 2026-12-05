package shortestpath.pathfinder;

import lombok.AllArgsConstructor;
import lombok.Getter;
import shortestpath.pathfinder.astar.ViaRoutes;

/** The answer to "what if the route took this transport?": the route, or why there is none. */
@AllArgsConstructor
@Getter
public final class ViaRoute
{
	private final ViaRoutes.Outcome outcome;
	/** The route through the transport, shown as one of the search's routes; null unless found. */
	private final AlternativeRoute route;
	/** Its number among the search's routes, as {@link ActiveSearch#getSelectedRoute()}; -1 unless found. */
	private final int routeNumber;
}
