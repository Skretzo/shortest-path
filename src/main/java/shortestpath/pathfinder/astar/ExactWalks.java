package shortestpath.pathfinder.astar;

import java.util.*;
import java.util.stream.IntStream;
import shortestpath.*;

/**
 * Exact walking distances between the sites of each small routing component.
 *
 * <p>The sparse walking network joins a component's sites by Chebyshev distance, which a winding
 * component (a dungeon corridor, a walled town) can undercut several times over. Reverse labels
 * then make a site at one end look almost as close to the target as one at the other, and the
 * forward search floods everything reachable through transports before the gap is closed. For a
 * component with at most {@link #MAX_SITES} sites this class walks from every site over the
 * component's own tiles and keeps the site-pair distances instead; the network joins those
 * components' sites by them in place of a Steiner tree.
 *
 * <p>Why a walk inside the component is a lower bound: routing components are only left by
 * crossing a cut, whose endpoints are sites, so a walk between two sites either stays in the
 * component or passes through further sites, whose own edges price the rest. Each distance is
 * also kept at least the Chebyshev distance it replaces, and the shorter of the two directions.
 *
 * <p>Larger components (the Wilderness, the open surface) keep their trees: their pair counts grow
 * quadratically, and they wind less. An edge is left out when a path through a third site of the
 * component is no longer, so the network's distances equal the full pair table's.
 */
final class ExactWalks
{
	/** The most sites a component may have for its sites to be joined by exact walks. */
	static final int MAX_SITES = 256;

	private final RoutingStatic stat;
	/** The current walk's distance by search tile, -1 where it has not been. */
	private final int[] distance;
	private final BitSet ends;

	ExactWalks(RoutingStatic stat)
	{
		this.stat = stat;
		distance = new int[stat.searchTileCount()];
		Arrays.fill(distance, -1);
		ends = new BitSet(distance.length);
	}

	/**
	 * Per component of 2 to {@code maxSites} sites, its kept edges as (site, site, distance) triples: every finite pair
	 * but those a path through a third site matches. Distances between distinct sites are positive, so each dropped edge
	 * is replaced by strictly shorter kept ones, and shortest paths over the kept edges equal the table. Null for others.
	 */
	static int[][] build(RoutingStatic stat, int maxSites)
	{
		ExactWalks walks = new ExactWalks(stat);
		int[][] result = new int[stat.routingComponentCount()][];
		for (int component = 0; component < result.length; component++)
		{
			int[] sites = stat.componentSites(component);
			if (sites.length < 2 || sites.length > maxSites) continue;
			int[][] pairs = walks.pairDistances(component);
			PrimitiveIntList edges = new PrimitiveIntList(3 * sites.length);
			for (int i = 0; i < sites.length; i++)
			{
				for (int j = i + 1; j < sites.length; j++)
				{
					boolean kept = pairs[i][j] != CostArithmetic.INF;
					for (int m = 0; m < sites.length && kept; m++)
						kept = m == i || m == j || CostArithmetic.add(pairs[i][m], pairs[m][j]) > pairs[i][j];
					if (kept) ReverseEdges.add(edges, sites[i], sites[j], pairs[i][j]);
				}
			}
			result[component] = edges.column(1, 0);
		}
		return result;
	}

	/**
	 * The full site-pair table of one component, indexed like {@link RoutingStatic#componentSites},
	 * with {@link CostArithmetic#INF} for pairs that cannot walk to each other inside it: one forward walk
	 * from each site over the component's tiles, stopping once every site is reached.
	 */
	int[][] pairDistances(int component)
	{
		int[] sites = stat.componentSites(component);
		int[][] from = new int[sites.length][], pairs = new int[sites.length][sites.length];
		ends.clear();
		for (int i = 0; i < sites.length; i++)
		{
			from[i] = siteNodes(stat.siteTile(sites[i]), component);
			for (int node : from[i]) ends.set(node);
		}
		int endCount = ends.cardinality();
		PrimitiveIntList queue = new PrimitiveIntList(256);
		for (int i = 0; i < sites.length; i++)
		{
			for (int node : from[i])
			{
				distance[node] = 0;
				queue.add(node);
			}
			int remaining = endCount - from[i].length;
			for (int head = 0; head < queue.size() && remaining > 0; head++)
			{
				int node = queue.get(head), mask = stat.walkingMask(node);
				for (int bit = 0; bit < 8; bit++)
				{
					if ((mask & (1 << bit)) == 0) continue;
					int to = stat.walkSuccessor(node, bit);
					if (to < 0 || to >= distance.length || distance[to] >= 0 || stat.routingComponent(to) != component)
						continue;
					distance[to] = distance[node] + 1;
					queue.add(to);
					if (ends.get(to)) remaining--;
				}
			}
			for (int j = 0; j < sites.length; j++)
			{
				int best = CostArithmetic.INF;
				for (int node : from[j])
					if (distance[node] >= 0) best = Math.min(best, distance[node]);
				pairs[i][j] = best;
				if (j <= i)
					pairs[i][j] = pairs[j][i] = Math.max(Math.min(best, pairs[j][i]),
						WorldPointUtil.distanceBetween(stat.siteTile(sites[i]), stat.siteTile(sites[j])));
			}
			for (int k = 0; k < queue.size(); k++) distance[queue.get(k)] = -1;
			queue.clear();
		}
		return pairs;
	}

	/** The component tiles a site is walked from and to: its own, else (a blocked transport origin) its neighbours'. */
	private int[] siteNodes(int tile, int component)
	{
		int own = stat.searchIndex(tile);
		return (own >= 0 ? IntStream.of(own) : IntStream.range(0, 8).map(i -> stat.searchIndex(GameWalkOrder.step(tile, i))))
			.filter(node -> node >= 0 && stat.routingComponent(node) == component).toArray();
	}
}
