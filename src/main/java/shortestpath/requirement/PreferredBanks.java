package shortestpath.requirement;

import java.util.*;
import java.util.stream.Collectors;
import shortestpath.WorldPointUtil;
import shortestpath.settings.PreferredBank;
import shortestpath.transport.ResourceLoader;

/**
 * The tiles of named banks. A bank is every {@code bank.tsv} tile sharing an Info name,
 * so the {@code preferredBank} setting survives edits to the tiles. Routing charges a
 * visit to any other bank the {@code costOtherBanks} setting on top of the bank visit cost.
 */
public final class PreferredBanks
{
	private static final Map<Integer, String> NAMES_BY_TILE = ResourceLoader.bankNames();

	private PreferredBanks()
	{
	}

	/** The tiles of {@code bank}; none for {@link PreferredBank#NONE}. */
	public static Set<Integer> tiles(PreferredBank bank)
	{
		return bank == PreferredBank.NONE ? Set.of() : tiles(Set.of(bank.getBankName()));
	}

	/** The tiles of every bank with a tile within {@code distance} tiles of {@code tile}, on its plane. */
	public static Set<Integer> near(int tile, int distance)
	{
		return tiles(NAMES_BY_TILE.entrySet().stream()
			.filter(entry -> WorldPointUtil.distanceBetween(entry.getKey(), tile) <= distance)
			.map(Map.Entry::getValue).collect(Collectors.toSet()));
	}

	private static Set<Integer> tiles(Set<String> names)
	{
		return NAMES_BY_TILE.entrySet().stream().filter(entry -> names.contains(entry.getValue()))
			.map(Map.Entry::getKey).collect(Collectors.toSet());
	}
}
