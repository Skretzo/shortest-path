package shortestpath.poh;

import java.util.*;
import lombok.Getter;
import lombok.experimental.Accessors;
import shortestpath.Util;

public enum PohNexusPortal
{
	APE_ATOLL_DUNGEON,
	ANNAKARL,
	ARCEUUS_LIBRARY,
	ARDOUGNE,
	BARBARIAN_OUTPOST,
	BARROWS,
	BATTLEFRONT,
	BOAT,
	CAMELOT,
	CARRALLANGER,
	CATHERBY,
	CEMETERY,
	CIVITAS_ILLA_FORTIS,
	DAREEYAK,
	DRAYNOR_MANOR,
	FALADOR,
	FENKENSTRAINS_CASTLE,
	FISHING_GUILD,
	GHORROCK,
	HARMONY_ISLAND,
	ICE_PLATEAU,
	KHARYRLL,
	KOUREND,
	LASSAR,
	LUMBRIDGE,
	LUNAR_ISLE,
	MARIM,
	MIND_ALTAR,
	OURANIA,
	PADDEWWA,
	PORT_KHAZARD,
	RESPAWN,
	SALVE_GRAVEYARD,
	SENNTISTEN,
	TROLLHEIM,
	TROLL_STRONGHOLD,
	VARROCK,
	WATERBIRTH_ISLAND,
	WATCHTOWER,
	WEISS,
	WEST_ARDOUGNE;

	/**
	 * Spellbook buckets the config panel drills the Portal Nexus list down
	 * into — display-only grouping for the sidebar; {@code PohService}
	 * consumption and the {@code pohNexusPortals} config set are unchanged.
	 * {@link #OTHER} holds the basalt teleports that come from items rather
	 * than spells (Troll Stronghold, Weiss).
	 */
	public enum PortalGroup
	{
		STANDARD,
		ANCIENT,
		LUNAR,
		ARCEUUS,
		OTHER
	}

	private final String label;
	@Getter @Accessors(fluent = true) private final PortalGroup group;
	private final List<String> displayInfos;

	PohNexusPortal()
	{
		String[] cols = PortalRows.BY_NAME.get(name());
		this.label = cols[1];
		this.group = PortalGroup.valueOf(cols[2]);
		this.displayInfos = Arrays.asList(cols[3].split(","));
	}

	public static PohNexusPortal fromDisplayInfo(String displayInfo)
	{
		for (PohNexusPortal portal : values())
		{
			if (portal.displayInfos.contains(displayInfo))
			{
				return portal;
			}
		}
		return null;
	}

	@Override
	public String toString()
	{
		return label;
	}

	/**
	 * Row table loaded from the bundled {@code poh-nexus-portals.tsv} — a
	 * nested holder so the load happens on first constant construction; the
	 * enum's own static initializers would run too late (after every
	 * constant is already built).
	 */
	private static final class PortalRows
	{
		private static final Map<String, String[]> BY_NAME = load();

		private static Map<String, String[]> load()
		{
			Map<String, String[]> rows = new HashMap<>();
			try
			{
				Util.each("/poh-nexus-portals.tsv", (line, cols) -> rows.put(cols[0], cols));
			}
			catch (Exception e)
			{
				throw new IllegalStateException("failed to load poh-nexus-portals.tsv", e);
			}
			return rows;
		}
	}
}
