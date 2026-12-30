package shortestpath.transport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import net.runelite.api.Quest;
import net.runelite.api.Skill;
import org.junit.Assert;
import org.junit.Test;
import shortestpath.requirement.model.SkillLevels;
import shortestpath.Util;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.SplitFlagMap;
import shortestpath.requirement.TeleportRestriction;
import shortestpath.transport.parser.Tsv;

/**
 * Unit tests for validating transport data integrity.
 * These tests validate the consistency and correctness of transport data files.
 */
public class TransportDataLintTest
{
	/** An item name without ids would match nothing, so every transport that needs it would be unusable. */
	@Test
	public void everyItemVariationHasIds()
	{
		List<String> withoutIds = new ArrayList<>();
		Util.each("/item-variations.tsv", (line, cols) ->
		{
			if (cols.length < 2 || cols[1].isBlank())
			{
				withoutIds.add(cols[0]);
			}
		});
		Assert.assertEquals("item-variations.tsv rows without item ids", List.of(), withoutIds);
	}

	@Test
	public void ardougneLockedCrossingsUseTheirRequirements()
	{
		Map<Integer, Set<Transport>> transports = ResourceLoader.transports();
		int towerOutside = WorldPointUtil.packWorldPoint(2565, 3356, 0);
		int towerInside = WorldPointUtil.packWorldPoint(2564, 3356, 0);
		Assert.assertTrue(transports.get(towerOutside).stream().anyMatch(t ->
			t.getDestination() == towerInside && "Pick-lock Door 11723".equals(t.getObjectInfo())
				&& t.getSkillLevels().get(Skill.THIEVING) == 46 && t.getItemRequirements() == null));
		Assert.assertTrue(transports.get(towerInside).stream().anyMatch(t ->
			t.getDestination() == towerOutside && "Open Door 11723".equals(t.getObjectInfo())
				&& t.getSkillLevels().equals(SkillLevels.NONE)));

		int west = WorldPointUtil.packWorldPoint(2655, 9714, 0);
		int east = WorldPointUtil.packWorldPoint(2656, 9714, 0);
		Assert.assertTrue(transports.get(west).stream().anyMatch(t ->
			t.getDestination() == east && "Pick-lock Gate 11722".equals(t.getObjectInfo())
				&& t.getSkillLevels().get(Skill.THIEVING) == 31 && t.getItemRequirements() == null));
		Assert.assertTrue(transports.get(east).stream().anyMatch(t ->
			t.getDestination() == west && "Open Gate 11722".equals(t.getObjectInfo())
				&& t.getSkillLevels().equals(SkillLevels.NONE)));

		int sewerEntrance = WorldPointUtil.packWorldPoint(2631, 9694, 0);
		int manhole = WorldPointUtil.packWorldPoint(2632, 3295, 0);
		Assert.assertTrue(transports.get(manhole).stream().anyMatch(t ->
			t.getDestination() == sewerEntrance && t.getSkillLevels().equals(SkillLevels.NONE)));

		for (int y : new int[]{9663, 9664})
		{
			int origin = WorldPointUtil.packWorldPoint(2665, y, 0);
			int destination = WorldPointUtil.packWorldPoint(2665, y == 9663 ? 9664 : 9663, 0);
			Assert.assertTrue(transports.get(origin).stream().anyMatch(t ->
				t.getDestination() == destination && t.getQuests().equals(Set.of(Quest.RATCATCHERS))));
		}
	}

	@Test
	public void ardeaglaisDoorsRequireTheUnlockedCathedral()
	{
		Map<Integer, Set<Transport>> transports = ResourceLoader.transports();
		for (int y : new int[]{2215, 2216})
		{
			for (int x : new int[]{2541, 2542})
			{
				int origin = WorldPointUtil.packWorldPoint(x, y, 0);
				int destination = WorldPointUtil.packWorldPoint(x == 2541 ? 2542 : 2541, y, 0);
				Transport door = transports.getOrDefault(origin, Set.of()).stream()
					.filter(transport -> transport.getDestination() == destination)
					.findFirst().orElseThrow();
				Assert.assertEquals(1, door.getVarRequirements().size());
				var unlock = door.getVarRequirements().iterator().next();
				Assert.assertFalse(unlock.check(Map.of(15767, 0), 0));
				Assert.assertTrue(unlock.check(Map.of(15767, 1), 0));
			}
		}
	}

