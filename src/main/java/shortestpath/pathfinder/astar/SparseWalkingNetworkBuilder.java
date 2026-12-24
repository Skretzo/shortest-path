package shortestpath.pathfinder.astar;

import java.util.*;
import shortestpath.*;

/**
 * Builds the sparse same-component walking network used by {@link ReverseLabels#computeSparse}.
 *
 * <p>Within each routing component, walking distance between two sites on the same plane is at
 * least their Chebyshev distance. Instead of connecting every pair of sites, the construction
 * works in rotated Manhattan coordinates {@code a = x + y}, {@code b = x - y}, where Manhattan
 * distance is exactly twice Chebyshev distance, and adds Steiner vertices along balanced
 * coordinate splits so that the shortest path between any two sites equals that distance.
 * Every edge weight is therefore doubled walking distance; {@link ReverseLabels#computeSparse}
 * halves it once at the end.
 */
final class SparseWalkingNetworkBuilder
{
	/** A point is its coordinates and its vertex: a, b, vertex. */
	private static final Comparator<int[]> ORDER = Comparator.<int[]>comparingInt(point -> point[0])
		.thenComparingInt(point -> point[1]).thenComparingInt(point -> point[2]);

	private final PrimitiveIntList edges = new PrimitiveIntList(256);
	private int vertexCount;

	/**
	 * Builds the network's edges, both ways. Vertices {@code 0..siteTiles.length-1} are the sites, followed by Steiner
	 * vertices. A site with no component attachment is an isolated vertex.
	 *
	 * @param componentSites each routing component's sites, ascending. A site attached to several components
	 *                       contributes one point to each component, all sharing the same site vertex
	 * @param exactWalks     the edges of the components joined by {@link ExactWalks} instead of a tree, null for others
	 */
	static ReverseEdges build(int[] siteTiles, int[][] componentSites, int[][] exactWalks)
	{
		SparseWalkingNetworkBuilder builder = new SparseWalkingNetworkBuilder();
		builder.vertexCount = siteTiles.length;
		for (int component = 0; component < componentSites.length; component++)
		{
			int[] triples = exactWalks[component];
			if (triples == null)
				builder.connect(Arrays.stream(componentSites[component]).mapToObj(site ->
				{
					int x = WorldPointUtil.unpackWorldX(siteTiles[site]), y = WorldPointUtil.unpackWorldY(siteTiles[site]);
					return new int[] {x + y, x - y, site};
				}).sorted(ORDER).toArray(int[][]::new));
			else
				for (int i = 0; i < triples.length; i += 3)
					builder.addEdge(triples[i], triples[i + 1], CostArithmetic.twice(triples[i + 2]));
		}
		return new ReverseEdges(builder.edges, builder.vertexCount);
	}

	/**
	 * Splits one component's points at the most balanced gap along the first axis that has one, and connects each half.
	 * The order {@code points} arrives in, that of the split above, decides the Steiner vertices' numbers.
	 */
	private void connect(int[][] points)
	{
		for (int axis = 0; axis < 2; axis++)
		{
			int by = axis, split = 0;
			int[][] sorted = points.clone();
			Arrays.sort(sorted, Comparator.<int[]>comparingInt(point -> point[by]).thenComparing(ORDER));
			for (int i = 1; i < sorted.length; i++)
			{
				if (sorted[i - 1][axis] < sorted[i][axis]
					&& (split == 0 || Math.abs(i - sorted.length / 2) < Math.abs(split - sorted.length / 2))) split = i;
			}
			if (split == 0) continue;
			project(axis, Math.floorDiv(sorted[split - 1][axis] + sorted[split][axis], 2), points);
			connect(Arrays.copyOfRange(sorted, 0, split));
			connect(Arrays.copyOfRange(sorted, split, sorted.length));
			return;
		}
		chain(points);
	}

	/**
	 * Projects every point onto the line {@code coordinate} of the axis: one fresh Steiner vertex each, joined to its
	 * point and, along the line, to the next one.
	 */
	private void project(int axis, int coordinate, int[][] points)
	{
		int[][] projected = new int[points.length][];
		for (int i = 0; i < points.length; i++)
		{
			addEdge(points[i][2], vertexCount, Math.abs(points[i][axis] - coordinate));
			projected[i] = new int[] {points[i][1 - axis], points[i][2], vertexCount++};
		}
		Arrays.sort(projected, ORDER);
		chain(projected);
	}

	/** Joins each point to the next by what their first coordinates are apart, nothing for points in the same place. */
	private void chain(int[][] points)
	{
		for (int i = 1; i < points.length; i++)
			addEdge(points[i - 1][2], points[i][2], points[i][0] - points[i - 1][0]);
	}

	private void addEdge(int from, int to, int weight)
	{
		ReverseEdges.add(edges, from, to, weight);
		ReverseEdges.add(edges, to, from, weight);
	}
}
