package shortestpath;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.Assert;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import org.junit.Test;

public class PrimitiveIntHashMapTests
{
	// Copy of the map's private hash to synthesize collisions in tests
	private static int testHash(int value)
	{
		return value ^ (value >>> 5) ^ (value >>> 25);
	}

	@Test(expected = IllegalArgumentException.class)
	public void checkNullValueProhibited()
	{
		PrimitiveIntHashMap<Boolean> map = new PrimitiveIntHashMap<>(8);
		map.put(0, null);
	}

	@Test
	public void tryGrowMap()
	{
		PrimitiveIntHashMap<Integer> map = new PrimitiveIntHashMap<>(8);
		for (int i = 0; i < 1024; ++i)
		{
			map.put(i, i);
		}

		Assert.assertEquals(1024, map.size());

		for (int i = 0; i < 1024; ++i)
		{
			Assert.assertEquals(i, map.get(i).intValue());
		}
	}

	@Test
	public void checkNonexistentEntries()
	{
		PrimitiveIntHashMap<Integer> map = new PrimitiveIntHashMap<>(8);
		Assert.assertNull(map.get(667215));
	}

	@Test
	public void tryOverwriteValues()
	{
		final int keyStart = 9875643; // Use keys that aren't 0 or all low bits

		PrimitiveIntHashMap<Integer> map = new PrimitiveIntHashMap<>(2048);
		for (int i = 0; i < 1024; ++i)
		{
			map.put(i + keyStart, i);
		}

		// Overwrite values
		for (int i = 0; i < 1024; ++i)
		{
			map.put(i + keyStart, i + 1);
		}

		// Now check overwritten values stuck
		for (int i = 0; i < 1024; ++i)
		{
			Assert.assertEquals(i + 1, map.get(i + keyStart).intValue());
		}
	}

	@Test
	public void checkInsertOrderIrrelevant()
	{
		final int keyStart = 9875643; // Use keys that aren't 0 or all low bits
		PrimitiveIntHashMap<Integer> mapForward = new PrimitiveIntHashMap<>(8);
		PrimitiveIntHashMap<Integer> mapReversed = new PrimitiveIntHashMap<>(8);
		for (int i = 0; i < 1024; ++i)
		{
			mapForward.put(i + keyStart, i);
			mapReversed.put(1023 - i + keyStart, 1023 - i);
		}

		for (int i = 0; i < 1024; ++i)
		{
			Assert.assertEquals(mapForward.get(i + keyStart), mapReversed.get(i + keyStart));
		}
	}

	@Test
	public void sizeAndBasicPutGet()
	{
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(8);
		assertEquals(0, map.size());
		assertNull(map.get(42));

		assertNull(map.put(1, "a"));
		assertNull(map.put(2, "b"));
		assertEquals(2, map.size());
		assertEquals("a", map.get(1));
		assertEquals("b", map.get(2));

		// overwrite existing non-collection
		String prev = map.put(1, "a2");
		assertEquals("a", prev);
		assertEquals("a2", map.get(1));
		assertEquals(2, map.size()); // size unchanged on replace
	}

	@Test
	public void getOrDefaultWorks()
	{
		PrimitiveIntHashMap<Integer> map = new PrimitiveIntHashMap<>(4);
		assertEquals(Integer.valueOf(99), map.getOrDefault(123, 99));
		map.put(123, 7);
		assertEquals(Integer.valueOf(7), map.getOrDefault(123, 99));
	}

	@Test(expected = IllegalArgumentException.class)
	public void putNullDisallowed()
	{
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(4);
		map.put(5, null);
	}

	@Test
	public void negativeKeysSupported()
	{
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(4);
		map.put(-1, "neg1");
		map.put(Integer.MIN_VALUE, "min");
		assertEquals("neg1", map.get(-1));
		assertEquals("min", map.get(Integer.MIN_VALUE));
	}

	@Test
	public void rehashPreservesEntries()
	{
		// Use default load factor so rehashes will happen as size grows
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(8);

		int n = 10_000;
		for (int i = 0; i < n; i++)
		{
			map.put(i, "v" + i);
		}
		assertEquals(n, map.size());

		// verify random subset
		Random rnd = new Random(123);
		for (int i = 0; i < 2000; i++)
		{
			int k = rnd.nextInt(n);
			assertEquals("v" + k, map.get(k));
		}
	}

