package shortestpath.pathfinder.sailing;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import net.runelite.api.Quest;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.PathStep;
import shortestpath.poh.PohService;
import shortestpath.sailing.SailingBoat;
import shortestpath.transport.*;
import shortestpath.transport.parser.ItemRequirementParser;

/**
 * Sailing between moorings as ordinary transports: one from a mooring's land tile to another's for each boat of the
 * fleet that can be boarded there and has a stored leg ({@link SailingLegs}) between them, costing boarding, the leg
 * and docking. Every sailing transport is made by {@link #transport}: it carries its boat and how to draw it
 * ({@link Transport#getSailing}), and a boat a shipwright must bring needs the fee in coins, carried or in the bank,
 * as one summoned by the Summon Boat spell needs its runes. The boat spells are rows of {@code sailing/boat_spells.tsv},
 * and their Spellbook Swap twins generated from them; the tablets and capes that cast them are rows of
 * {@code boat_tablets.tsv} and {@code boat_items.tsv}. A row with a destination brings any boat, with or without a
 * teleport focus, to the mooring there, as the capes bring one to the Pandemonium.
 */
public final class SailingTransports
{
	public static final SailingTransports NONE = new SailingTransports(List.of(), Map.of());

	private static final List<Transport> SPELLS = ResourceLoader.boatSpells();
	/** Each way of casting Summon Boat (as itself, or through Spellbook Swap), and each of Teleport to Boat. */
	static final List<Transport> SUMMONS = named("Summon Boat"), TELEPORTS = named("Teleport to Boat");
	/** The ways of bringing a boat to one mooring, its land tile their destination, that need no focus. */
	static final List<Transport> SUMMONS_TO = SPELLS.stream().filter(spell -> spell.getDestination() != Transport.LOCATION_PERMUTATION)
		.collect(Collectors.toList());
	/**
	 * What boarding a boat needs first, as a way of boarding it: nothing where it is moored, else a shipwright's
	 * {@link #recovery} or one of {@link #SUMMONS}. Its items and ticks are the boarding's, and its display info, with
	 * the boat's kind for "Boat", says how.
	 */
	static final Transport MOORED = new Transport.TransportBuilder().build();

	private final List<Transport> all;
	private final Map<SailingVessel, Map<SailingMooring, Set<Transport>>> boardings;

	private SailingTransports(List<Transport> all, Map<SailingVessel, Map<SailingMooring, Set<Transport>>> boardings)
	{
		this.all = all;
		this.boardings = boardings;
	}

	/**
	 * The fleet's transports. The boat spells, and the house's boat portal, are offered where {@code allowed} lets
	 * them: a boat with a teleport focus can be summoned to any mooring it fits, and one with a greater focus teleported
	 * to, by Teleport to Boat or the portal, from anywhere.
	 */
	public static SailingTransports of(SailingFleet fleet, Collection<SailingMooring> moorings, SailingLegs stored,
		Predicate<Transport> allowed)
	{
		if (fleet.boats().isEmpty() || !stored.present()) return NONE;
		List<Transport> summons = SUMMONS.stream().filter(allowed).collect(Collectors.toList());
		List<Transport> summonsTo = SUMMONS_TO.stream().filter(allowed).collect(Collectors.toList());
		Map<Integer, Transport> recoveries = new HashMap<>();
		Map<SailingVessel, Map<SailingMooring, Set<Transport>>> boardings = new LinkedHashMap<>();
		List<Transport> all = new ArrayList<>();
		for (SailingFleet.Boat boat : fleet.boats())
		{
			for (SailingMooring mooring : moorings)
			{
				if (boat.teleportFocus() >= SailingBoat.GREATER_FOCUS && boat.mooredAt(mooring))
					toBoat(mooring.landTile()).stream().filter(allowed).forEach(all::add);
				if (!mooring.fits(boat.vessel()) || !stored.hasLegs(boat.vessel(), mooring)) continue;
				Set<Transport> ways = new LinkedHashSet<>();
				int coins = boat.boardingCost(mooring);
				if (coins == 0) ways.add(MOORED);
				if (coins > 0) ways.add(recoveries.computeIfAbsent(coins, SailingTransports::recovery));
				if (coins != 0 && boat.atDock() && boat.teleportFocus() >= SailingBoat.BASIC_FOCUS) ways.addAll(summons);
				if (coins != 0 && boat.atDock())
					summonsTo.stream().filter(summon -> summon.getDestination() == mooring.landTile()).forEach(ways::add);
				if (!ways.isEmpty()) boardings.computeIfAbsent(boat.vessel(), k -> new LinkedHashMap<>())
					.computeIfAbsent(mooring, k -> new LinkedHashSet<>()).addAll(ways);
			}
		}
		boardings.forEach((vessel, from) -> from.forEach((mooring, ways) -> ways.forEach(way ->
			all.addAll(legs(vessel, mooring, moorings, stored, mooring.landTile(), SailingMooring.BOARD_TICKS, way)))));
		return new SailingTransports(all, boardings);
	}

