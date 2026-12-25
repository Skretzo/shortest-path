package shortestpath.pathfinder.astar;

import java.util.Arrays;

/** Unsigned-ordered primitive-array lookups shared by the astar structures. */
final class IntArrays
{
	private IntArrays()
	{
	}

	static boolean contains(int[] values, int target)
	{
		for (int value : values)
			if (value == target) return true;
		return false;
	}

	/** The distinct values, in unsigned order. */
	static int[] sortedUnsigned(int[] values)
	{
		return Arrays.stream(values).map(value -> value ^ Integer.MIN_VALUE).sorted().distinct()
			.map(value -> value ^ Integer.MIN_VALUE).toArray();
	}

	static int binarySearch(int[] values, int target)
	{
		int low = 0, high = values.length - 1;
		while (low <= high)
		{
			int middle = low + (high - low) / 2;
			int compare = Integer.compareUnsigned(values[middle], target);
			if (compare == 0) return middle;
			if (compare < 0) low = middle + 1;
			else high = middle - 1;
		}
		return -1;
	}

	static int lowerBound(int[] values, int target)
	{
		int low = 0, high = values.length;
		while (low < high)
		{
			int middle = low + (high - low) / 2;
			if (Integer.compareUnsigned(values[middle], target) < 0) low = middle + 1;
			else high = middle;
		}
		return low;
	}
}
