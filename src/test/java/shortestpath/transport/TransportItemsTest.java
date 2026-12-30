package shortestpath.transport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import org.junit.Test;
import shortestpath.requirement.model.TransportItems;

public class TransportItemsTest
{

	@Test
	public void equalsAndHashCodeByContents()
	{
		int[][] items1 = new int[][]{new int[]{1, 2}, new int[]{3}};
		int[][] staves1 = new int[][]{new int[]{10}, new int[]{20, 30}};
		int[][] offhands1 = new int[][]{new int[]{100}, new int[]{200}};
		int[] quantities1 = new int[]{5, 10};

		int[][] items2 = new int[][]{new int[]{1, 2}, new int[]{3}};
		int[][] staves2 = new int[][]{new int[]{10}, new int[]{20, 30}};
		int[][] offhands2 = new int[][]{new int[]{100}, new int[]{200}};
		int[] quantities2 = new int[]{5, 10};

		TransportItems a = ItemRows.of(items1, staves1, offhands1, quantities1);
		TransportItems b = ItemRows.of(items2, staves2, offhands2, quantities2);

		// The generated equality compares the requirements list elementwise;
		// ItemRequirement/Branch equality reaches the id arrays' contents.
		assertEquals(a, b);
		assertEquals(a.hashCode(), b.hashCode());

		// Changing any content should make them not equal
		int[] quantitiesDifferent = new int[]{5, 11};
		TransportItems d = ItemRows.of(items2, staves2, offhands2, quantitiesDifferent);
		assertNotEquals(a, d);
	}
}
