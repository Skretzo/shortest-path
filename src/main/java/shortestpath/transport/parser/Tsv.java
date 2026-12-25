package shortestpath.transport.parser;

import java.util.*;

import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import shortestpath.*;
import shortestpath.requirement.model.*;
import shortestpath.transport.Transport;

/**
 * The grammar of the bundled TSVs with a header line: {@link #rows} reads a file, the other methods its typed cells.
 * An absent or empty cell requires nothing.
 */
@Slf4j
public final class Tsv
{
	private static final List<String> TRAILING_LEVELS = List.of("total", "combat", "quest", "music");
	/** Coins carried or in the bank, as a shipwright takes them: the one item paid from the bank. */
	private static final String BANK_COINS = "BANK_COINS=";

	private Tsv()
	{
	}

	/**
	 * Each data line as its cells by column name; a line with fewer cells than the header lacks the last columns.
	 * The first line is the header, optionally starting with {@code #}. Other lines that are blank or start with
	 * {@code #} are skipped.
	 */
	public static List<Map<String, String>> rows(String contents)
	{
		List<Map<String, String>> rows = new ArrayList<>();
		String[] headers = null;
		for (String line : contents.split("\\R"))
		{
			if (headers == null)
			{
				headers = line.replaceFirst("^# ?", "").split("\t");
			}
			else if (!line.startsWith("#") && !line.isBlank())
			{
				String[] cells = line.split("\t", -1);
				Map<String, String> row = new HashMap<>();
				for (int i = 0; i < Math.min(headers.length, cells.length); i++)
				{
					row.put(headers[i].trim(), cells[i]);
				}
				rows.add(row);
			}
		}
		return rows;
	}

	/** {@code x y plane}, packed; empty stands for every tile of a permutation, as for fairy rings. */
	public static int worldPoint(String cell)
	{
		if (cell == null)
		{
			return Transport.UNDEFINED_ORIGIN;
		}
		String[] parts = cell.trim().split(" ");
		return parts.length == 3 ? WorldPointUtil.packWorldPoint(
			Integer.parseInt(parts[0]),
			Integer.parseInt(parts[1]),
			Integer.parseInt(parts[2])) : Transport.LOCATION_PERMUTATION;
	}

	/** Quest names separated by semicolons, as {@code Dragon Slayer I;Recipe for Disaster}. */
	public static Set<Quest> quests(String cell)
	{
		if (cell == null || cell.isEmpty())
		{
			return Set.of();
		}
		List<String> names = Arrays.asList(cell.split(";"));
		Set<Quest> quests = EnumSet.noneOf(Quest.class);
		for (Quest quest : Quest.values())
		{
			if (names.contains(quest.getName()))
			{
				quests.add(quest);
			}
		}
		return quests;
	}

	/**
	 * {@code level skillName} separated by semicolons, as {@code 70 Agility;50 Strength}. The level {@code Max} is the
	 * skill's maximum supported value.
	 */
	public static SkillLevels skills(String cell)
	{
		if (cell == null || cell.isEmpty())
		{
			return SkillLevels.NONE;
		}
		int[] levels = new int[SkillLevels.LENGTH];
		try
		{
			for (String requirement : cell.split(";"))
			{
				if (requirement.isEmpty())
				{
					continue;
				}
				String[] levelAndSkill = requirement.split(" ");
				if (levelAndSkill.length != 2)
				{
					log.error("Invalid level and skill: '{}'", requirement);
					continue;
				}
				int level = "Max".equals(levelAndSkill[0]) ? SkillLevels.MAX_LEVEL : Integer.parseInt(levelAndSkill[0]);
				for (Skill skill : Skill.values())
				{
					if (skill.getName().equals(levelAndSkill[1]))
					{
						levels[skill.ordinal()] = level;
					}
				}
				for (int i = 0; i < TRAILING_LEVELS.size(); i++)
				{
					if (levelAndSkill[1].toLowerCase().startsWith(TRAILING_LEVELS.get(i)))
					{
						levels[SkillLevels.TOTAL_LEVEL_INDEX + i] = level;
					}
				}
			}
		}
		catch (NumberFormatException e)
		{
			log.error("Invalid level and skill: {}", cell);
		}
		return SkillLevels.of(levels);
	}

