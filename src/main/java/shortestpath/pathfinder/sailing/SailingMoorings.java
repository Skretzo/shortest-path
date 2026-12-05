package shortestpath.pathfinder.sailing;

import java.util.*;
import shortestpath.Util;
import shortestpath.requirement.model.DestinationRequirements;
import shortestpath.transport.parser.*;

/**
 * The mooring points, loaded from {@code /sailing/moorings.tsv}; see that file for where each column comes from. The
 * loader fails on any unknown quest or boat name rather than dropping a requirement.
 */
public final class SailingMoorings
{
	public static final String RESOURCE = "/sailing/moorings.tsv";
	private static volatile List<SailingMooring> resource;
	private static volatile Map<Integer, SailingMooring> byLand;

	private SailingMoorings()
	{
	}

	/** The land tiles of the moorings, where boats are boarded and left. */
	public static Set<Integer> landTiles()
	{
		return atLand().keySet();
	}

	/** The mooring whose land tile is {@code landTile}, or {@code null}. */
	public static SailingMooring atLand(int landTile)
	{
		return atLand().get(landTile);
	}

	private static Map<Integer, SailingMooring> atLand()
	{
		Map<Integer, SailingMooring> found = byLand;
		if (found == null)
		{
			found = new HashMap<>();
			for (SailingMooring mooring : all()) found.putIfAbsent(mooring.landTile(), mooring);
			byLand = found;
		}
		return found;
	}

	/** The moorings in the plugin's resource, loaded once. */
	public static List<SailingMooring> all()
	{
		List<SailingMooring> loaded = resource;
		if (loaded == null)
		{
			synchronized (SailingMoorings.class)
			{
				if (resource == null)
				{
					try
					{
						resource = parse(Util.resourceString(RESOURCE));
					}
					catch (java.io.IOException error)
					{
						throw new IllegalStateException("cannot read " + RESOURCE, error);
					}
				}
				loaded = resource;
			}
		}
		return loaded;
	}

	/** Parses the moorings TSV; a quest name it doesn't know is dropped, as in the transport TSVs. */
	static List<SailingMooring> parse(String contents)
	{
		WorldPointParser points = new WorldPointParser();
		SkillRequirementParser skills = new SkillRequirementParser();
		QuestParser quests = new QuestParser();
		List<SailingMooring> moorings = new ArrayList<>();
		for (TransportRecord row : new TsvParser().parse(contents))
		{
			Set<SailingVessel.Kind> kinds = EnumSet.noneOf(SailingVessel.Kind.class);
			for (String kind : row.get("Vessels").split(","))
			{
				if (!kind.isBlank()) kinds.add(SailingVessel.Kind.valueOf(kind.trim()));
			}
			String dock = row.get("Dock");
			moorings.add(new SailingMooring(moorings.size(), row.get("Name"), points.parse(row.get("Land")),
				points.parse(row.get("Berth")),
				new DestinationRequirements(skills.parse(row.get("Skills")), quests.parse(row.get("Quests")), null, null),
				quests.parse(row.get("Quests started")), kinds, dock.isEmpty() ? -1 : Integer.parseInt(dock),
				"yes".equals(row.get("Shipwright"))));
		}
		return List.copyOf(moorings);
	}
}
