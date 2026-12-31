package shortestpath.requirement;

import java.util.*;
import java.util.function.Predicate;

import shortestpath.Util;

/**
 * Static metadata for the five plantable spirit tree patches (Port Sarim,
 * Etceteria, Brimhaven, Hosidius, Farming Guild) — the single source for
 * patch metadata: the region-scoped {@code FARMING_TRANSMIT_*} varbit to
 * sample and the tile bounds (inclusive) used to gate planted-tree
 * transports. Bounds must stay inside the patch's own region or the varbit
 * would not describe the tiles they cover.
 */
public final class SpiritTreePatches
{
	private SpiritTreePatches()
	{
	}

	// patch name -> {regionID, varbitID, x1, y1, x2, y2}
	private static final Map<String, int[]> PATCHES;

	static
	{
		Map<String, int[]> patches = new LinkedHashMap<>();
		Util.each("/spirit-tree-patches.tsv", (line, c) ->
			patches.put(c[0], Arrays.stream(c).skip(1).mapToInt(Integer::parseInt).toArray()));
		PATCHES = Collections.unmodifiableMap(patches);
	}

	public static Set<String> patchNames()
	{
		return PATCHES.keySet();
	}

	public static boolean isPatch(String patchName)
	{
		return PATCHES.containsKey(patchName);
	}

	public static String patchNameForRegion(int regionId)
	{
		return find(patch -> patch[0] == regionId);
	}

	public static int regionForPatch(String patchName)
	{
		return PATCHES.get(patchName)[0];
	}

	public static int varbitForPatch(String patchName)
	{
		return PATCHES.get(patchName)[1];
	}

	/**
	 * Returns the planted spirit tree patch whose bounds contain the tile,
	 * or null when the tile is outside every patch. Used to gate planted-tree
	 * transport origins and destinations against the observed tree set.
	 */
	public static String patchNameForTile(int x, int y)
	{
		return find(patch -> x >= patch[2] && x <= patch[4] && y >= patch[3] && y <= patch[5]);
	}

	private static String find(Predicate<int[]> test)
	{
		// A plain loop: every refresh asks this for both ends of each item teleport
		for (Map.Entry<String, int[]> patch : PATCHES.entrySet())
		{
			if (test.test(patch.getValue()))
			{
				return patch.getKey();
			}
		}
		return null;
	}
}
