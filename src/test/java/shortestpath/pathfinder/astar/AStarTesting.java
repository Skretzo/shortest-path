package shortestpath.pathfinder.astar;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import shortestpath.pathfinder.CollisionMap;

/** Shorthands for tests that need less than a whole query: targets without seed costs, searches without restrictions. */
public final class AStarTesting
{
	public static final Runnable NO_PROGRESS = () ->
	{
	};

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

	public static AStarForwardSearch.Result search(PreparedTarget target, int start, BooleanSupplier cancelled,
		double heuristicWeight, SearchRestrictions restrictions, Runnable progressed, GoalTest goal,
		StartOverlay startOverlay, QueryTransports extra)
	{
		return new AStarForwardSearch(target.heuristic(), start, true, heuristicWeight, restrictions, startOverlay, extra)
			.run(cancelled, progressed, goal);
	}

	public static AStarForwardSearch.Result search(TargetOverlay target, PreparedHeuristic heuristic, int start)
	{
		return search(target, heuristic, start, () -> false, true, 1, SearchRestrictions.none(), NO_PROGRESS,
			(tile, banked) -> true);
	}

	/** Every target finishes the search in the layers it is prepared for. */
	public static AStarForwardSearch.Result search(TargetOverlay target, PreparedHeuristic heuristic, int start,
		BooleanSupplier cancelled, boolean optimized, double heuristicWeight, SearchRestrictions restrictions,
		Runnable progressed)
	{
		return search(target, heuristic, start, cancelled, optimized, heuristicWeight, restrictions, progressed,
			(tile, banked) -> target.isTerminal(target.targetIndex(tile), banked));
	}

	public static AStarForwardSearch.Result search(TargetOverlay target, PreparedHeuristic heuristic, int start,
		BooleanSupplier cancelled, boolean optimized, double heuristicWeight, SearchRestrictions restrictions,
		Runnable progressed, GoalTest goal)
	{
		return new AStarForwardSearch(heuristic, start, optimized, heuristicWeight, restrictions,
			StartOverlay.none(target.routingStatic()), QueryTransports.NONE).run(cancelled, progressed, goal);
	}

	/** The bank tiles of the static data. */
	public static int[] banks(RoutingStatic stat)
	{
		return stat.bankTiles;
	}

	/** The tiles the overlay adds. */
	public static int[] pocket(StartOverlay overlay)
	{
		return overlay.tiles();
	}

	/** The node banked globals are cast from. */
	public static int hub(SiteGraph graph)
	{
		return graph.routingStatic().siteCount();
	}

	/** Every edge of the graph as (from state, to state, cost). */
	public static java.util.List<int[]> edges(SiteGraph graph)
	{
		java.util.List<int[]> result = new java.util.ArrayList<>();
		for (int to = 0; to < graph.nodeCount() * 2; to++)
			for (int edge = graph.reverse.offsets[to]; edge < graph.reverse.offsets[to + 1]; edge++)
				result.add(new int[] {graph.reverse.from[edge], to, graph.reverse.costs[edge]});
		return result;
	}

	private static int[] either(int[] targets)
	{
		int[] layers = new int[targets.length];
		Arrays.fill(layers, 3);
		return layers;
	}
}
