package shortestpath.pathfinder.astar;

import java.util.Arrays;
import shortestpath.WorldPointUtil;

/**
 * Lower bounds on the walking cost from a target's attachment sites to the target, from a bounded
 * breadth-first search backwards over the static walking edges, within the target's routing
 * components.
 *
 * <p>Why a walk inside the components is enough: sites are every transport endpoint, crossing
 * endpoint and bank, and routing components are only left by crossing a cut, whose endpoints are
 * sites. A route's last stretch after its last site is therefore a pure walk inside the target's
 * components, and costs at least the distance found here. A site never reached gets the distance
 * of the search's frontier when it stopped (no closer tile was left unvisited), and every bound
 * is at least the Chebyshev distance the overlay used before.
 */
final class TargetWalkDistances
{
	/** Tiles the search may visit per target; larger components get frontier bounds beyond it. */
	static final int TILE_BUDGET = 1 << 16;

	private TargetWalkDistances()
	{
	}

	/** A bound for each site tile: plain Chebyshev distances when the target is not a static search tile. */
	static int[] bounds(RoutingStatic stat, int target, int[] components, int[] sites)
	{
		int[] bounds = Arrays.stream(sites).map(site -> WorldPointUtil.distanceBetween(target, site))
			.toArray();
		int start = stat.searchIndex(target);
		if (start < 0) return bounds;
		PagedSearchArray distances = new PagedSearchArray(stat.searchTileCount(), -1);
		int[] queue = new int[TILE_BUDGET];
		int head = 0, tail = 0, frontier = 0;
		distances.set(start, 0);
		queue[tail++] = start;
		while (head < tail)
		{
			int node = queue[head++];
			int distance = distances.get(node);
			frontier = distance + 1;
			for (int direction = 0; direction < 8; direction++)
			{
				// The neighbour in this direction is a predecessor if it walks back onto this tile,
				// by the same index arithmetic the forward search uses.
				int from = stat.walkSuccessor(node, direction), bit = (direction + 4) & 7;
				if (from < 0 || from >= stat.searchTileCount() || (stat.walkingMask(from) & (1 << bit)) == 0
					|| stat.walkSuccessor(from, bit) != node || distances.get(from) >= 0
					|| !IntArrays.contains(components, stat.routingComponent(from))) continue;
				if (tail == TILE_BUDGET)
				{
					// Every unvisited tile is at least as far as the tile being expanded.
					frontier = distance;
					head = tail;
					break;
				}
				distances.set(from, distance + 1);
				queue[tail++] = from;
			}
		}
		for (int i = 0; i < sites.length; i++)
		{
			int site = sites[i], node = stat.searchIndex(site), best = CostArithmetic.INF;
			if (node >= 0) best = distance(distances, node, frontier);
			else
			{
				// A site off the search tiles (a blocked transport origin) first steps to a neighbour.
				for (int direction = 0; direction < 8; direction++)
				{
					int neighbour = stat.searchIndex(GameWalkOrder.step(site, direction));
					if (neighbour >= 0) best = Math.min(best, 1 + distance(distances, neighbour, frontier));
				}
			}
			if (best != CostArithmetic.INF) bounds[i] = Math.max(bounds[i], best);
		}
		return bounds;
	}

	private static int distance(PagedSearchArray distances, int node, int frontier)
	{
		int known = distances.get(node);
		return known >= 0 ? known : frontier;
	}
}