	@Test
	public void dailyDesertAmuletTeleportsNeedTheirDiaryAndUnusedCharge()
	{
		for (int tier : new int[]{2, 3})
		{
			Transport teleport = ResourceLoader.transports().values().stream()
				.flatMap(Set::stream)
				.filter(t -> ("Desert amulet " + tier + ": Teleport").equals(t.getDisplayInfo()))
				.findFirst().orElseThrow();
			int diary = tier == 2 ? 4484 : 4485;
			Assert.assertTrue(teleport.getVarRequirements().stream()
				.allMatch(requirement -> requirement.check(Map.of(diary, 1, 4558, 0), 0)));
			for (Map<Integer, Integer> blocked : List.of(
				Map.of(diary, 0, 4558, 0), Map.of(diary, 1, 4558, 1)))
			{
				Assert.assertFalse(teleport.getVarRequirements().stream()
					.allMatch(requirement -> requirement.check(blocked, 0)));
			}
			for (int itemTier : new int[]{1, 2, 3, 4})
			{
				Assert.assertEquals("each row accepts only its amulet", tier == itemTier,
					teleport.getItemRequirements().isSatisfiedBy(
						Map.of(13132 + itemTier, 1), Map.of(), Integer.MAX_VALUE, Set.of()));
			}
		}
	}

	@Test
	public void corpTeleportsAndWildernessEntranceUseTheSameCave()
	{
		int landing = WorldPointUtil.packWorldPoint(2964, 4382, 2);
		int wilderness = WorldPointUtil.packWorldPoint(3206, 3681, 0);
		Map<Integer, Set<Transport>> transports = ResourceLoader.transports();
		int teleports = 0;
		for (Set<Transport> set : transports.values())
		{
			for (Transport transport : set)
			{
				if (transport.getDisplayInfo() != null && transport.getDisplayInfo().endsWith("Corporeal Beast"))
				{
					Assert.assertEquals(transport.getDisplayInfo(), landing, transport.getDestination());
					teleports++;
				}
			}
		}
		Assert.assertEquals(3, teleports);
		Assert.assertTrue(transports.getOrDefault(landing, Set.of()).stream()
			.anyMatch(transport -> transport.getDestination() == wilderness));
		Assert.assertTrue(transports.getOrDefault(wilderness, Set.of()).stream()
			.anyMatch(transport -> transport.getDestination() == landing));
	}

	@Test
	public void testNoDuplicateOriginDestinationPairs()
	{
		// Load all transport data from resources
		HashMap<Integer, Set<Transport>> transports = ResourceLoader.transports();

		// Track all origin-destination-type combinations to check for exact duplicates
		Set<String> transportSignatures = new HashSet<>();
		Map<String, String> duplicateInfo = new HashMap<>();
		List<String> duplicatesFound = new ArrayList<>();

		for (Map.Entry<Integer, Set<Transport>> entry : transports.entrySet())
		{
			int origin = entry.getKey();
			Set<Transport> transportSet = entry.getValue();

			for (Transport transport : transportSet)
			{
				int destination = transport.getDestination();

				// Create a comprehensive signature that includes all transport properties
				// This helps distinguish between legitimate different transport variants vs
				// true duplicates
				// ObjectInfo is critical for distinguishing fairy rings with different item
				// requirements
				// (e.g., dramen staff vs lunar staff are represented by different objectIDs in
				// objectInfo)
				// The display info is there of the one edge case in the fairy ring system.
				// There are two options to go to Zanaris, one is with the code `B K S` and the
				// other is with the `zanaris` option.
				// only the display info is different between those two options so we need to
				// include it in the signature.
				String signature = String.format(
					"%s -> %s [%s] '%s' Consumable:%s Items:%s Quests:%s VarRequirements:%s ObjectInfo:%s",
					WorldPointUtil.unpackWorldX(origin) + " " + WorldPointUtil.unpackWorldY(origin) + " "
						+ WorldPointUtil.unpackWorldPlane(origin),
					WorldPointUtil.unpackWorldX(destination) + " " + WorldPointUtil.unpackWorldY(destination) + " "
						+ WorldPointUtil.unpackWorldPlane(destination),
					transport.getType(),
					transport.getDisplayInfo() != null ? transport.getDisplayInfo() : "",
					transport.isConsumable(),
					transport.getItemRequirements() != null ? transport.getItemRequirements().toString() : "none",
					transport.getQuests().toString(),
					transport.getVarRequirements().toString(),
					transport.getObjectInfo() != null ? transport.getObjectInfo() : "none");

				// Check if this exact transport signature already exists
				if (transportSignatures.contains(signature))
				{
					String existingInfo = duplicateInfo.get(signature);
					String newInfo = String.format("MaxWilderness: %d, Skills: %s",
						transport.getMaxWildernessLevel(),
						Arrays.toString(TransportCells.levels(transport.getSkillLevels())));

					duplicatesFound.add(String.format("Exact duplicate transport: %s\n" +
							"First occurrence: %s\n" +
							"Duplicate occurrence: %s\n",
						signature, existingInfo, newInfo));
				}
				else
				{
					// Add this signature to our tracking set
					transportSignatures.add(signature);

					// Store information about this transport for error reporting
					String info = String.format("MaxWilderness: %d, Skills: %s",
						transport.getMaxWildernessLevel(),
						Arrays.toString(TransportCells.levels(transport.getSkillLevels())));
					duplicateInfo.put(signature, info);
				}
			}
		}

		// Report results
		if (!duplicatesFound.isEmpty())
		{
			StringBuilder message = new StringBuilder();
			message.append(String.format("Found %d duplicate transport entries in the data files:\n\n",
				duplicatesFound.size()));
			for (String duplicate : duplicatesFound)
			{
				message.append(duplicate).append("\n");
			}
			Assert.fail(message.toString());
		}

		// If we get here, no exact duplicates were found
		System.out.printf("Successfully validated %d unique transport signatures across all transport data files.\n",
			transportSignatures.size());
	}

