package shortestpath;

import java.util.*;
import lombok.*;
import lombok.experimental.Accessors;

/**
 * Item-name to item-id variation table, loaded from a bundled resource.
 *
 * <p>The table lives in {@code item-variations.tsv}: name, the item ids the
 * name covers, the staff alternatives for rune names, and the offhand (tome)
 * alternatives. Columns after the first two may be empty.
 */
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class ItemVariations
{
	private static final Map<String, ItemVariations> BY_NAME = new HashMap<>();

	static
	{
		try
		{
			Util.each("/item-variations.tsv", (line, cols) ->
			{
				BY_NAME.put(cols[0], new ItemVariations(cols[0], parseIds(cols, 1), parseIds(cols, 2), parseIds(cols, 3)));
			});
		}
		catch (Exception e)
		{
			throw new IllegalStateException("failed to load item-variations.tsv", e);
		}
	}

	private static int[] parseIds(String[] cols, int index)
	{
		return index >= cols.length || cols[index].isEmpty() ? null
			: Arrays.stream(cols[index].split(",")).mapToInt(id -> Integer.parseInt(id.trim())).toArray();
	}

	@Getter @Accessors(fluent = true) private final String name;
	@Getter private final int[] ids;
	private final int[] staves;
	private final int[] offhands;

	public static int[] staves(ItemVariations itemVariation)
	{
		return itemVariation == null ? null : itemVariation.staves;
	}

	public static int[] offhands(ItemVariations itemVariation)
	{
		return itemVariation == null ? null : itemVariation.offhands;
	}

	public static ItemVariations fromName(String name)
	{
		return BY_NAME.get(name);
	}

	public static Collection<ItemVariations> values()
	{
		return Collections.unmodifiableCollection(BY_NAME.values());
	}
}
