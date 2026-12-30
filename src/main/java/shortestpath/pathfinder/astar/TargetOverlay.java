package shortestpath.pathfinder.astar;

import java.util.*;
import shortestpath.pathfinder.*;
import lombok.*;
import lombok.experimental.Accessors;

/**
 * Query-local target sites and their point-attachment walking edges.
 *
 * <p>An overlay holds one or more target tiles; a search towards it ends at whichever target is
 * cheapest to reach. Targets that are static sites reuse their site node; every other target gets
 * its own synthetic node, numbered by target after the account graph's nodes.
 */
@Accessors(fluent = true)
public final class TargetOverlay
{
	/** The target tiles in unsigned order, each once, with the layers a route may end in and its seed cost. */
	@EqualsAndHashCode
	static final class Key
	{
		/** Layers use 1 for carried and 2 for banked. */
		final int[] tiles, layers;
		/** What reaching each target already costs: 0 for a destination, the rest of the route from it otherwise. */
		final int[] seedCosts;

		/** Duplicate tiles union their layers and keep the least of their seed costs. */
		Key(int[] tiles, int[] layers, int[] seedCosts)
		{
			this.tiles = IntArrays.sortedUnsigned(tiles);
			this.layers = new int[this.tiles.length];
			this.seedCosts = new int[this.tiles.length];
			Arrays.fill(this.seedCosts, CostArithmetic.INF);
			for (int i = 0; i < tiles.length; i++)
			{
				int target = IntArrays.binarySearch(this.tiles, tiles[i]);
				this.layers[target] |= layers[i];
				this.seedCosts[target] = Math.min(this.seedCosts[target], seedCosts[i]);
			}
		}
	}

	@Getter private final SiteGraph graph;
	@Getter(AccessLevel.PACKAGE) private final CollisionMap collision;
	private final Key key;
	private final int[] nodes;
	private final int[][] components;
	private final int[][] attachmentSites;
	private final int[][] attachmentCosts;

	/**
	 * An overlay whose targets may also be places a route goes on from at a known least cost: a heuristic towards one
	 * then bounds reaching it and carrying on.
	 */
	TargetOverlay(SiteGraph graph, CollisionMap collision, Key key)
	{
		this.graph = graph;
		this.collision = collision;
		this.key = key;
		RoutingStatic stat = routingStatic();
		int count = key.tiles.length;
		nodes = new int[count];
		components = new int[count][];
		attachmentSites = new int[count][];
		attachmentCosts = new int[count][];
		for (int target = 0; target < count; target++)
		{
			int tile = key.tiles[target], site = stat.siteIndex(tile);
			if (site >= 0)
			{
				nodes[target] = site;
				components[target] = stat.siteComponents(site);
				continue;
			}
			nodes[target] = graph.nodeCount() + target;
			components[target] = stat.attachments(tile, collision);
			BitSet sites = new BitSet();
			for (int component : components[target])
				for (int attached : stat.componentSites(component)) sites.set(attached);
			attachmentSites[target] = sites.stream().toArray();
			// Walking distances rather than Chebyshev ones keep a target deep in a winding area from looking close to
			// its entrances, which would otherwise make the reverse search flood everything within that slack.
			attachmentCosts[target] = TargetWalkDistances.bounds(stat, tile, components[target],
				sites.stream().map(stat::siteTile).toArray());
		}
	}

	/** The same targets for another account. */
	TargetOverlay withAccount(PreparedRoutingAccount other)
	{
		return new TargetOverlay(new SiteGraph(routingStatic(), other), collision, key);
	}

	public RoutingStatic routingStatic()
	{
		return graph.routingStatic();
	}

	public PreparedRoutingAccount account()
	{
		return graph.preparedAccount();
	}

	public int queryNodeCount()
	{
		return graph.nodeCount() + nodes.length;
	}

	public int targetCount()
	{
		return nodes.length;
	}
	public int packedTarget(int target)
	{
		return key.tiles[target];
	}
	/** Index of {@code tile} among the targets, or a negative value if it is not a target. */
	public int targetIndex(int tile)
	{
		return IntArrays.binarySearch(key.tiles, tile);
	}
	public boolean isTarget(int tile)
	{
		return targetIndex(tile) >= 0;
	}
	/** What reaching target {@code target} already costs towards the end of a route; 0 for a destination. */
	public int seedCost(int target)
	{
		return key.seedCosts[target];
	}

	/**
	 * Whether a route may end at target {@code target}, rather than the estimate only being pointed at it, as at a
	 * mooring a boat is boarded at for a target at sea: a destination leaves nothing to go, so its seed is 0.
	 */
	public boolean isDestination(int target)
	{
		return seedCost(target) == 0;
	}
	boolean isTerminal(int target, BankVisitState banked)
	{
		return (key.layers[target] & (banked == BankVisitState.BANKED ? 2 : 1)) != 0;
	}
	public int targetNode(int target)
	{
		return nodes[target];
	}
	public boolean synthetic(int target)
	{
		return nodes[target] >= graph.nodeCount();
	}
	public int[] components(int target)
	{
		return components[target];
	}
	public int attachmentCount(int target)
	{
		return attachmentSites[target].length;
	}
	public int attachmentSite(int target, int index)
	{
		return attachmentSites[target][index];
	}
	public int attachmentCost(int target, int index)
	{
		return attachmentCosts[target][index];
	}
	public int targetState(int target, BankVisitState banked)
	{
		return SiteGraph.stateId(nodes[target], banked);
	}

	/** The target index owning synthetic node {@code node}, or a negative value for any other node. */
	int syntheticTarget(int node)
	{
		int target = node - graph.nodeCount();
		return target >= 0 && synthetic(target) ? target : -1;
	}
	/** Tile of a spatial site node or a synthetic target node. */
	int nodeTile(int node)
	{
		int target = syntheticTarget(node);
		return target >= 0 ? key.tiles[target] : routingStatic().siteTile(node);
	}
	/** Routing components of a spatial site node or a synthetic target node. */
	int[] nodeComponents(int node)
	{
		int target = syntheticTarget(node);
		return target >= 0 ? components[target] : routingStatic().siteComponents(node);
	}
}
