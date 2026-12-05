package shortestpath.pathfinder;

import java.util.*;

/**
 * The plugin-facing handle for an active route search.
 */
public interface ActiveSearch extends Runnable
{
	void cancel();

	int getStart();

	/** Where the route may end, with the items each target needs on arrival. */
	Targets getTargets();

	List<PathStep> getPath();

	boolean isDone();

	/**
	 * The engine's display name for the debug overlay — the render side reads
	 * it instead of casting to a concrete backend.
	 */
	String backendName();

	/**
	 * Whether this search sails a boat's headings rather than walking (see
	 * {@code Pathfinder#isSailing}); the render side reads it for the sailing
	 * draw and reached verdict instead of casting to {@code Pathfinder}.
	 */
	boolean isSailing();

	/**
	 * Whether {@link #getPath()} is still the previous route shown while the
	 * new route computes ({@link AStarPathfinder#showUntilDone}); backends
	 * without a provisional-path mode report false.
	 */
	default boolean isShowingProvisionalPath()
	{
		return false;
	}

	/**
	 * The path indices the user clicked to build this route, when the backend
	 * records them; empty for backends that do not.
	 */
	default List<Integer> getClickPoints()
	{
		return List.of();
	}

	/**
	 * Backend-specific diagnostic lines for the debug overlay, as ordered
	 * label to display text; empty for backends with nothing to report.
	 */
	default Map<String, String> debugStats()
	{
		return Map.of();
	}

	/** The routes through transports the player asked about, besides the search's own. */
	default List<AlternativeRoute> getAlternatives()
	{
		return List.of();
	}

	/** Whether {@link #getAlternatives()} is final for this search. */
	default boolean isAlternativesLoaded()
	{
		return false;
	}

	/** Which route {@link #getPath()} shows: 0 the search's own, then the alternatives in order. */
	default int getSelectedRoute()
	{
		return 0;
	}

	/** The steps of route {@code route}, numbered as in {@link #getSelectedRoute()}. */
	default List<PathStep> getRoutePath(int route)
	{
		return getPath();
	}

	/** Shows route {@code route}, numbered as in {@link #getSelectedRoute()}; ignored when out of range. */
	default void selectRoute(int route)
	{
	}

	/**
	 * The fastest route taking one of {@code vias} for this completed search, searched on the
	 * calling thread and shown when found; backends without it find none.
	 */
	default ViaRoute findVia(Collection<shortestpath.transport.Transport> vias)
	{
		return new ViaRoute(shortestpath.pathfinder.astar.ViaRoutes.Outcome.NO_ROUTE_FROM_IT, null, -1);
	}

	/** As {@link #findVia} without showing the route; {@code stop} abandons the search. */
	default ViaRoute previewVia(Collection<shortestpath.transport.Transport> vias,
		java.util.function.BooleanSupplier stop)
	{
		return findVia(vias);
	}

	/** Shows a route {@link #previewVia} found, numbered as {@link #getSelectedRoute()} in the result. */
	default ViaRoute showVia(ViaRoute preview)
	{
		return preview;
	}

	PathfinderResult getResult();

	PathfinderStats getStats();
}
