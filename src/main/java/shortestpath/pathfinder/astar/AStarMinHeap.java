package shortestpath.pathfinder.astar;

import java.util.Arrays;

/** Primitive duplicate-entry min-heap ordered by (priority, cost, state). */
public final class AStarMinHeap
{
	/** Priority in the high half, cost in the low; neither is negative, so keys compare as their parts do. */
	private long[] keys;
	private int[] states;
	private int size;
	private long poppedKey;
	private int poppedState;

	public AStarMinHeap(int initialCapacity)
	{
		keys = new long[initialCapacity];
		states = new int[initialCapacity];
	}

	public int priority()
	{
		return (int) (poppedKey >>> 32);
	}
	public int cost()
	{
		return (int) poppedKey;
	}
	public int state()
	{
		return poppedState;
	}

	public void push(int priority, int cost, int state)
	{
		if (size == states.length)
		{
			keys = Arrays.copyOf(keys, size * 2);
			states = Arrays.copyOf(states, size * 2);
		}
		long key = (long) priority << 32 | cost;
		int index = size++;
		while (index > 0)
		{
			int parent = (index - 1) >>> 1;
			if (!before(key, state, keys[parent], states[parent])) break;
			keys[index] = keys[parent];
			states[index] = states[parent];
			index = parent;
		}
		keys[index] = key;
		states[index] = state;
	}

	public boolean poll()
	{
		if (size == 0) return false;
		poppedKey = keys[0];
		poppedState = states[0];
		long key = keys[--size];
		int state = states[size], index = 0;
		while (index < size >>> 1)
		{
			int child = 2 * index + 1, right = child + 1;
			if (right < size && before(keys[right], states[right], keys[child], states[child])) child = right;
			if (!before(keys[child], states[child], key, state)) break;
			keys[index] = keys[child];
			states[index] = states[child];
			index = child;
		}
		keys[index] = key;
		states[index] = state;
		return true;
	}

	private static boolean before(long key, int state, long otherKey, int otherState)
	{
		return key < otherKey || key == otherKey && state < otherState;
	}
}
