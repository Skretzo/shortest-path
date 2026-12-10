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
	// Loaded with the class, once
	private static final List<SailingMooring> ALL = load();
	private static final Map<Integer, SailingMooring> BY_LAND = new HashMap<>();
	private static final Set<Integer> BOARDING = new HashSet<>();

	static
	{
		for (SailingMooring mooring : ALL)
		{
			BY_LAND.putIfAbsent(mooring.landTile(), mooring);
			BOARDING.add(mooring.landTile());
			if (mooring.shipwright() != -1) BOARDING.add(mooring.shipwright());
		}
	}

	private SailingMoorings()
	{
	}

	/** Where boats are boarded and left: the moorings' land tiles, and where shipwrights bring boats from. */
	public static Set<Integer> boardingTiles()
	{
		return BOARDING;
	}

	/** The mooring whose land tile is {@code landTile}, or {@code null}. */
	public static SailingMooring atLand(int landTile)
	{
		return BY_LAND.get(landTile);
	}

	/** The moorings in the plugin's resource. */
	public static List<SailingMooring> all()
	{
		return ALL;
	}

	private static List<SailingMooring> load()
	{
		try
		{
			return parse(Util.resourceString(RESOURCE));
		}
		catch (java.io.IOException error)
		{
			throw new IllegalStateException("cannot read " + RESOURCE, error);
		}
	}

	/** Parses the moorings TSV; a quest name it doesn't know is dropped, as in the transport TSVs. */
	static List<SailingMooring> parse(String contents)
	{
		WorldPointParser points = new WorldPointParser();
		SkillRequirementParser skills = new SkillRequirementParser();
		QuestParser quests = new QuestParser();
		VarRequirementParser varbits = VarRequirementParser.forVarbits();
		List<SailingMooring> moorings = new ArrayList<>();
		for (TransportRecord row : new TsvParser().parse(contents))
		{
			Set<SailingVessel.Kind> kinds = EnumSet.noneOf(SailingVessel.Kind.class);
			for (String kind : row.get("Vessels").split(","))
			{
				if (!kind.isBlank()) kinds.add(SailingVessel.Kind.valueOf(kind.trim()));
			}
			String dock = row.get("Dock"), shipwright = row.get("Shipwright");
			moorings.add(new SailingMooring(moorings.size(), row.get("Name"), points.parse(row.get("Land")),
				points.parse(row.get("Berth")),
				new DestinationRequirements(skills.parse(row.get("Skills")), quests.parse(row.get("Quests")),
					varbits.parse(row.get("Varbits")), null), kinds, dock.isEmpty() ? -1 : Integer.parseInt(dock),
				shipwright.isEmpty() ? -1 : points.parse(shipwright),
				shipwright.isEmpty() ? 0 : Integer.parseInt(row.get("ShipwrightWalk"))));
		}
		return List.copyOf(moorings);
	}
}