	/**
	 * The Varbits and VarPlayers cells: {@code <id><check><value>} separated by semicolons, as {@code 1234=1;5678>10}.
	 * For the checks see {@link VarCheckType}.
	 */
	public static Set<VarRequirement> vars(Map<String, String> row)
	{
		Set<VarRequirement> vars = new HashSet<>();
		addVars(vars, VarRequirement.VarType.VARBIT, row.get("Varbits"));
		addVars(vars, VarRequirement.VarType.VARPLAYER, row.get("VarPlayers"));
		return vars.isEmpty() ? Set.of() : vars;
	}

	private static void addVars(Set<VarRequirement> vars, VarRequirement.VarType varType, String cell)
	{
		if (cell == null)
		{
			return;
		}
		try
		{
			for (String requirement : cell.split(";"))
			{
				boolean parsed = requirement.isEmpty();
				for (VarCheckType checkType : VarCheckType.values())
				{
					String[] parts = requirement.split(checkType.getCode());
					if (parts.length == 2)
					{
						vars.add(new VarRequirement(varType, Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), checkType));
						parsed = true;
						break;
					}
				}
				if (!parsed)
				{
					log.error("Invalid var requirement: '{}'", requirement);
				}
			}
		}
		catch (NumberFormatException e)
		{
			log.error("Invalid var requirement: {}", cell);
		}
	}

	/**
	 * {@code ITEM_NAME=quantity} with AND (&amp;) and OR (|) operators: {@code AIR_RUNE=3&FIRE_RUNE=2} needs both,
	 * {@code AIR_RUNE=1|WATER_RUNE=1} either. Each OR alternative keeps its own quantity, for example
	 * {@code SHANTAY_PASS=1|COINS=5} is satisfied by one Shantay pass or by 5 coins.
	 */
	public static TransportItems items(String cell)
	{
		if (cell == null || cell.isEmpty())
		{
			return null;
		}
		List<ItemRequirement> requirements = new ArrayList<>();
		try
		{
			for (String part : cell.replace(" ", "").replace("&&", "&").replace("||", "|").toUpperCase().split("&"))
			{
				requirements.add(requirement(part));
			}
			return requirements.isEmpty() ? null : new TransportItems(requirements);
		}
		catch (NumberFormatException e)
		{
			log.error("Invalid item or quantity: {}", cell);
			return null;
		}
	}

	// One requirement, which may have OR alternatives, as AIR_RUNE=3|DUST_RUNE=3
	private static ItemRequirement requirement(String part)
	{
		String[] orParts = part.split("[|]");
		if (orParts.length == 0)
		{
			throw new NumberFormatException("Invalid format: " + part);
		}

		List<ItemRequirement.Branch> branches = new ArrayList<>();

		for (String orPart : orParts)
		{
			if (orPart.startsWith("UNLOCK_"))
			{
				// Unlock tokens are only legal in the exact 'UNLOCK_<NAME>=1'
				// form. Validate the token structurally — before the generic
				// '=' split and Integer.parseInt — and fail loudly with
				// IllegalArgumentException for every malformed shape
				// (missing '=', extra '=', non-numeric or non-"1" quantity).
				// Anything else would surface as NumberFormatException and be
				// softened into dropping the whole Items cell.
				String[] tokenAndQuantity = orPart.split("=", -1);
				if (tokenAndQuantity.length != 2 || !"1".equals(tokenAndQuantity[1]))
				{
					throw new IllegalArgumentException("An unlock token must be =1: " + orPart);
				}
				// A typo'd unlock name fails loudly here too, rather than silently
				// dropping the whole Items cell like an unknown item name.
				branches.add(ItemRequirement.Branch.unlock(Unlock.valueOf(tokenAndQuantity[0].substring("UNLOCK_".length()))));
				continue;
			}

			boolean fromBank = orPart.startsWith(BANK_COINS);
			String[] itemAndQuantity = orPart.substring(fromBank ? "BANK_".length() : 0).split("=");
			if (itemAndQuantity.length != 2)
			{
				throw new NumberFormatException("Invalid format: " + part);
			}

			String itemName = itemAndQuantity[0];
			int quantity = Integer.parseInt(itemAndQuantity[1]);

			ItemVariations variation = ItemVariations.fromName(itemName);
			if (variation != null)
			{
				ItemRequirement.Branch branch = new ItemRequirement.Branch(
					variation.getIds(), ItemVariations.staves(variation), ItemVariations.offhands(variation), quantity);
				branches.add(fromBank ? branch.fromBank() : branch);
			}
			else
			{
				// Try parsing as raw item ID
				branches.add(new ItemRequirement.Branch(
					new int[]{Integer.parseInt(itemName)}, null, null, quantity));
			}
		}

		return new ItemRequirement(branches);
	}
}
