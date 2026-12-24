package shortestpath.pathfinder.astar;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import shortestpath.pathfinder.CollisionMap;

/** Shorthands for tests that need less than a whole query: targets without seed costs, searches without restrictions. */
public final class AStarTesting
{
	public static final Runnable NO_PROGRESS = () -> {};

	private AStarTesting()
	{
	}

	public static TargetOverlay overlay(SiteGraph graph, CollisionMap collision, int... targets)
	{
		return overlay(graph, collision, targets, either(targets));
	}

	public static TargetOverlay overlay(SiteGraph graph, CollisionMap collision, int[] targets, int[] layers)
	{
		return new TargetOverlay(graph, collision, new TargetOverlay.Key(targets, layers, new int[targets.length]));
	}

	public static PreparedTarget prepare(SiteGraph graph, CollisionMap collision, int... targets)
	{
		return prepare(graph, collision, targets, either(targets));
	}

	public static PreparedTarget prepare(SiteGraph graph, CollisionMap collision, int[] targets, int[] layers)
	{
		return new PreparedTarget(graph, collision, new TargetOverlay.Key(targets, layers, new int[targets.length]));
	}

	public static AStarRoutingSession.Lookup<PreparedTarget> target(AStarRoutingSession session, SiteGraph graph,
		CollisionMap collision, int... targets)
	{
		return target(session, graph, collision, targets, either(targets));
	}

	public static AStarRoutingSession.Lookup<PreparedTarget> target(AStarRoutingSession session, SiteGraph graph,
		CollisionMap collision, int[] targets, int[] layers)
	{
		return session.target(graph, collision, targets, layers, new int[targets.length]);
	}

	public static AStarForwardSearch.Result search(PreparedTarget target, int start, BooleanSupplier cancelled,
		double heuristicWeight)
	{
		return search(target.overlay(), target.heuristic(), start, cancelled, true, heuristicWeight,
			SearchRestrictions.none(), NO_PROGRESS);
	}

	public static AStarForwardSearch.Result search(TargetOverlay target, PreparedHeuristic heuristic, int start)
	{
		return AStarForwardSearch.search(target, heuristic, start, () -> false, true, 1, SearchRestrictions.none(),
			NO_PROGRESS, (tile, banked) -> target.isTarget(tile), StartOverlay.none(target.routingStatic()),
			QueryTransports.NONE);
	}

	/** Every target finishes the search in the layers it is prepared for. */
	public static AStarForwardSearch.Result search(TargetOverlay target, PreparedHeuristic heuristic, int start,
		BooleanSupplier cancelled, boolean optimized, double heuristicWeight, SearchRestrictions restrictions,
		Runnable progressed)
	{
		return AStarForwardSearch.search(target, heuristic, start, cancelled, optimized, heuristicWeight, restrictions,
			progressed, (tile, banked) -> target.isTerminal(target.targetIndex(tile), banked),
			StartOverlay.none(target.routingStatic()), QueryTransports.NONE);
	}

	private static int[] either(int[] targets)
	{
		int[] layers = new int[targets.length];
		Arrays.fill(layers, 3);
		return layers;
	}
}