	/**
	 * Every transport must land the player on a walkable tile, or on the origin of another transport
	 * (a chain such as stepping stones, or a step-off row from a blocked landing tile). A
	 * blocked destination with an open neighbour is not enough: it is almost always the object's own
	 * tile instead of the tile the game places the player on. Seasonal transports are not checked.
	 */
	@Test
	public void testEveryTransportDestinationCanBeWalkedAwayFrom()
	{
		CollisionMap map = new CollisionMap(SplitFlagMap.fromResources());
		HashMap<Integer, Set<Transport>> transports = ResourceLoader.transports();
		Set<String> stranded = new TreeSet<>();
		for (Set<Transport> set : transports.values())
		{
			for (Transport transport : set)
			{
				int destination = transport.getDestination();
				if (TransportType.SEASONAL_TRANSPORTS.equals(transport.getType())
					|| canEscape(map, transports, destination))
				{
					continue;
				}
				stranded.add(String.format("%d %d %d  %s  %s",
					WorldPointUtil.unpackWorldX(destination), WorldPointUtil.unpackWorldY(destination),
					WorldPointUtil.unpackWorldPlane(destination), transport.getType(),
					transport.getObjectInfo() != null && !transport.getObjectInfo().isEmpty()
						? transport.getObjectInfo() : Objects.toString(transport.getDisplayInfo(), "")));
			}
		}
		if (!stranded.isEmpty())
		{
			Assert.fail(String.format("%d transport destinations are blocked and no transport leaves them:%n%s",
				stranded.size(), String.join(System.lineSeparator(), stranded)));
		}
	}

	/**
	 * A concrete origin must be walkable or be the exact destination of another transport.
	 * Global teleports have no concrete origin and are excluded.
	 */
	@Test
	public void testEveryTransportOriginCanBeApproached()
	{
		CollisionMap map = new CollisionMap(SplitFlagMap.fromResources());
		Map<Integer, Set<Transport>> transports = ResourceLoader.transports();
		Set<Integer> arrivals = new HashSet<>();
		for (Set<Transport> set : transports.values())
		{
			for (Transport transport : set)
			{
				arrivals.add(transport.getDestination());
			}
		}

		Set<String> inaccessible = new TreeSet<>();
		for (Map.Entry<Integer, Set<Transport>> entry : transports.entrySet())
		{
			int origin = entry.getKey();
			if (origin == Transport.UNDEFINED_ORIGIN || canApproach(map, arrivals, origin))
			{
				continue;
			}
			for (Transport transport : entry.getValue())
			{
				inaccessible.add(String.format("%d %d %d  %s  %s",
					WorldPointUtil.unpackWorldX(origin), WorldPointUtil.unpackWorldY(origin),
					WorldPointUtil.unpackWorldPlane(origin), transport.getType(), transport.getObjectInfo()));
			}
		}
		Assert.assertTrue(String.format("%d transport origins cannot be approached:%n%s",
			inaccessible.size(), String.join(System.lineSeparator(), inaccessible)), inaccessible.isEmpty());
	}