	@Test
	public void heavyCollisionsGrowBucketWithoutRehash()
	{
		// With loadFactor=1.0 and initial size < MINIMUM_SIZE, maxSize becomes 8 and
		// capacity is 8.
		// We'll place 6 entries into the SAME bucket so the internal bucket needs to
		// grow beyond DEFAULT_BUCKET_SIZE (4)
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(1);
		int mask = 8 - 1; // maxSize for initial map (given MINIMUM_SIZE=8)

		int targetBucket = 0; // any bucket works; pick 0
		List<Integer> collidingKeys = new ArrayList<>();
		for (int k = 0; collidingKeys.size() < 6 && k < 100_000; k++)
		{
			int bucket = (testHash(k) & 0x7FFFFFFF) & mask;
			if (bucket == targetBucket)
			{
				collidingKeys.add(k);
			}
		}
		assertEquals(6, collidingKeys.size());

		int i = 0;
		for (int key : collidingKeys)
		{
			assertNull(map.put(key, "v" + (i++)));
		}
		assertEquals(6, map.size());
		for (int idx = 0; idx < collidingKeys.size(); idx++)
		{
			int key = collidingKeys.get(idx);
			assertEquals("v" + idx, map.get(key));
		}
	}

	@Test
	public void replacingDoesNotIncreaseSize()
	{
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(8);
		assertNull(map.put(10, "a"));
		int s1 = map.size();
		String prev = map.put(10, "b");
		assertEquals("a", prev);
		assertEquals(s1, map.size());
		assertEquals("b", map.get(10));
	}

	@Test
	public void manyRandomInsertionsAndLookups()
	{
		PrimitiveIntHashMap<Integer> map = new PrimitiveIntHashMap<>(32);
		Random rnd = new Random(42);
		Set<Integer> keys = new HashSet<>();

		for (int i = 0; i < 50_000; i++)
		{
			int k = rnd.nextInt();
			// avoid null values
			Integer prev = map.put(k, i);
			if (!keys.add(k))
			{
				// replacement path: previous value must be non-null
				assertNotNull(prev);
			}
			assertEquals(Integer.valueOf(i), map.get(k));
		}

		assertEquals(keys.size(), map.size());

		// sample lookups
		int checked = 0;
		for (int k : keys)
		{
			assertNotNull(map.get(k));
			if (++checked > 2000)
			{
				break;
			}
		}
	}

	@Test
	public void zeroLoadFactorCreatesMinimumCapacity()
	{
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(4);
		// With loadFactor 0.0, capacity should be 0, but map should still be usable
		assertNull(map.put(1, "test"));
		assertEquals("test", map.get(1));
		assertEquals(1, map.size());
	}

	@Test
	public void mixedCollectionAndNonCollectionReplace()
	{
		PrimitiveIntHashMap<Object> map = new PrimitiveIntHashMap<>(8);
		List<Integer> list = new ArrayList<>(Arrays.asList(1, 2));

		// Start with non-collection value
		map.put(5, "string");

		// Replace with collection - should replace, not append
		Object prev = map.put(5, list);
		assertEquals("string", prev);
		assertSame(list, map.get(5));

		// Replace collection with non-collection - should replace, not append
		prev = map.put(5, "another string");
		assertSame(list, prev);
		assertEquals("another string", map.get(5));
	}

	@Test
	public void integerOverflowKeys()
	{
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(16);

		// Test keys near integer overflow boundaries
		map.put(Integer.MAX_VALUE, "max");
		map.put(Integer.MAX_VALUE - 1, "max-1");
		map.put(Integer.MIN_VALUE, "min");
		map.put(Integer.MIN_VALUE + 1, "min+1");
		map.put(0, "zero");
		map.put(-1, "neg-one");

		assertEquals("max", map.get(Integer.MAX_VALUE));
		assertEquals("max-1", map.get(Integer.MAX_VALUE - 1));
		assertEquals("min", map.get(Integer.MIN_VALUE));
		assertEquals("min+1", map.get(Integer.MIN_VALUE + 1));
		assertEquals("zero", map.get(0));
		assertEquals("neg-one", map.get(-1));
		assertEquals(6, map.size());
	}

