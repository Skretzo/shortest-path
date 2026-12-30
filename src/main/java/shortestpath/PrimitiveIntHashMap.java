package shortestpath;


import lombok.Getter;
import lombok.experimental.Accessors;

/** An open-addressing map from {@code int} keys to non-null values, without boxing the keys. */
public class PrimitiveIntHashMap<V>
{
	private int[] keys;
	private Object[] values;
	@Getter @Accessors(fluent = true) private int size;

	/** A map that holds {@code expectedSize} entries before it has to grow, which it does at three quarters full. */
	public PrimitiveIntHashMap(int expectedSize)
	{
		allocate(Integer.highestOneBit(Math.max(7, expectedSize * 4 / 3)) << 1);
	}

	private void allocate(int length)
	{
		keys = new int[length];
		values = new Object[length];
	}

	/** The slot holding {@code key}, or the free slot it would go in. */
	private int slot(int key)
	{
		int hash = key * 0x9E3779B1;
		int slot = hash ^ (hash >>> 16);
		while (values[slot &= keys.length - 1] != null && keys[slot] != key)
		{
			slot++;
		}
		return slot;
	}

	public int[] keys()
	{
		int[] result = new int[size];
		int index = 0;
		for (int i = 0; i < values.length; ++i)
		{
			if (values[i] != null)
			{
				result[index++] = keys[i];
			}
		}
		return result;
	}

	@SuppressWarnings("unchecked")
	public V get(int key)
	{
		return (V) values[slot(key)];
	}

	public V getOrDefault(int key, V defaultValue)
	{
		V value = get(key);
		return value == null ? defaultValue : value;
	}

	/** Stores {@code value} and returns the one it replaces, or {@code null}. */
	@SuppressWarnings("unchecked")
	public V put(int key, V value)
	{
		if (value == null)
		{
			throw new IllegalArgumentException("Cannot insert a null value");
		}
		int slot = slot(key);
		V previous = (V) values[slot];
		keys[slot] = key;
		values[slot] = value;
		if (previous == null && ++size >= keys.length * 3 / 4)
		{
			int[] oldKeys = keys;
			Object[] oldValues = values;
			allocate(keys.length * 2);
			for (int i = 0; i < oldKeys.length; ++i)
			{
				if (oldValues[i] != null)
				{
					slot = slot(oldKeys[i]);
					keys[slot] = oldKeys[i];
					values[slot] = oldValues[i];
				}
			}
		}
		return previous;
	}
}