	@Test
	public void blockedOriginRequiresAnExactArrival()
	{
		CollisionMap map = org.mockito.Mockito.mock(CollisionMap.class);
		org.mockito.Mockito.when(map.isBlocked(2791, 2937, 0)).thenReturn(true);
		int origin = WorldPointUtil.packWorldPoint(2791, 2937, 0);
		Set<Integer> arrivals = new HashSet<>();
		Assert.assertFalse(canApproach(map, arrivals, origin));
		arrivals.add(WorldPointUtil.packWorldPoint(2790, 2937, 0));
		Assert.assertFalse(canApproach(map, arrivals, origin));
		arrivals.add(origin);
		Assert.assertTrue(canApproach(map, arrivals, origin));
		Assert.assertTrue(canApproach(map, arrivals, WorldPointUtil.packWorldPoint(2792, 2937, 0)));
	}

	private static boolean canApproach(CollisionMap map, Set<Integer> arrivals, int origin)
	{
		int x = WorldPointUtil.unpackWorldX(origin);
		int y = WorldPointUtil.unpackWorldY(origin);
		int z = WorldPointUtil.unpackWorldPlane(origin);
		return !map.isBlocked(x, y, z) || arrivals.contains(origin);
	}

	private static boolean canEscape(CollisionMap map, Map<Integer, Set<Transport>> transports, int destination)
	{
		return destination == WorldPointUtil.UNDEFINED || transports.containsKey(destination)
			|| !map.isBlocked(WorldPointUtil.unpackWorldX(destination), WorldPointUtil.unpackWorldY(destination),
				WorldPointUtil.unpackWorldPlane(destination));
	}

	/**
	 * Validates the generated teleport restriction family map against
	 * {@code teleportation_items.tsv}: every numeric id referenced by an Items
	 * cell belongs to exactly one family, every map member id exists in the
	 * TSV, family names are non-empty and unique, and every member id carries
	 * a non-empty display label. The map is generated — after changing an
	 * {@code Items} cell in {@code teleportation_items.tsv}, regenerate it
	 * with {@code python3 scripts/generate_teleport_restrictions.py} and
	 * commit the result.
	 */
	@Test
	public void testTeleportRestrictionFamilyMap() throws IOException
	{
		List<TeleportRestriction.Family> families = TeleportRestriction.loadFamilies();
		Assert.assertFalse("teleport_restrictions.tsv should contain at least one family", families.isEmpty());

		// Collect the raw numeric item ids referenced by the source TSV's Items
		// cells (UNLOCK_* tokens are unlock requirements, not item ids)
		List<Map<String, String>> records = ResourceLoader.teleportationItemRecords();

		Set<Integer> tsvItemIds = new HashSet<>();
		for (Map<String, String> record : records)
		{
			String items = record.get("Items");
			if (items == null || items.isEmpty())
			{
				continue;
			}
			String normalized = items.replace(" ", "").replace("&&", "&").replace("||", "|").toUpperCase();
			for (String andPart : normalized.split("&"))
			{
				for (String orPart : andPart.split("\\|"))
				{
					if (orPart.isEmpty() || orPart.startsWith("UNLOCK_"))
					{
						continue;
					}
					String name = orPart.split("=", 2)[0];
					if (name.chars().allMatch(Character::isDigit))
					{
						tsvItemIds.add(Integer.parseInt(name));
					}
				}
			}
		}
		Assert.assertFalse("teleportation_items.tsv should reference item ids", tsvItemIds.isEmpty());

		// Every TSV id must belong to exactly one family (the member sets form a
		// partition); family names must be non-empty and unique; every member id
		// must carry a non-empty label whose key is a member id
		Set<String> familyNames = new HashSet<>();
		Map<Integer, String> idOwner = new HashMap<>();
		List<String> duplicates = new ArrayList<>();
		for (TeleportRestriction.Family family : families)
		{
			Assert.assertFalse("family name must not be empty", family.name().isBlank());
			Assert.assertTrue("family name is a display label, not an authoring note (<= 80 chars): "
				+ family.name(), family.name().length() <= 80);
			Assert.assertTrue("duplicate family name: " + family.name(), familyNames.add(family.name()));
			Assert.assertFalse("family '" + family.name() + "' must have member ids",
				family.memberItemIds().isEmpty());
			Assert.assertTrue("displayItemId must be a member id in family '" + family.name() + "'",
				family.memberItemIds().contains(family.displayItemId()));

			for (int id : family.memberItemIds())
			{
				Assert.assertTrue("member ids must be positive item ids", id > 0);
				String label = family.memberLabels().get(id);
				Assert.assertNotNull("member id " + id + " in family '" + family.name()
					+ "' has no memberLabels entry", label);
				Assert.assertFalse("member id " + id + " in family '" + family.name()
					+ "' has an empty memberLabels entry", label.isEmpty());
				if (idOwner.put(id, family.name()) != null)
				{
					duplicates.add(id + " in '" + idOwner.get(id) + "' and '" + family.name() + "'");
				}
			}

			for (int labelKey : family.memberLabels().keySet())
			{
				Assert.assertTrue("memberLabels key " + labelKey + " is not a member id of family '"
					+ family.name() + "'", family.memberItemIds().contains(labelKey));
			}
		}
		Assert.assertTrue("item ids must belong to exactly one family: " + duplicates,
			duplicates.isEmpty());

		Set<Integer> mapItemIds = idOwner.keySet();
		Set<Integer> missingFromMap = new HashSet<>(tsvItemIds);
		missingFromMap.removeAll(mapItemIds);
		Assert.assertTrue("Items-cell ids missing from the family map: " + missingFromMap
			+ " — regenerate it with `python3 scripts/generate_teleport_restrictions.py`"
			+ " and commit teleport_restrictions.tsv",
			missingFromMap.isEmpty());

		Set<Integer> missingFromTsv = new HashSet<>(mapItemIds);
		missingFromTsv.removeAll(tsvItemIds);
		Assert.assertTrue("family map member ids not found in teleportation_items.tsv: " + missingFromTsv
			+ " — regenerate teleport_restrictions.tsv with"
			+ " `python3 scripts/generate_teleport_restrictions.py`",
			missingFromTsv.isEmpty());

		System.out.printf("Validated %d teleport restriction families covering %d item ids.\n",
			families.size(), mapItemIds.size());
	}

