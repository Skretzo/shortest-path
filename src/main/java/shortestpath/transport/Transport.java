package shortestpath.transport;

import com.google.common.base.Strings;
import java.util.*;

import lombok.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Quest;
import shortestpath.WorldPointUtil;
import shortestpath.leagues.LeagueRegion;
import shortestpath.transport.parser.*;
import shortestpath.requirement.model.*;

/**
 * This class represents a travel point between two WorldPoints.
 */
@Slf4j
@Getter
@Builder(builderMethodName = "", buildMethodName = "create")
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Transport
{
	public static final int UNDEFINED_ORIGIN = WorldPointUtil.UNDEFINED;
	public static final int UNDEFINED_DESTINATION = WorldPointUtil.UNDEFINED;
	/**
	 * A location placeholder different from null to use for permutation transports
	 */
	public static final int LOCATION_PERMUTATION = WorldPointUtil.packWorldPoint(-1, -1, 1);
	/**
	 * The skill levels, total level, combat level and quest points required to use
	 * this transport. Most transports require no skills, so they point at the shared
	 * {@link SkillLevels#NONE} singleton instead of each allocating their own copy
	 * (issue #491).
	 */
	@Builder.Default
	private SkillLevels skillLevels = SkillLevels.NONE;
	/**
	 * Variable requirements (varbits and varplayers) for the transport to be valid.
	 * All must pass.
	 */
	// Defaults to a shared immutable empty set; only transports that actually declare var
	// requirements pay for a real Set. Most transports declare none, so this avoids ~one
	// HashSet (+ its HashMap) per transport (issue #491).
	@Builder.Default
	private Set<VarRequirement> varRequirements = Collections.emptySet();
	/**
	 * The starting point of this transport
	 */
	@Builder.Default
	private int origin = UNDEFINED_ORIGIN;
	/**
	 * The ending point of this transport
	 */
	@Setter
	@With
	@Builder.Default
	private int destination = UNDEFINED_DESTINATION;

	/**
	 * The quests required to use this transport
	 */
	// Shared immutable empty set by default; see varRequirements above.
	@Builder.Default
	private Set<Quest> quests = Collections.emptySet();
	/**
	 * The item requirements to use this transport
	 */
	@With
	private TransportItems itemRequirements;
	/**
	 * The type of transport
	 */
	private TransportType type;
	/**
	 * The travel waiting time in number of ticks
	 */
	private int duration;
	/**
	 * Info to display for this transport. For spirit trees, fairy rings,
	 * and others, this is the destination option to pick.
	 */
	private String displayInfo;
	/** What a sailing transport sails, or {@code null} for any other. */
	private Sailing sailing;

	/**
	 * What a sailing transport sails: the kind of boat, as the game's boat type numbers it (raft 0, skiff 1, sloop 2), and
	 * the tiles to draw the trip by, worked out on first ask.
	 */
	@lombok.Value
	public static class Sailing
	{
		int boatType;
		java.util.function.Supplier<int[]> tiles;
	}
	/**
	 * If this is an item transport, this tracks if it is consumable (as opposed to
	 * having infinite uses)
	 */
	private boolean isConsumable;
	/**
	 * The maximum wilderness level that the transport can be used in
	 */
	@Builder.Default
	private int maxWildernessLevel = -1;
	/**
	 * Object information for this transport
	 */
	private String objectInfo;
	/**
	 * Per-transport seasonal-league region override. When set, the league-mode
	 * region gate ({@code PathfinderConfig#isTransportRegionAllowed}) uses
	 * this region for the destination chunk instead of the result of
	 * {@code LeagueRegionChecker#getRegion(destination)}. Used for shortcuts
	 * whose destination tile sits in a chunk that the wiki classifies under
	 * a different region (e.g. Trollheim Wilderness climb — destination chunk
	 * is Wilderness, but the wiki lists the shortcut under Asgarnia).
	 */
	private LeagueRegion regionOverride;

	/**
	 * Creates a new transport from an origin-only transport
	 * and a destination-only transport, and merges requirements
	 */
	static Transport merge(Transport origin, Transport destination)
	{
		return new TransportBuilder()
			.origin(origin.origin)
			.destination(destination.destination)
			.type(origin.type)
			.skillLevels(SkillLevels.max(origin.skillLevels, destination.skillLevels))
			.quests(union(origin.quests, destination.quests))
			.itemRequirements(TransportItems.merge(origin.itemRequirements, destination.itemRequirements))
			.duration(Math.max(origin.duration, destination.duration))
			.displayInfo(destination.displayInfo)
			.isConsumable(origin.isConsumable || destination.isConsumable)
			.maxWildernessLevel(Math.max(origin.maxWildernessLevel, destination.maxWildernessLevel))
			.objectInfo(origin.objectInfo)
			.varRequirements(union(origin.varRequirements, destination.varRequirements))
			.regionOverride(destination.regionOverride != null ? destination.regionOverride : origin.regionOverride)
			.build();
	}

	/** The transport one row of a transport TSV describes; an absent or empty cell keeps its field's default. */
	static Transport parse(TransportRecord record, TransportType transportType)
	{
		TransportBuilder builder = new TransportBuilder()
			.type(transportType)
			.skillLevels(new SkillRequirementParser().parse(record.getSkills()))
			.quests(compactQuests(new QuestParser().parse(record.getQuests())))
			.itemRequirements(new ItemRequirementParser().parse(record.getItems()))
			.duration(parseInt("tick duration", record.getDuration(), 0))
			.displayInfo(Strings.emptyToNull(record.getDisplayInfo()))
			.isConsumable("T".equals(record.getConsumable()) || "yes".equalsIgnoreCase(record.getConsumable()))
			.maxWildernessLevel(parseInt("wilderness level", record.getWildernessLevel(), -1))
			.objectInfo(Strings.emptyToNull(record.getObjectInfo()))
			.varRequirements(union(VarRequirementParser.forVarbits().parse(record.getVarbits()),
				VarRequirementParser.forVarPlayers().parse(record.getVarPlayers())))
			.regionOverride(parseRegion(record.getRegionOverride()));

		// Origin/Destination use hasKey because empty string means LOCATION_PERMUTATION
		if (record.hasKey(TransportRecord.Fields.ORIGIN))
		{
			builder.origin(new WorldPointParser().parse(record.getOrigin()));
		}
		if (record.hasKey(TransportRecord.Fields.DESTINATION))
		{
			builder.destination(new WorldPointParser().parse(record.getDestination()));
		}
		return builder.build();
	}

	private static int parseInt(String name, String value, int fallback)
	{
		try
		{
			return value == null || value.isEmpty() ? fallback : Integer.parseInt(value);
		}
		catch (NumberFormatException e)
		{
			log.error("Invalid {}: {}", name, value);
			return fallback;
		}
	}

	static LeagueRegion parseRegion(String value)
	{
		try
		{
			return value == null || value.isEmpty() ? null : LeagueRegion.valueOf(value.trim().toUpperCase());
		}
		catch (IllegalArgumentException e)
		{
			log.error("Invalid region override: {}", value);
			return null;
		}
	}

	/** Both sets' elements; an empty set costs no allocation, since most transports require none. */
	private static <T> Set<T> union(Set<T> first, Set<T> second)
	{
		if (first.isEmpty() || second.isEmpty())
		{
			return first.isEmpty() ? second : first;
		}
		Set<T> union = new HashSet<>(first);
		union.addAll(second);
		return union;
	}

	/**
	 * Quest requirements are keyed on the {@link Quest} enum, so a non-empty set is stored as a
	 * compact {@link EnumSet} (a single bitmask object) rather than a HashSet plus its HashMap and
	 * per-element nodes (issue #491). The empty case keeps the shared immutable empty set.
	 */
	private static Set<Quest> compactQuests(Set<Quest> quests)
	{
		return quests.isEmpty() ? Collections.emptySet() : EnumSet.copyOf(quests);
	}

	/**
	 * Load-time flyweight: replaces this transport's requirement objects with shared canonical
	 * instances from the supplied pools, so transports with identical item or var requirements share
	 * one {@code TransportItems}/{@code VarRequirement} instance (and the int[] arrays inside them)
	 * rather than each holding a distinct copy (issue #491). Identical requirements are extremely
	 * common across the permuted transport rows. The pools are local to loading and discarded after.
	 */
	void internRequirements(LoadInterner interner)
	{
		itemRequirements = interner.intern(itemRequirements);
		displayInfo = interner.internString(displayInfo);
		objectInfo = interner.internString(objectInfo);
		if (!varRequirements.isEmpty())
		{
			Set<VarRequirement> interned = new HashSet<>(varRequirements.size() * 2);
			for (VarRequirement requirement : varRequirements)
			{
				interned.add(interner.intern(requirement));
			}
			// Transports with identical var requirements (very common across permutations) share one
			// read-only Set instead of each keeping a copy.
			varRequirements = interner.internVarSet(interned);
		}
		if (!quests.isEmpty())
		{
			quests = interner.internQuestSet(quests);
		}
	}

	@Override
	public String toString()
	{
		return ("(" +
			WorldPointUtil.unpackWorldX(origin) + ", " +
			WorldPointUtil.unpackWorldY(origin) + ", " +
			WorldPointUtil.unpackWorldPlane(origin) + ") to (" +
			WorldPointUtil.unpackWorldX(destination) + ", " +
			WorldPointUtil.unpackWorldY(destination) + ", " +
			WorldPointUtil.unpackWorldPlane(destination) + ")");
	}

	/**
	 * Whether the transport has one or more quest requirements
	 */
	public boolean isQuestLocked()
	{
		return !quests.isEmpty();
	}

	/**
	 * Whether this transport's display info contains the given substring.
	 * Returns false if displayInfo is null.
	 */
	public boolean hasDisplayInfo(String substring)
	{
		return displayInfo != null && displayInfo.contains(substring);
	}

	/**
	 * Whether this transport can be used at the given wilderness level.
	 */
	public boolean isUsableAtWildernessLevel(int wildernessLevel)
	{
		return !type.isTeleport() || wildernessLevel <= maxWildernessLevel;
	}

	public static class TransportBuilder
	{
		public TransportBuilder()
		{
		}

		public Transport build()
		{
			Transport transport = create();
			if (type != null)
			{
				if (type.isTeleport())
				{
					transport.duration = Math.max(transport.duration, 1);
				}
				transport.type = type.refine(transport.skillLevels);
			}
			return transport;
		}
	}
}
