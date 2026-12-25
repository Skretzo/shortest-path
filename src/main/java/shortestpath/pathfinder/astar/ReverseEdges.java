package shortestpath.pathfinder.astar;

import shortestpath.PrimitiveIntList;

/** Directed edges by the end a reverse search reaches them from: node {@code to}'s start at {@code offsets[to]}. */
final class ReverseEdges
{
	final int[] offsets, from, costs;

	/** @param edges (from, to, cost) triples */
	ReverseEdges(PrimitiveIntList edges, int nodeCount)
	{
		int count = edges.size() / 3;
		offsets = new int[nodeCount + 1];
		from = new int[count];
		costs = new int[count];
		for (int i = 0; i < count; i++) offsets[edges.get(3 * i + 1) + 1]++;
		for (int i = 0; i < nodeCount; i++) offsets[i + 1] += offsets[i];
		int[] cursor = offsets.clone();
		for (int i = 0; i < count; i++)
		{
			int position = cursor[edges.get(3 * i + 1)]++;
			from[position] = edges.get(3 * i);
			costs[position] = edges.get(3 * i + 2);
		}
	}

	static void add(PrimitiveIntList edges, int from, int to, int cost)
	{
		edges.add(from);
		edges.add(to);
		edges.add(cost);
	}
}