	/**
	 * Asserts every {@code teleportation_items.tsv} row serving a restriction
	 * family (its {@code Items} cell contributes a member item id) carries a
	 * {@code Display info} cell usable as the destination-option checkbox
	 * text: non-blank, and with a non-blank tail when the cell uses the
	 * {@code "<item>: <destination>"} form. Within each family, rows sharing
	 * a destination must share one label — a second label for the same tile
	 * silently loses to first-wins in option derivation, while same-label
	 * rows covering multiple tiles are the intended grouping mechanism (one
	 * in-game teleport name, several arrivals). Pins the Ardougne-cloaks,
	 * Teleport-to-house and Skills-necklace option counts plus the Farming
	 * Guild group's two-tile expansion.
	 */
	@Test
	public void testRestrictionServingRowLabels() throws IOException
	{
		List<TeleportRestriction.Family> families = TeleportRestriction.loadFamilies();
		Assert.assertFalse("teleport_restrictions.tsv should contain at least one family",
			families.isEmpty());

		// member id -> owning family name, first-wins like the production
		// serving rule
		Map<Integer, String> memberToFamily = new HashMap<>();
		for (TeleportRestriction.Family family : families)
		{
			for (int member : family.memberItemIds())
			{
				memberToFamily.putIfAbsent(member, family.name());
			}
		}

		List<Map<String, String>> records = ResourceLoader.teleportationItemRecords();

		List<String> violations = new ArrayList<>();
		// family name -> destination cell -> option label its rows carry
		Map<String, Map<String, String>> servedLabels = new HashMap<>();
		int servingRows = 0;
		for (Map<String, String> record : records)
		{
			String items = record.get("Items");
			if (items == null || items.isEmpty())
			{
				continue;
			}
			Set<String> served = new HashSet<>();
			String normalized = items.replace(" ", "").replace("&&", "&").replace("||", "|")
				.toUpperCase();
			for (String andPart : normalized.split("&"))
			{
				for (String orPart : andPart.split("\\|"))
				{
					if (orPart.isEmpty() || orPart.startsWith("UNLOCK_"))
					{
						continue;
					}
					String name = orPart.split("=", 2)[0];
					if (!name.isEmpty() && name.chars().allMatch(Character::isDigit)
						&& memberToFamily.containsKey(Integer.parseInt(name)))
					{
						served.add(memberToFamily.get(Integer.parseInt(name)));
					}
				}
			}
			if (served.isEmpty())
			{
				continue;
			}
			servingRows++;
			String displayInfo = record.get("Display info");
			String trimmed = displayInfo == null ? "" : displayInfo.trim();
			String label = null;
			if (trimmed.isEmpty())
			{
				violations.add("blank Display info on family-serving row to '"
					+ record.get("Destination") + "'");
			}
			else
			{
				int colon = trimmed.indexOf(':');
				String tail = colon >= 0 ? trimmed.substring(colon + 1).trim() : trimmed;
				if (tail.isEmpty())
				{
					violations.add("blank label tail after ':' on family-serving row '"
						+ trimmed + "'");
				}
				else
				{
					label = tail;
				}
			}
			// A boat tablet goes to wherever the boat is: it offers no destination option
			if (label == null || record.get("Destination") == null || record.get("Destination").isBlank())
			{
				continue;
			}
			for (String family : served)
			{
				Map<String, String> byDest =
					servedLabels.computeIfAbsent(family, k -> new HashMap<>());
				String previous = byDest.putIfAbsent(record.get("Destination"), label);
				if (previous != null && !previous.equals(label))
				{
					violations.add("family '" + family + "' destination '"
						+ record.get("Destination") + "' carries two labels ('" + previous
						+ "' vs '" + label + "') — a tile must belong to exactly one option");
				}
			}
		}
		Assert.assertTrue("expected family-serving rows in teleportation_items.tsv", servingRows > 0);
		Assert.assertTrue("unusable family-serving row labels:\n" + String.join("\n", violations),
			violations.isEmpty());

		// Every family with a row to a fixed destination offers it as an option
		for (TeleportRestriction.Family family : families)
		{
			Assert.assertFalse("family '" + family.name()
				+ "' should expose at least one destination option",
				servedLabels.containsKey(family.name()) && family.options().isEmpty());
		}

		// Concrete drift tripwires — the pinned cases the option UI relies
		// on: the cloaks serve the monastery and farm entries; the house
		// tablet's varbit-gated portal towns collapse to one "Outside the
		// house" option next to "Inside the house"; the skills necklace's
		// gated Farming Guild arrivals collapse to one "Farming Guild"
		// option covering both tiles while the other guilds stay distinct.
		TeleportRestriction.Family ardougne = families.stream()
			.filter(f -> f.name().equals("Ardougne cloaks"))
			.findFirst()
			.orElseThrow(() -> new AssertionError("Ardougne cloaks family missing"));
		Assert.assertEquals("Ardougne cloaks should expose the monastery and farm options",
			2, ardougne.options().size());

		TeleportRestriction.Family house = families.stream()
			.filter(f -> f.name().equals("Teleport to house"))
			.findFirst()
			.orElseThrow(() -> new AssertionError("Teleport to house family missing"));
		Assert.assertEquals("Teleport to house should expose Inside/Outside the house only",
			2, house.options().size());

		TeleportRestriction.Family necklace = families.stream()
			.filter(f -> f.name().equals("Skills necklace (1-6)"))
			.findFirst()
			.orElseThrow(() -> new AssertionError("Skills necklace family missing"));
		Assert.assertEquals("Skills necklace should expose its six menu destinations",
			6, necklace.options().size());
		Assert.assertTrue("Farming Guild must be one option",
			necklace.options().containsValue("Farming Guild"));

		// The Farming Guild option covers both gated arrivals: expanding a
		// record on the canonical destination yields both tiles.
		int outside = WorldPointUtil.packWorldPoint(1248, 3719, 0);
		int inside = WorldPointUtil.packWorldPoint(1248, 3725, 0);
		Assert.assertEquals("the Farming Guild option covers both its tiles",
			Set.of(outside, inside),
			TeleportRestriction.expandOptionDests(Map.of(11105, Set.of(outside))).get(11105));

		System.out.printf("Validated %d family-serving rows; every destination belongs to "
			+ "exactly one option within all %d families.\n", servingRows, families.size());
	}

