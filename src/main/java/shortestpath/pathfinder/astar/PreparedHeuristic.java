package shortestpath.pathfinder.astar;

import shortestpath.*;
import shortestpath.pathfinder.*;
import lombok.*;
import lombok.experimental.Accessors;

/** Query-lifetime provenance-reduced exact seed scans. */
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class PreparedHeuristic
{
	@Getter @Accessors(fluent = true) private final TargetOverlay overlay;
	final ReverseLabels reverse;
	/** By component and layer: the tiles its estimates start at, and what is left from each; null where there are none. */
	final int[][] tiles;
	private final int[][] labels;

	public static PreparedHeuristic prepare(TargetOverlay overlay, ReverseLabels reverse)
	{
		int bucketCount = overlay.routingStatic().routingComponentCount() * 2;
		PrimitiveIntList[] reduced = new PrimitiveIntList[bucketCount];
		for (int node = 0; node < overlay.queryNodeCount(); node++)
		{
			// The banked global hub is no place
			if (node == overlay.routingStatic().siteCount() && overlay.syntheticTarget(node) < 0) continue;
			for (BankVisitState banked : BankVisitState.values()) addNode(reduced, reverse, overlay, node, banked);
		}
		int[][] tiles = new int[bucketCount][], labels = new int[bucketCount][];
		for (int bucket = 0; bucket < bucketCount; bucket++)
		{
			if (reduced[bucket] == null) continue;
			tiles[bucket] = reduced[bucket].column(3, 1);
			labels[bucket] = reduced[bucket].column(3, 2);
		}
		return new PreparedHeuristic(overlay, reverse, tiles, labels);
	}

	public int estimate(int packed, BankVisitState banked, int[] components)
	{
		int best = estimateAt(packed, banked);
		for (int component : components) best = Math.min(best, estimateComponent(packed, banked, component));
		return best;
	}

	public int estimateBaseNode(int packed, BankVisitState banked, int component)
	{
		return Math.min(estimateAt(packed, banked), estimateComponent(packed, banked, component));
	}

	/** What the target or site at the tile itself is labelled, if it is one. */
	private int estimateAt(int packed, BankVisitState banked)
	{
		int target = overlay.targetIndex(packed), site = overlay.routingStatic().siteIndex(packed);
		return Math.min(target < 0 ? CostArithmetic.INF : reverse.label(overlay.targetNode(target), banked),
			site < 0 ? CostArithmetic.INF : reverse.label(site, banked));
	}

	private int estimateComponent(int packed, BankVisitState banked, int component)
	{
		int key = SiteGraph.stateId(component, banked), best = CostArithmetic.INF;
		int[] from = tiles[key], left = labels[key];
		for (int i = 0; from != null && i < from.length; i++)
			best = Math.min(best, CostArithmetic.add(left[i], WorldPointUtil.distanceBetween(packed, from[i])));
		return best;
	}

	private static void addNode(PrimitiveIntList[] reduced, ReverseLabels reverse, TargetOverlay overlay, int node,
		BankVisitState banked)
	{
		int state = SiteGraph.stateId(node, banked);
		if (reverse.doubled[state] == CostArithmetic.INF) return;
		int origin = reverse.generatorOrigins[state], originTile = overlay.nodeTile(origin / 2);
		// The generator stands for this node too if it is as far from it as a straight walk in the same layer
		boolean straight = (origin & 1) == (state & 1) && reverse.doubled[state] == CostArithmetic.add(
			reverse.generatorWeights[state], CostArithmetic.twice(WorldPointUtil.distanceBetween(originTile, overlay.nodeTile(node))));
		for (int component : overlay.nodeComponents(node))
		{
			int generator = straight && IntArrays.contains(overlay.nodeComponents(origin / 2), component) ? origin : state;
			int key = SiteGraph.stateId(component, banked);
			if (reduced[key] == null) reduced[key] = new PrimitiveIntList();
			PrimitiveIntList triples = reduced[key];
			boolean known = false;
			for (int i = 0; i < triples.size() && !known; i += 3)
				known = triples.get(i) == generator;
			if (!known)
			{
				triples.add(generator);
				triples.add(overlay.nodeTile(generator / 2));
				triples.add(reverse.label(generator / 2, banked));
			}
		}
	}
}
