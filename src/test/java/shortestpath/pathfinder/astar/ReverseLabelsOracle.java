package shortestpath.pathfinder.astar;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.BankVisitState;

/**
 * Reverse labels for tests: the transparent component-clique reference the sparse production labels
 * are checked against.
 */
public final class ReverseLabelsOracle
{
	private ReverseLabelsOracle()
	{
	}

	/** The labels production computes; every static, hand-built or derived, carries a sparse network. */
	public static ReverseLabels compute(TargetOverlay overlay)
	{
		return ReverseLabels.computeSparse(overlay);
	}

	/**
	 * Transparent component-clique correctness oracle: every pair of a component's sites walks at
	 * Chebyshev distance, or at the full {@link ExactWalks#pairDistances} table's distance in a
	 * component the network joins by exact walks.
	 */
	public static ReverseLabels computeClique(TargetOverlay overlay)
	{
		return computeClique(overlay, false);
	}

	/** @param exactWalks whether the static data's small components are joined by exact walks, as derived data's are */
	static ReverseLabels computeClique(TargetOverlay overlay, boolean exactWalks)
	{
		SiteGraph graph = overlay.graph();
		RoutingStatic stat = overlay.routingStatic();
		int spatialCount = graph.routingStatic().siteCount();
		int[] labels = new int[overlay.queryNodeCount() * 2];
		Arrays.fill(labels, CostArithmetic.INF);
		AStarMinHeap queue = new AStarMinHeap(Math.max(16, labels.length));
		Map<Integer, int[][]> pairTables = new HashMap<>();
		for (int target = 0; target < overlay.targetCount(); target++)
		{
			for (BankVisitState banked : BankVisitState.values())
			{
				if (!overlay.isTerminal(target, banked) || overlay.seedCost(target) == CostArithmetic.INF) continue;
				int seed = overlay.targetState(target, banked), cost = overlay.seedCost(target);
				labels[seed] = cost;
				queue.push(cost, cost, seed);
			}
		}
		while (queue.poll())
		{
			int state = queue.state(), cost = queue.cost();
			if (cost != labels[state]) continue;
			int node = state / 2;
			BankVisitState banked = (state & 1) != 0 ? BankVisitState.BANKED : BankVisitState.CARRIED;
			if (node < graph.nodeCount())
			{
				for (int edge = graph.reverse.offsets[state]; edge < graph.reverse.offsets[state + 1]; edge++)
				{
					relax(labels, queue, graph.reverse.from[edge], CostArithmetic.add(cost, graph.reverse.costs[edge]));
				}
			}
			if (node < spatialCount)
			{
				for (int component : stat.siteComponents(node))
				{
					int[] sites = stat.componentSites(component);
					boolean exact = exactWalks && sites.length >= 2 && sites.length <= ExactWalks.MAX_SITES;
					int[][] pairs = exact ? pairTables.computeIfAbsent(component,
						c -> new ExactWalks(stat).pairDistances(c)) : null;
					int self = exact ? Arrays.binarySearch(sites, node) : -1;
					for (int i = 0; i < sites.length; i++)
					{
						int other = sites[i];
						// Relaxing `other` from this site is the walk other -> node.
						int walk = exact ? pairs[i][self] : distance(stat.siteTile(node), stat.siteTile(other));
						if (other != node)
							relax(labels, queue, SiteGraph.stateId(other, banked), CostArithmetic.add(cost, walk));
					}
				}
				// Synthetic targets only emit reverse attachments; non-terminal tile estimates
				// also consult the component's finite site labels in PreparedHeuristic.
			}
			else
			{
				int target = overlay.syntheticTarget(node);
				for (int i = 0; target >= 0 && i < overlay.attachmentCount(target); i++)
				{
					relax(labels, queue, SiteGraph.stateId(overlay.attachmentSite(target, i), banked),
						CostArithmetic.add(cost, overlay.attachmentCost(target, i)));
				}
			}
		}
		return new ReverseLabels(overlay, Arrays.stream(labels).map(CostArithmetic::twice).toArray(), null, null);
	}

	/** Every state's label. */
	public static int[] labels(ReverseLabels reverse)
	{
		return Arrays.stream(reverse.doubled).map(CostArithmetic::halve).toArray();
	}

	/** The estimate at a tile from the components it attaches to. */
	public static int estimate(PreparedHeuristic heuristic, int packed, BankVisitState banked)
	{
		TargetOverlay overlay = heuristic.overlay();
		return heuristic.estimate(packed, banked, overlay.routingStatic().attachments(packed, overlay.collision()));
	}

	/** The estimate from every labelled site and target of the components, rather than from their generators. */
	static int estimateRaw(PreparedHeuristic heuristic, int packed, BankVisitState banked, int[] components)
	{
		TargetOverlay overlay = heuristic.overlay();
		int best = CostArithmetic.INF;
		for (int node = 0; node < overlay.queryNodeCount(); node++)
		{
			if (node >= overlay.graph().routingStatic().siteCount() && overlay.syntheticTarget(node) < 0) continue;
			int label = heuristic.reverse.label(node, banked), tile = overlay.nodeTile(node);
			boolean shared = tile == packed;
			for (int component : components) shared |= IntArrays.contains(overlay.nodeComponents(node), component);
			if (shared) best = Math.min(best, CostArithmetic.add(label, distance(packed, tile)));
		}
		return best;
	}

	/** How many states the estimates of every component start at. */
	static int generatorCount(PreparedHeuristic heuristic)
	{
		return Arrays.stream(heuristic.generators).filter(java.util.Objects::nonNull).mapToInt(g -> g.length / 3).sum();
	}

	private static void relax(int[] labels, AStarMinHeap queue, int state, int candidate)
	{
		if (candidate == CostArithmetic.INF || candidate >= labels[state])
			return;
		labels[state] = candidate;
		queue.push(candidate, candidate, state);
	}

	private static int distance(int left, int right)
	{
		return WorldPointUtil.distanceBetween(left, right);
	}
}