	/**
	 * Asserts every {@code Master scroll book: } row in {@code teleportation_items.tsv} has a key in
	 * {@code spell-widget-ids.tsv}, and every overlay key has a row. The overlay only covers
	 * master scroll book entries; scrolls outside the book need no overlay entry.
	 */
	@Test
	public void testScrollBookOverlayMatchesTsv() throws IOException
	{
		List<Map<String, String>> records = ResourceLoader.teleportationItemRecords();

		Set<String> tsvDisplayInfo = new HashSet<>();
		for (Map<String, String> record : records)
		{
			String displayInfo = record.get("Display info");
			if (displayInfo != null && displayInfo.trim().startsWith("Master scroll book: "))
			{
				tsvDisplayInfo.add(displayInfo.trim());
			}
		}
		Assert.assertFalse("teleportation_items.tsv should contain master scroll book rows",
			tsvDisplayInfo.isEmpty());

		Set<String> overlayDisplayInfo = new HashSet<>();
		Util.each("/spell-widget-ids.tsv", (line, c) ->
		{
			if (c[0].startsWith("Master scroll book: "))
			{
				overlayDisplayInfo.add(c[0]);
			}
		});

		Set<String> missingFromOverlay = new HashSet<>(tsvDisplayInfo);
		missingFromOverlay.removeAll(overlayDisplayInfo);
		Assert.assertTrue("master scroll book Display info missing from HighlightOverlay: "
			+ missingFromOverlay, missingFromOverlay.isEmpty());

		Set<String> missingFromTsv = new HashSet<>(overlayDisplayInfo);
		missingFromTsv.removeAll(tsvDisplayInfo);
		Assert.assertTrue("HighlightOverlay Display info not found in teleportation_items.tsv: "
			+ missingFromTsv, missingFromTsv.isEmpty());

		System.out.printf("Validated %d master scroll book overlay entries.\n", tsvDisplayInfo.size());
	}

