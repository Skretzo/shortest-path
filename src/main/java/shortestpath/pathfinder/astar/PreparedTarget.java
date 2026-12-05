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
@AllArgsConstructor
public final class PreparedTarget
{
	@Getter @Accessors(fluent = true) private final TargetOverlay overlay;
	@Getter @Accessors(fluent = true) private final PreparedHeuristic heuristic;
	@Getter @Accessors(fluent = true) private final long reverseSearchNanos;
	@Getter @Accessors(fluent = true) private final long heuristicPrepareNanos;



	public static PreparedTarget prepare(SiteGraph graph, CollisionMap collision, int packed)
	{
		return prepare(graph, collision, new int[] {packed});
	}

	public static PreparedTarget prepare(SiteGraph graph, CollisionMap collision, int[] packedTargets)
	{
		return prepare(new TargetOverlay(graph, collision, packedTargets));
	}

	public static PreparedTarget prepare(SiteGraph graph, CollisionMap collision, int[] packedTargets, int[] terminalLayers)
	{
		return prepare(new TargetOverlay(graph, collision, packedTargets, terminalLayers));
	}

	static PreparedTarget prepare(SiteGraph graph, CollisionMap collision, long[] targets)
	{
		return prepare(new TargetOverlay(graph, collision, targets));
	}

	static PreparedTarget prepare(SiteGraph graph, CollisionMap collision, long[] targets, int[] seeds)
	{
		return prepare(TargetOverlay.withCanonicalSeeds(graph, collision, targets, seeds));
	}

	/**
	 * Towards targets some of which are where a route goes on from rather than ends: {@code seedCosts[i]} more from
	 * {@code packedTargets[i]}, 0 for a destination (see {@link TargetOverlay#withSeedCosts}).
	 */
	public static PreparedTarget prepare(SiteGraph graph, CollisionMap collision, int[] packedTargets,
		int[] terminalLayers, int[] seedCosts)
	{
		return prepare(TargetOverlay.withSeedCosts(graph, collision, packedTargets, terminalLayers, seedCosts));
	}

	private static PreparedTarget prepare(TargetOverlay overlay)
	{
		long phaseStarted = System.nanoTime();
		ReverseLabels reverse = ReverseLabels.computeSparse(overlay);
		long reverseSearchNanos = System.nanoTime() - phaseStarted;
		phaseStarted = System.nanoTime();
		PreparedHeuristic heuristic = PreparedHeuristic.prepare(overlay, reverse);
		long heuristicPrepareNanos = System.nanoTime() - phaseStarted;
		return new PreparedTarget(overlay, heuristic, reverseSearchNanos, heuristicPrepareNanos);
	}

	public AStarForwardSearch.Result search(int start, BooleanSupplier cancelled, double heuristicWeight)
	{
		return search(start, cancelled, heuristicWeight, SearchRestrictions.none(), AStarForwardSearch.NO_PROGRESS,
			overlay::accepts, StartOverlay.none(overlay.routingStatic()));
	}

	/**
	 * {@code restrictions} gates individual steps; they only remove edges, so the prepared
	 * heuristic stays admissible and this target may be reused. {@code progressed} runs each time
	 * the closest-reached-tile record improves. The search finishes only at target states
	 * {@code goal} accepts (see {@link GoalTest}), and also walks the land {@code startOverlay}
	 * adds around the start.
	 */
	public AStarForwardSearch.Result search(int start, BooleanSupplier cancelled, double heuristicWeight,
		SearchRestrictions restrictions, Runnable progressed, GoalTest goal, StartOverlay startOverlay)
	{
		return AStarForwardSearch.search(overlay, heuristic, start, cancelled, true, heuristicWeight,
			restrictions, progressed, goal, startOverlay);
	}

	/** As above, also taking this query's own transports, {@code extra}. */
	public AStarForwardSearch.Result search(int start, BooleanSupplier cancelled, double heuristicWeight,
		SearchRestrictions restrictions, Runnable progressed, GoalTest goal, StartOverlay startOverlay,
		QueryTransports extra)
	{
		return AStarForwardSearch.search(overlay, heuristic, start, cancelled, true, heuristicWeight,
			restrictions, progressed, goal, startOverlay, extra);
	}

	/** The target tiles, in unsigned order. */
	public int[] packedTargets()
	{
		return overlay.packedTargets();
	}
	/** Time the reverse relaxed search took when this target was prepared. */

	/** Time the heuristic seed/generator tables took when this target was prepared. */

}