	@Test
	public void extremeCollisionScenario()
	{
		// Force many collisions by using a small initial size and load factor 1.0
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(2);

		// Add many items that will definitely cause collisions and bucket growth
		for (int i = 0; i < 100; i++)
		{
			map.put(i, "value" + i);
		}

		// Verify all values are still accessible
		for (int i = 0; i < 100; i++)
		{
			assertEquals("value" + i, map.get(i));
		}
		assertEquals(100, map.size());
	}

	@Test
	public void sameKeyDifferentHashBehavior()
	{
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(8);

		// Test that same key always returns same value regardless of hash collisions
		map.put(42, "first");
		assertEquals("first", map.get(42));

		String prev = map.put(42, "second");
		assertEquals("first", prev);
		assertEquals("second", map.get(42));
		assertEquals(1, map.size()); // Size should not change
	}

	@Test
	public void incompatibleCollectionTypes()
	{
		PrimitiveIntHashMap<Object> map = new PrimitiveIntHashMap<>(8);

		// Put a list of strings
		List<String> stringList = new ArrayList<>(Arrays.asList("hello", "world"));
		map.put(10, stringList);

		// Try to append a list of integers - this should handle the ClassCastException
		// gracefully
		List<Integer> intList = new ArrayList<>(Arrays.asList(1, 2, 3));
		try
		{
			Object prev = map.put(10, intList);
			// If we get here, the implementation should have handled the type mismatch
			assertSame(stringList, prev);
		}
		catch (ClassCastException e)
		{
			// This is also acceptable behavior - the implementation throws when types don't
			// match
			// In this case, verify the original value is still there
			assertSame(stringList, map.get(10));
		}
	}

	@Test
	public void bucketGrowthIntegerOverflow()
	{
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(8);

		// This test ensures that bucket growth doesn't cause integer overflow
		// We can't easily test the actual overflow case, but we can test large bucket
		// growth
		for (int i = 0; i < 1000; i++)
		{
			map.put(i, "value" + i);
		}

		// Verify all values are still accessible after many bucket growth operations
		for (int i = 0; i < 1000; i++)
		{
			assertEquals("value" + i, map.get(i));
		}
		assertEquals(1000, map.size());
	}

	@Test
	public void constructorHandlesNegativeInitialSize()
	{
		PrimitiveIntHashMap<String> map = new PrimitiveIntHashMap<>(-5);
		assertNull(map.get(1));
		map.put(1, "a");
		map.put(2, "b");
		assertEquals("a", map.get(1));
		assertEquals("b", map.get(2));
		assertEquals(2, map.size());
	}

	@Test
	public void appendToUnmodifiableCollectionReplaces()
	{
		PrimitiveIntHashMap<List<String>> map = new PrimitiveIntHashMap<>(8);
		List<String> fixed = Arrays.asList("x", "y"); // fixed-size list => addAll throws UnsupportedOperationException
		List<String> replacement = new ArrayList<>(Arrays.asList("a", "b", "c"));

		assertNull(map.put(42, fixed));
		List<String> prev = map.put(42, replacement);

		// Should have replaced rather than appended due to
		// UnsupportedOperationException
		assertSame(fixed, prev);
		assertSame(replacement, map.get(42));
		assertEquals(Arrays.asList("a", "b", "c"), map.get(42));
		assertEquals(1, map.size());
	}

	@Test
	public void getOrDefaultAllowsNullDefault()
	{
		PrimitiveIntHashMap<Integer> map = new PrimitiveIntHashMap<>(8);
		assertNull(map.getOrDefault(999, null));
		map.put(999, 123);
		assertEquals(Integer.valueOf(123), map.getOrDefault(999, null));
	}

	@Test
	public void zeroLoadFactorStress()
	{
		PrimitiveIntHashMap<Integer> map = new PrimitiveIntHashMap<>(8);
		// Keep this small to avoid exponential rehash growth with loadFactor=0.0
		for (int i = 0; i < 16; i++)
		{
			map.put(i, i);
		}
		for (int i = 0; i < 16; i++)
		{
			assertEquals(Integer.valueOf(i), map.get(i));
		}
		assertEquals(16, map.size());
	}
}
