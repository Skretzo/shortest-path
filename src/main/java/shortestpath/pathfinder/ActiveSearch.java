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

	/**
	 * For a finished search that found its target unreachable, what the player could unlock to
	 * reach it, cheapest first, once {@link #findUnlockSuggestions()} has found them: a new list,
	 * after {@link #isDone()}. Empty until then, once cancelled, and for backends that do not look.
	 */
	default List<UnlockSuggestions.Suggestion> getUnlockSuggestions()
	{
		return List.of();
	}

	/**
	 * Run after {@link #run()} on the same thread: finds {@link #getUnlockSuggestions()} when the
	 * search found its target unreachable, taking up to a game tick. Does nothing by default.
	 */
	default void findUnlockSuggestions()
	{
	}

	PathfinderResult getResult();

	PathfinderStats getStats();
}