	/**
	 * Asserts every teleport spell's Display info has a row in {@code spell-widget-ids.tsv}, and
	 * every row there is used by a spell. {@code HighlightOverlay} skips a spell it cannot
	 * find without warning, so a missing or misspelled row only shows up as a missing highlight.
	 * Spellbook Swap twins ({@code Spellbook Swap (Book): Spell}) highlight the Spellbook Swap
	 * spell itself, the same way the overlay looks them up.
	 */
	@Test
	public void testSpellbookOverlayMatchesSpellTransports() throws IOException
	{
		Set<String> widgetDisplayInfo = new TreeSet<>();
		Util.each("/spell-widget-ids.tsv", (line, c) ->
		{
			if (!c[0].startsWith("Master scroll book: "))
			{
				widgetDisplayInfo.add(c[0]);
			}
		});
		Assert.assertFalse("spell-widget-ids.tsv should contain rows", widgetDisplayInfo.isEmpty());

		Set<String> spellDisplayInfo = new TreeSet<>();
		for (Set<Transport> set : ResourceLoader.transports().values())
		{
			for (Transport transport : set)
			{
				if (!TransportType.TELEPORTATION_SPELL.equals(transport.getType())
					&& !TransportType.TELEPORTATION_SPELL_HOME.equals(transport.getType()))
				{
					continue;
				}
				String displayInfo = transport.getDisplayInfo();
				if (displayInfo == null)
				{
					continue;
				}
				// Mirrors HighlightOverlay: a swapped spell highlights Spellbook Swap.
				if (displayInfo.startsWith("Spellbook Swap ("))
				{
					displayInfo = "Spellbook Swap";
				}
				spellDisplayInfo.add(displayInfo);
			}
		}
		Assert.assertFalse("spell transports should contain rows", spellDisplayInfo.isEmpty());

		Set<String> missingFromWidgets = new TreeSet<>(spellDisplayInfo);
		missingFromWidgets.removeAll(widgetDisplayInfo);
		Assert.assertTrue("spell Display info missing from spell-widget-ids.tsv: "
			+ missingFromWidgets, missingFromWidgets.isEmpty());

		Set<String> unusedWidgets = new TreeSet<>(widgetDisplayInfo);
		unusedWidgets.removeAll(spellDisplayInfo);
		Assert.assertTrue("spell-widget-ids.tsv rows not used by any spell transport: "
			+ unusedWidgets, unusedWidgets.isEmpty());

		System.out.printf("Validated %d spellbook overlay entries.\n", widgetDisplayInfo.size());
	}

