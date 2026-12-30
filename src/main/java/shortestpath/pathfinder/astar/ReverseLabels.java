package shortestpath.pathfinder.astar;

import java.util.Arrays;
import shortestpath.pathfinder.BankVisitState;
import lombok.*;
import lombok.experimental.Accessors;

/** Reverse labels in the relaxed graph, computed on the sparse walking network. */
@AllArgsConstructor
public final class ReverseLabels
{
	@Getter @Accessors(fluent = true) private final TargetOverlay overlay;
	/** By state: twice the label, the state its generator starts at, and twice what the generator starts from. */
	final int[] doubled, generatorOrigins, generatorWeights;

	/** Sparse CSR reverse Dijkstra, including internal Steiner states. */
	static ReverseLabels computeSparse(TargetOverlay overlay)
	{
		SiteGraph graph = overlay.graph();
		RoutingStatic stat = overlay.routingStatic();
		int routingNodes = overlay.queryNodeCount();
		int originalCount = stat.siteCount(), shift = routingNodes - originalCount;
		ReverseEdges explicit = graph.reverse, sparse = stat.sparse;
		int stateCount = (sparse.offsets.length - 1 + shift) * 2;
		ReverseLabels all = new ReverseLabels(overlay, new int[stateCount], new int[stateCount], new int[stateCount]);
		Arrays.fill(all.doubled, CostArithmetic.INF);
		AStarMinHeap queue = new AStarMinHeap(Math.max(16, stateCount));
		for (int target = 0; target < overlay.targetCount(); target++)
		{
			for (BankVisitState banked : BankVisitState.values())
			{
				if (!overlay.isTerminal(target, banked)) continue;
				int seed = overlay.targetState(target, banked), cost = CostArithmetic.twice(overlay.seedCost(target));
				all.improve(queue, seed, cost, seed, cost);
			}
		}
		while (queue.poll())
		{
			int state = queue.state();
			if (queue.cost() != all.doubled[state]) continue;
			int vertex = state / 2, layer = state & 1;
			if (vertex < graph.nodeCount())
			{
				// What a bank teleports to stands for the hub that casts it; every other edge starts a generator
				for (int edge = explicit.offsets[state]; edge < explicit.offsets[state + 1]; edge++)
					all.relax(queue, state, explicit.from[edge], CostArithmetic.twice(explicit.costs[edge]),
						explicit.from[edge] / 2 < originalCount);
			}
			if (vertex < originalCount || vertex >= routingNodes)
			{
				int sparseVertex = vertex < originalCount ? vertex : vertex - shift;
				for (int edge = sparse.offsets[sparseVertex]; edge < sparse.offsets[sparseVertex + 1]; edge++)
				{
					int next = sparse.from[edge];
					if (next >= originalCount) next += shift;
					all.relax(queue, state, next * 2 + layer, sparse.costs[edge], false);
				}
			}
			// Synthetic targets only emit reverse attachments; PreparedHeuristic also estimates
			// non-terminal layers from their component's finite site labels.
			int target = vertex < routingNodes ? overlay.syntheticTarget(vertex) : -1;
			for (int i = 0; target >= 0 && i < overlay.attachmentCount(target); i++)
				all.relax(queue, state, overlay.attachmentSite(target, i) * 2 + layer,
					CostArithmetic.twice(overlay.attachmentCost(target, i)), false);
		}
		int states = routingNodes * 2;
		return new ReverseLabels(overlay, Arrays.copyOf(all.doubled, states),
			Arrays.copyOf(all.generatorOrigins, states), Arrays.copyOf(all.generatorWeights, states));
	}

	public int label(int node, BankVisitState banked)
	{
		return CostArithmetic.halve(doubled[SiteGraph.stateId(node, banked)]);
	}

	private void relax(AStarMinHeap queue, int from, int next, int edgeCost, boolean startsGenerator)
	{
		int candidate = CostArithmetic.add(doubled[from], edgeCost);
		improve(queue, next, candidate, startsGenerator ? next : generatorOrigins[from],
			startsGenerator ? candidate : generatorWeights[from]);
	}

	private void improve(AStarMinHeap queue, int state, int cost, int origin, int weight)
	{
		if (cost >= doubled[state]) return;
		doubled[state] = cost;
		generatorOrigins[state] = origin;
		generatorWeights[state] = weight;
		queue.push(cost, cost, state);
	}
}
