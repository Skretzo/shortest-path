package shortestpath.pathfinder;

import java.util.*;
import shortestpath.WorldPointUtil;

/**
 * The plugin-facing handle for an active route search.
 */
public interface ActiveSearch extends Runnable
{
	void cancel();

	int getStart();

	/** Where the route may end, with the items each target needs on arrival. */
	Targets getTargets();

	/** How the targets resolved into the tiles the search finishes on. */
	TargetGoals getTargetGoals();

	/** The targets' item checks on top of {@link #getTargetGoals()}, or null for a search that makes none. */
	default GoalStates getGoalStates()
	{
		return null;
	}

	List<PathStep> getPath();

	boolean isDone();

	/**
	 * The engine's display name for the debug overlay — the render side reads
	 * it instead of casting to a concrete backend.
	 */
	String backendName();

	/**
	 * The requested target at sea a boat on {@code boatTile} has arrived at,
	 * within its hull's reach of it, or {@link WorldPointUtil#UNDEFINED} if
	 * none, or if the route does not end at sea.
	 */
	default int sailingArrivedTarget(int boatTile)
	{
		return WorldPointUtil.UNDEFINED;
	}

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

	/**
	 * Looks for other ways to make the trip, on the calling thread, once this search is done. The route shown does not
	 * change; {@link #getRoutes()} lists what was found.
	 */
	default void findAlternatives()
	{
	}

	/** Every route to choose from, cheapest first; empty until {@link #findAlternatives()} has found another. */
	default List<Route> getRoutes()
	{
		return List.of();
	}

	/** Makes {@code route}, one of {@link #getRoutes()}, the one {@link #getPath()} and {@link #getResult()} give. */
	default void show(Route route)
	{
	}

	PathfinderResult getResult();

}
