package shortestpath.pathfinder;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Test;
import shortestpath.ShortestPathPlugin;
import shortestpath.transport.Transport;
import shortestpath.transport.ResourceLoader;
import shortestpath.transport.TransportType;

public class TransportCountingTest
{
	private static final Map<Integer, Set<Transport>> transports = ResourceLoader.transports();

	@Test
	public void testNumberOfCharterShips()
	{
		int actualCount = 0;
		for (int origin : transports.keySet())
		{
			for (Transport transport : transports.get(origin))
			{
				if (TransportType.CHARTER_SHIP.equals(transport.getType()))
				{
					actualCount++;
				}
			}
		}
		/*
		 * Info:
		 * There are currently 21 unique charter ship origin/destinations.
		 * If every combination was possible then it would be 21^2 = 441.
		 * It is impossible to travel from and to the same place, so subtract 21.
		 * It is also impossible to travel between certain places, presumably
		 * because the distance between them is too small. Currently 16 of these.
		 * Every fare also has a half-price Cabin Fever copy, except the 2 * 19
		 * fares to and from Mos Le'Harmless, which the wiki marks as already halved.
		 */
		int fares = 21 * 21 - 21 - 16;
		assertEquals(fares + fares - 2 * 19, actualCount);
	}

	@Test
	public void testCabinFeverCharterFaresHaveOneHalfFareTwin() throws IOException
	{
		// Each charter fare other than the Mos Le'Harmless ones is listed twice: the full fare,
		// and a half-price copy that also requires Cabin Fever. Keep the two in step.
		String mos = "3671 2931 0";
		Map<String, String[]> fullFares = new HashMap<>();
		Map<String, List<String[]>> halfFares = new HashMap<>();
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(
			Objects.requireNonNull(ShortestPathPlugin.class.getResourceAsStream("/transports/charter_ships.tsv")),
			StandardCharsets.UTF_8)))
		{
			String line;
			while ((line = reader.readLine()) != null)
			{
				line = line.trim();
				if (line.isEmpty() || line.startsWith("#"))
				{
					continue;
				}
				// Trimming drops an empty last column (Varbits)
				String[] cols = Arrays.copyOf(line.split("\t", -1), 9);
				assertTrue("expected 8 or 9 columns: " + line, cols[7] != null);
				if (cols[8] == null) cols[8] = "";
				if (cols[0].equals(mos) || cols[1].equals(mos))
				{
					continue;
				}
				String key = cols[0] + " -> " + cols[1] + " (" + cols[7] + ")";
				if (splitList(cols[4]).contains("Cabin Fever"))
				{
					halfFares.computeIfAbsent(key, k -> new ArrayList<>()).add(cols);
				}
				else
				{
					assertTrue("duplicate full fare " + key, fullFares.put(key, cols) == null);
				}
			}
		}

		assertEquals("every full fare needs a half fare", fullFares.keySet(), halfFares.keySet());
		for (Map.Entry<String, String[]> entry : fullFares.entrySet())
		{
			String key = entry.getKey();
			assertEquals("expected exactly one half fare for " + key, 1, halfFares.get(key).size());
			String[] full = entry.getValue();
			String[] half = halfFares.get(key).get(0);

			assertEquals("menu for " + key, full[2], half[2]);
			assertEquals("skills for " + key, full[5], half[5]);
			assertEquals("duration for " + key, full[6], half[6]);
			assertEquals("varbits for " + key, full[8], half[8]);

			Set<String> halfQuests = splitList(half[4]);
			Set<String> expectedQuests = splitList(full[4]);
			expectedQuests.add("Cabin Fever");
			assertEquals("quests for " + key, expectedQuests, halfQuests);

			Set<String> fullItems = splitList(full[3]);
			Set<String> halfItems = splitList(half[3]);
			int fullCoins = takeCoins(fullItems);
			int halfCoins = takeCoins(halfItems);
			assertEquals("coins for " + key, fullCoins / 2, halfCoins);
			assertEquals("fare for " + key + " must be even", 0, fullCoins % 2);
			assertEquals("other items for " + key, fullItems, halfItems);
		}
	}

	private static Set<String> splitList(String column)
	{
		Set<String> values = new LinkedHashSet<>();
		for (String value : column.split(";"))
		{
			if (!value.trim().isEmpty())
			{
				values.add(value.trim());
			}
		}
		return values;
	}

	/** Removes the COINS entry from the items and returns its amount. */
	private static int takeCoins(Set<String> items)
	{
		for (String item : items)
		{
			if (item.startsWith("COINS="))
			{
				items.remove(item);
				return Integer.parseInt(item.substring("COINS=".length()));
			}
		}
		throw new AssertionError("no COINS entry in " + items);
	}

	@Test
	public void testNumberOfGnomeGliders()
	{
		// All permutations of gnome glider transports are resolved from origins and
		// destinations
		int actualCount = 0;
		for (int origin : transports.keySet())
		{
			for (Transport transport : transports.get(origin))
			{
				if (TransportType.GNOME_GLIDER.equals(transport.getType()))
				{
					actualCount++;
				}
			}
		}
		/*
		 * Info:
		 * NB: Lemanto Andra (Digsite) can only be destination and not origin
		 * single_glider_origin_locations * (number_of_gnome_gliders - 1)
		 * 1 * 6 // Ta Quir Priw (Gnome Stronghold)
		 * + 3 * 6 // Gandius (Karamja)
		 * + 3 * 6 // Kar-Hewo (Al-Kharid)
		 * + 2 * 6 // Sindarpos (White Wolf Mountain)
		 * + 3 * 6 // Lemantolly Undri (Feldip Hills)
		 * + 3 * 6 // Ookookolly Undri (Ape Atoll)
		 * = 90
		 */
		assertEquals(90, actualCount);
	}

	@Test
	public void testNumberOfHotAirBalloons()
	{
		// All permutations of hot air balloon transports are resolved from origins and
		// destinations
		int actualCount = 0;
		for (int origin : transports.keySet())
		{
			for (Transport transport : transports.get(origin))
			{
				if (TransportType.HOT_AIR_BALLOON.equals(transport.getType()))
				{
					actualCount++;
				}
			}
		}
		/*
		 * Info:
		 * single_hot_air_balloon_origin_locations * (number_of_hot_air_balloons - 1)
		 * 6 * 5 // Entrana
		 * + 8 * 5 // Taverley
		 * + 8 * 5 // Crafting Guild
		 * + 8 * 5 // Varrock
		 * + 7 * 5 // Castle Wars
		 * + 8 * 5 // Grand Tree
		 * = 225
		 */
		assertEquals(225, actualCount);
	}

	@Test
	public void testNumberOfMagicMushtrees()
	{
		// All permutations of magic mushtree transports are resolved from origins and
		// destinations
		int actualCount = 0;
		for (int origin : transports.keySet())
		{
			for (Transport transport : transports.get(origin))
			{
				if (TransportType.MAGIC_MUSHTREE.equals(transport.getType()))
				{
					actualCount++;
				}
			}
		}
		/*
		 * Info:
		 * single_mushtree_origin_locations * (number_of_magic_mushtrees - 1)
		 * 2 * 3 // House on the Hill
		 * + 2 * 3 // Verdant Valley
		 * + 2 * 3 // Sticky Swamp
		 * + 2 * 3 // Mushroom Meadow
		 * = 24
		 */
		assertEquals(24, actualCount);
	}

	@Test
	public void testNumberOfQuetzals()
	{
		// All but 2 permutations of quetzal transports are resolved from origins and destinations
		int actualCount = 0;
		for (int origin : transports.keySet())
		{
			for (Transport transport : transports.get(origin))
			{
				if (TransportType.QUETZAL.equals(transport.getType()))
				{
					actualCount++;
				}
			}
		}
		/*
		 * Info:
		 * NB: Primio can only be used between Varrock and Civitas illa Fortis
		 * single_quetzal_origin_locations * (number_of_quetzals - 1) + 2
		 *   1 * 13 // Aldarin
		 * + 1 * 13 // Auburnvale
		 * + 1 * 13 // Civitas illa Fortis
		 * + 1 * 13 // Hunter Guild
		 * + 1 * 13 // Quetzacalli Gorge
		 * + 1 * 13 // Sunset Coast
		 * + 1 * 13 // Tal Teklan
		 * + 1 * 13 // The Teomat
		 * + 1 * 13 // Cam Torum entrance
		 * + 1 * 13 // Colossal Wyrm Remains
		 * + 1 * 13 // Fortis Colosseum
		 * + 1 * 13 // Kastori
		 * + 1 * 13 // Outer Fortis
		 * + 1 * 13 // Salvager Overlook
		 * = 182
		 */
		assertEquals(182, actualCount);
	}

	@Test
	public void testNumberOfQuetzalWhistles()
	{
		int actualCount = 0;
		int consumableCount = 0;
		for (int origin : transports.keySet())
		{
			for (Transport transport : transports.get(origin))
			{
				if (TransportType.QUETZAL_WHISTLE.equals(transport.getType()))
				{
					actualCount++;
					if (transport.isConsumable()) consumableCount++;
				}
			}
		}
		/*
		 * 8 always-available destinations (after Twilight's Promise)
		 * + 6 destinations requiring a built platform
		 * = 14 destinations, each with a charged and an infinite whistle variant
		 */
		assertEquals(28, actualCount);
		assertEquals(14, consumableCount);
	}

	@Test
	public void testNumberOfSpiritTrees()
	{
		// All permutations of spirit tree transports are resolved from origins and
		// destinations
		int actualCount = 0;
		for (int origin : transports.keySet())
		{
			for (Transport transport : transports.get(origin))
			{
				if (TransportType.SPIRIT_TREE.equals(transport.getType()))
				{
					actualCount++;
				}
			}
		}
		/*
		 * Info:
		 * single_tree_origin_locations * (number_of_spirit_trees - 1)
		 * 15 * 13 // Tree Gnome Village
		 * + 14 * 13 // Gnome Stronghold
		 * + 8 * 13 // Battlefield of Khazard
		 * + 8 * 13 // Grand Exchange
		 * + 8 * 13 // Feldip Hills
		 * + 7 * 13 // Prifddinas
		 * + 12 * 13 // Port Sarim
		 * + 12 * 13 // Etceteria
		 * + 12 * 13 // Brimhaven
		 * + 12 * 13 // Hosidius
		 * + 12 * 13 // Farming Guild
		 * + 1 * 13 // Player-owned house
		 * + 12 * 13 // Poison Waste
		 * + 9 * 13 // Laguna Aurorae
		 * = 1846
		 */
		assertEquals(1846, actualCount);
	}
}
