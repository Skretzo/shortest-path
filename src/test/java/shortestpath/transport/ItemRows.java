package shortestpath.transport;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import shortestpath.requirement.model.ItemRequirement;
import shortestpath.requirement.model.TransportItems;

/** One entry per OR branch of a transport's items, in declaration order. */
public final class ItemRows
{
	private ItemRows()
	{
	}

	/** ANDed requirements without OR branches, one per entry of the arrays. */
	public static TransportItems of(int[][] items, int[][] staves, int[][] offhands, int[] quantities)
	{
		List<ItemRequirement> requirements = new ArrayList<>();
		for (int i = 0; i < items.length; i++)
		{
			requirements.add(new ItemRequirement(items[i], staves[i], offhands[i], quantities[i]));
		}
		return new TransportItems(requirements);
	}

	private static Stream<ItemRequirement.Branch> branches(TransportItems items)
	{
		return items.getRequirements().stream().flatMap(requirement -> requirement.getBranches().stream());
	}

	/** Each branch's item ids, none for an unlock. */
	public static int[][] items(TransportItems items)
	{
		return branches(items).map(branch -> Objects.requireNonNullElse(branch.getItemIds(), new int[0])).toArray(int[][]::new);
	}

	public static int[] quantities(TransportItems items)
	{
		return branches(items).mapToInt(ItemRequirement.Branch::getQuantity).toArray();
	}
}