	// A shipwright bringing the boat to their mooring, for coins
	private static Transport recovery(int coins)
	{
		return new Transport.TransportBuilder().itemRequirements(new ItemRequirementParser().parse("BANK_COINS=" + coins)).duration(SailingMooring.RECOVER_TICKS)
			.displayInfo(String.format("Recover Boat (%,d gp)", coins)).build();
	}

	// The boat spells, with no destination of their own, whose display info ends with name
	private static List<Transport> named(String name)
	{
		return SPELLS.stream().filter(spell -> spell.getDestination() == Transport.LOCATION_PERMUTATION
			&& spell.getDisplayInfo().endsWith(name)).collect(Collectors.toList());
	}

	// Teleporting to a boat moored at landTile: by each Teleport to Boat, and by the house's boat portal
	private static List<Transport> toBoat(int landTile)
	{
		List<Transport> teleports = new ArrayList<>();
		for (Transport spell : TELEPORTS) teleports.add(spell.withDestination(landTile));
		teleports.add(new Transport.TransportBuilder().type(TransportType.TELEPORTATION_PORTAL_POH)
			.origin(WorldPointUtil.packWorldPoint(PohService.POH_LANDING_X, PohService.POH_LANDING_Y, 0))
			.destination(landTile).quests(Set.of(Quest.PANDEMONIUM)).objectInfo("Enter Boat Portal 60799").duration(1)
			.displayInfo("Boat Portal").build());
		return teleports;
	}

	/**
	 * Sailing {@code vessel}'s stored legs from {@code from} to every other of {@code moorings} it fits, as transports from
	 * {@code origin} that take {@code before} ticks first, boarded by {@code way}.
	 */
	static List<Transport> legs(SailingVessel vessel, SailingMooring from, Collection<SailingMooring> moorings,
		SailingLegs stored, int origin, int before, Transport way)
	{
		List<Transport> legs = new ArrayList<>();
		for (SailingMooring to : moorings)
		{
			SailingLegs.Leg leg = to == from || !to.fits(vessel) ? null : stored.leg(vessel, from, to);
			if (leg == null) continue;
			legs.add(transport(origin, to.landTile(), before + SailingLegs.ticks(leg, vessel) + SailingMooring.DISEMBARK_TICKS,
				to.name(), vessel, () -> SailingLegs.tiles(leg), way));
		}
		return legs;
	}

	/**
	 * A sailing transport taking {@code ticks}, sailing {@code vessel} along {@code tiles} (null if nothing is drawn), shown
	 * as sailing it to {@code to}, or not at all if null, as from the boat the player is aboard, boarded by {@code way}
	 * ({@link #MOORED}): with its items and ticks first, and saying so.
	 */
	static Transport transport(int origin, int destination, int ticks, String to, SailingVessel vessel,
		Supplier<int[]> tiles, Transport way)
	{
		String info = to == null ? null : way == MOORED ? "Sail " + name(vessel) + " to " + to
			: way.getDisplayInfo().replace("Boat", name(vessel)) + ", then sail to " + to;
		return new Transport.TransportBuilder().origin(origin).destination(destination).type(TransportType.SAILING)
			.duration(ticks + way.getDuration()).itemRequirements(way.getItemRequirements())
			.sailing(new Transport.Sailing(vessel.kind().gameType(), tiles)).displayInfo(info).build();
	}

	public Collection<Transport> all()
	{
		return all;
	}

	/**
	 * For each different boat, the moorings it can be boarded at, and each way it can be ({@link #MOORED}).
	 */
	Map<SailingVessel, Map<SailingMooring, Set<Transport>>> boardings()
	{
		return boardings;
	}

	public static String name(SailingVessel vessel)
	{
		return vessel.kind().name().toLowerCase(Locale.ROOT);
	}

	/**
	 * Whether {@code path} boards a boat of {@code vessel}'s kind from its land step {@code i}: by the sailing transport
	 * on the step after, its first point at sea, or else on the step it lands on.
	 */
	public static boolean boards(List<PathStep> path, int i, SailingVessel vessel)
	{
		Transport transport = path.get(i + 1).getTransport();
		if (transport == null)
		{
			int landing = i + 1;
			while (landing < path.size() && path.get(landing).isSailing()) landing++;
			transport = landing < path.size() ? path.get(landing).getTransport() : null;
			if (transport == null || transport.getOrigin() != path.get(i).getPackedPosition()) return false;
		}
		return transport.getSailing() != null && transport.getSailing().getBoatType() == vessel.kind().gameType();
	}
}
