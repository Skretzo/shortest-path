package shortestpath.pathfinder.astar;

import java.util.function.ToIntFunction;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.transport.Transport;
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
		this(new TargetOverlay(graph, collision, key));
	}

	private PreparedTarget(TargetOverlay overlay)
	{
		this.overlay = overlay;
		long started = System.nanoTime();
		ReverseLabels reverse = ReverseLabels.computeSparse(overlay);
		long labelled = System.nanoTime();
		heuristic = PreparedHeuristic.prepare(overlay, reverse);
		reverseSearchNanos = labelled - started;
		heuristicPrepareNanos = System.nanoTime() - labelled;
	}

	/** This target for an account whose every transport costs {@code extraCost} more: see {@link AlternativeRoutes}. */
	PreparedTarget withExtraCosts(ToIntFunction<Transport> extraCost)
	{
		return new PreparedTarget(overlay.withAccount(overlay.account().withExtraCosts(extraCost)));
	}
}
