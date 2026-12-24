package shortestpath.pathfinder.astar;

import java.util.function.BooleanSupplier;
import shortestpath.pathfinder.CollisionMap;
import lombok.*;
import lombok.experimental.Accessors;

/**
 * Target-lifetime preparation: the target overlay, its reverse labels and the heuristic built
 * from them. None of it depends on the start, so one prepared target serves any number of
 * forward searches for the same account snapshot. With several target tiles, a search ends at
 * whichever target is cheapest to reach.
 */
@Getter
@Accessors(fluent = true)
public final class PreparedTarget
{
	private final TargetOverlay overlay;
	private final PreparedHeuristic heuristic;
	/** Time the reverse relaxed search, and the heuristic's tables, took when this target was prepared. */
	private final long reverseSearchNanos, heuristicPrepareNanos;

	PreparedTarget(SiteGraph graph, CollisionMap collision, TargetOverlay.Key key)
	{
		overlay = new TargetOverlay(graph, collision, key);
		long started = System.nanoTime();
		ReverseLabels reverse = ReverseLabels.computeSparse(overlay);
		long labelled = System.nanoTime();
		heuristic = PreparedHeuristic.prepare(overlay, reverse);
		reverseSearchNanos = labelled - started;
		heuristicPrepareNanos = System.nanoTime() - labelled;
	}

	/**
	 * {@code restrictions} gates individual steps; they only remove edges, so the prepared
	 * heuristic stays admissible and this target may be reused. {@code progressed} runs each time
	 * the closest-reached-tile record improves. The search finishes only at target states
	 * {@code goal} accepts (see {@link GoalTest}), and also walks the land {@code startOverlay}
	 * adds around the start and takes this query's own transports, {@code extra}.
	 */
	public AStarForwardSearch.Result search(int start, BooleanSupplier cancelled, double heuristicWeight,
		SearchRestrictions restrictions, Runnable progressed, GoalTest goal, StartOverlay startOverlay,
		QueryTransports extra)
	{
		return AStarForwardSearch.search(overlay, heuristic, start, cancelled, true, heuristicWeight,
			restrictions, progressed, goal, startOverlay, extra);
	}
}
