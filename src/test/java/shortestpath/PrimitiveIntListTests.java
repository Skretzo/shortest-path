package shortestpath;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PrimitiveIntListTests
{
	@Test
	public void growsFromAnyInitialCapacity()
	{
		for (int capacity : new int[]{0, 1, 7})
		{
			PrimitiveIntList list = new PrimitiveIntList(capacity);
			assertTrue(list.isEmpty());
			for (int i = 0; i < 1000; i++)
			{
				list.add(i * 3);
			}
			assertEquals(1000, list.size());
			for (int i = 0; i < 1000; i++)
			{
				assertEquals(i * 3, list.get(i));
			}
		}
	}

	@Test
	public void readingPastTheEndThrowsEvenWithSpareCapacity()
	{
		PrimitiveIntList list = new PrimitiveIntList(8);
		list.add(5);
		assertThrows(IndexOutOfBoundsException.class, () -> list.get(1));
		assertThrows(IndexOutOfBoundsException.class, () -> list.get(-1));
	}

	@Test
	public void aClearedListStartsOver()
	{
		PrimitiveIntList list = new PrimitiveIntList(2);
		list.add(5);
		list.add(6);
		list.clear();
		assertTrue(list.isEmpty());
		assertThrows(IndexOutOfBoundsException.class, () -> list.get(0));
		list.add(7);
		assertArrayEquals(new int[]{7}, list.column(1, 0));
	}

	@Test
	public void columnTakesOneFieldOfEachRow()
	{
		PrimitiveIntList rows = new PrimitiveIntList(2);
		for (int value : new int[]{10, 11, 12, 20, 21, 22})
		{
			rows.add(value);
		}
		assertArrayEquals(new int[]{10, 20}, rows.column(3, 0));
		assertArrayEquals(new int[]{12, 22}, rows.column(3, 2));
		assertArrayEquals(new int[]{10, 11, 12, 20, 21, 22}, rows.column(1, 0));
		assertArrayEquals(new int[0], new PrimitiveIntList(4).column(3, 1));
	}
}