	/**
	 * The balloon log-basket unlock is destination-keyed relief: the shared
	 * basket storage is invisible to the client, so a trip is satisfied by a
	 * carried log OR the declared unlock. That places hard constraints on where
	 * {@code UNLOCK_BALLOON_LOG_BASKET} may appear in
	 * {@code hot_air_balloons.tsv}:
	 * <ul>
	 * <li>exactly six destination-side rows (blank origin field) carry
	 * {@code <logId>=1|UNLOCK_BALLOON_LOG_BASKET=1} in the Items column;</li>
	 * <li>the token only ever appears as a {@code |}-OR-branch operand — never
	 * {@code &}-ANDed (an ANDed token would gate the route behind the toggle
	 * even for players carrying logs) and never as the sole content of an
	 * Items cell;</li>
	 * <li>every {@code Use Basket} departure row (non-blank origin) keeps an
	 * EMPTY Items cell — departure rows permute to every destination, so an
	 * origin-side requirement would charge the wrong log type.</li>
	 * </ul>
	 * Scope limit: the no-AND/no-pure-cell prohibition is specific to this
	 * token; other TSVs legitimately use ANDed or standalone unlock cells
	 * (e.g. {@code 13393=1&UNLOCK_XERICS_HONOUR=1}).
	 */
	@Test
	public void testBalloonLogBasketUnlockPlacement() throws IOException
	{
		String tsv = new String(
			Objects.requireNonNull(
				TransportDataLintTest.class.getResourceAsStream("/transports/hot_air_balloons.tsv")).readAllBytes(),
			StandardCharsets.UTF_8);

		int unlockRows = 0;
		int departureRows = 0;
		List<String> violations = new ArrayList<>();
		int lineNo = 0;
		for (String line : tsv.split("\n"))
		{
			lineNo++;
			if (line.startsWith("#"))
			{
				continue;
			}
			String[] fields = line.split("\t", -1);
			String origin = fields[0].trim();
			String items = fields.length > 3 ? fields[3].trim() : "";
			boolean lineHasToken = line.contains("UNLOCK_BALLOON_LOG_BASKET");

			if (!origin.isEmpty())
			{
				// Departure row: origin-keyed permutation rows must not carry
				// an Items requirement at all.
				departureRows++;
				if (fields.length <= 2 || !fields[2].contains("Use Basket"))
				{
					violations.add("line " + lineNo
						+ ": non-blank-origin row is not a 'Use Basket' departure: " + line);
				}
				if (!items.isEmpty())
				{
					violations.add("line " + lineNo + ": departure row carries Items '" + items
						+ "' — destination-keyed consumption requires empty Items on origin rows");
				}
				continue;
			}

			if (lineHasToken && !items.contains("UNLOCK_BALLOON_LOG_BASKET"))
			{
				violations.add("line " + lineNo
					+ ": UNLOCK_BALLOON_LOG_BASKET appears outside the Items column: " + line);
			}
			if (!items.contains("UNLOCK_BALLOON_LOG_BASKET"))
			{
				continue;
			}
			unlockRows++;

			String[] orBranches = items.split("\\|");
			if (orBranches.length < 2)
			{
				violations.add("line " + lineNo + ": Items cell is pure-unlock '" + items
					+ "' — the unlock must relieve a log requirement, not stand alone");
			}
			for (String branch : orBranches)
			{
				if (branch.contains("UNLOCK_BALLOON_LOG_BASKET")
					&& !branch.trim().equals("UNLOCK_BALLOON_LOG_BASKET=1"))
				{
					violations.add("line " + lineNo + ": UNLOCK_BALLOON_LOG_BASKET must be a "
						+ "standalone |-OR-branch operand, never &-ANDed: '" + items + "'");
				}
			}
		}

		Assert.assertEquals("expected exactly 6 destination-side rows carrying "
			+ "UNLOCK_BALLOON_LOG_BASKET (Entrana, Taverley, Crafting Guild, Varrock, "
			+ "Castle Wars, Grand Tree)", 6, unlockRows);
		Assert.assertTrue("hot_air_balloons.tsv should contain 'Use Basket' departure rows",
			departureRows > 0);
		Assert.assertTrue("balloon unlock placement violations:\n" + String.join("\n", violations),
			violations.isEmpty());

		System.out.printf("Validated %d balloon unlock relief rows across %d departure rows.\n",
			unlockRows, departureRows);
	}

	/**
	 * The loader skips a record whose Transport construction throws
	 * IllegalArgumentException (for example an unknown UNLOCK_* name, a
	 * quantity other than =1, or a non-numeric coordinate) with a log warning
	 * only. This test turns such a skip in the bundled data into a failure, so
	 * a typo in a TSV row cannot silently drop a route.
	 */
	@Test
	public void everyBundledRecordBuildsATransport() throws IOException
	{
		List<String> dropped = new ArrayList<>();
		int built = 0;
		for (TransportType type : TransportType.values())
		{
			if (type.getResourcePath() == null)
			{
				continue;
			}
			// A type may list several files, comma-separated.
			for (String path : type.getResourcePath().split(","))
			{
				String tsv = new String(
					Objects.requireNonNull(
						TransportDataLintTest.class.getResourceAsStream(path), path).readAllBytes(),
					StandardCharsets.UTF_8);
				for (Map<String, String> record : Tsv.rows(tsv))
				{
					try
					{
						Transport.parse(record, type);
						built++;
					}
					catch (IllegalArgumentException e)
					{
						dropped.add(path + " (" + record.get("Origin") + " -> "
							+ record.get("Destination") + "): " + e.getMessage());
					}
				}
			}
		}

		Assert.assertTrue("bundled records the loader would skip as malformed:\n"
			+ String.join("\n", dropped), dropped.isEmpty());
		Assert.assertTrue("expected the bundled data to build transports", built > 0);
	}
}
