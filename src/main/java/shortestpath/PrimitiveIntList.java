package shortestpath;

import java.util.*;

import lombok.Getter;
import lombok.experimental.Accessors;

/** A growable list of {@code int}, without boxing. */
public class PrimitiveIntList
{
	private int[] elements;
	@Getter @Accessors(fluent = true) private int size;

	public PrimitiveIntList(int initialCapacity)
	{
		elements = new int[initialCapacity];
	}

	public boolean isEmpty()
	{
		return size == 0;
	}

	public int get(int index)
	{
		return elements[Objects.checkIndex(index, size)];
	}

	public void add(int element)
	{
		if (size == elements.length)
		{
			elements = Arrays.copyOf(elements, size + (size >> 1) + 1);
		}
		elements[size++] = element;
	}

	/** Empties the list and keeps its capacity, for a list reused across walks. */
	public void clear()
	{
		size = 0;
	}

	/** Every {@code stride}th element from {@code offset}: one field of a list of fixed-width rows. */
	public int[] column(int stride, int offset)
	{
		int[] out = new int[size / stride];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = elements[i * stride + offset];
		}
		return out;
	}
}
