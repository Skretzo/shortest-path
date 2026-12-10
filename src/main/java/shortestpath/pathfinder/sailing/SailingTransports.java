package shortestpath.pathfinder.sailing;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.runelite.api.gameval.ItemID;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.PathStep;
import shortestpath.poh.PohService;
import shortestpath.requirement.model.*;
import shortestpath.sailing.SailingBoat;
import shortestpath.transport.*;

/**
 * Sailing between moorings as ordinary transports: one from a mooring's land tile to another's for each boat of the
 * fleet that can be boarded there and has a stored leg ({@link SailingLegs}) between them, costing boarding, the leg
 * and docking. Every sailing transport is made by {@link #transport}: it carries its boat and how to draw it
 * ({@link Transport#getSailing}), and a boat a shipwright must bring needs the fee in coins, like any transport's items,
 * as one summoned by the Summon Boat spell needs its runes.
 */
public final class SailingTransports
{
	public static final SailingTransports NONE = new SailingTransports(List.of(), Map.of());

	/** A boarding's {@code coins} when the Summon Boat spell brings the boat to the mooring. */
	static final int SUMMONED = -2;
	/** Ticks to cast Summon Boat, before boarding: an estimate. */
	static final int SUMMON_TICKS = 4;
	private static final String SUMMON_RUNES = "EARTH_RUNE=1&&WATER_RUNE=1&&LAW_RUNE=2";
	/** The Summon Boat spell, for its requirements: each boarding by it needs the runes too. */
	static final Transport SUMMON_BOAT = spell().skillLevels("56 Magic").itemRequirements(SUMMON_RUNES)
		.displayInfo("Summon Boat").build();

	private final List<Transport> all;
	private final Map<SailingVessel, Map<SailingMooring, Set<Integer>>> boardings;

	private SailingTransports(List<Transport> all, Map<SailingVessel, Map<SailingMooring, Set<Integer>>> boardings)
	{
		this.all = all;
		this.boardings = boardings;
	}

	public static SailingTransports of(SailingFleet fleet, Collection<SailingMooring> moorings, SailingLegs stored)
	{
		return of(fleet, moorings, stored, transport -> false);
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
		boolean summon = allowed.test(SUMMON_BOAT);
		Map<SailingVessel, Map<SailingMooring, Set<Integer>>> boardings = new LinkedHashMap<>();
		List<Transport> all = new ArrayList<>();
		for (SailingFleet.Boat boat : fleet.boats())
		{
			for (SailingMooring mooring : moorings)
			{
				if (boat.teleportFocus() >= SailingBoat.GREATER_FOCUS && boat.mooredAt(mooring))
				{
					for (Transport teleport : toBoat(mooring.landTile())) if (allowed.test(teleport)) all.add(teleport);
				}
				if (!mooring.fits(boat.vessel()) || !stored.hasLegs(boat.vessel(), mooring)) continue;
				Set<Integer> ways = new TreeSet<>();
				int coins = boat.boardingCost(mooring);
				if (coins != SailingFleet.UNAVAILABLE) ways.add(coins);
				if (coins != 0 && summon && boat.teleportFocus() >= SailingBoat.BASIC_FOCUS) ways.add(SUMMONED);
				if (!ways.isEmpty()) boardings.computeIfAbsent(boat.vessel(), k -> new LinkedHashMap<>())
					.merge(mooring, ways, SailingTransports::cheaper);
			}
		}
		boardings.forEach((vessel, from) -> from.forEach((mooring, ways) -> ways.forEach(coins ->
			all.addAll(legs(vessel, mooring, moorings, stored, mooring.landTile(), SailingMooring.BOARD_TICKS, coins)))));
		return new SailingTransports(all, boardings);
	}

	// The ways of boarding a boat of one kind at one mooring that could be cheapest: being moored there beats any
	// other, and of shipwrights' fees the least
	private static Set<Integer> cheaper(Set<Integer> a, Set<Integer> b)
	{
		if (a.contains(0) || b.contains(0)) return Set.of(0);
		Set<Integer> ways = new TreeSet<>(a);
		ways.addAll(b);
		Integer fee = ways.stream().filter(coins -> coins > 0).findFirst().orElse(null);
		ways.removeIf(coins -> coins > 0 && !coins.equals(fee));
		return ways;
	}

	// A Standard spellbook spell needing Pandemonium
	private static Transport.TransportBuilder spell()
	{
		return new Transport.TransportBuilder().type(TransportType.TELEPORTATION_SPELL).quests("Pandemonium")
			.varbits("4070=0").duration(4).maxWildernessLevel(20);
	}

	// Teleporting to a boat moored at landTile: by the Teleport to Boat spell, and by the house's boat portal
	private static List<Transport> toBoat(int landTile)
	{
		return List.of(
			spell().destination(landTile).skillLevels("67 Magic").itemRequirements("EARTH_RUNE=2&&WATER_RUNE=2&&LAW_RUNE=2")
				.displayInfo("Teleport to Boat").build(),
			new Transport.TransportBuilder().type(TransportType.TELEPORTATION_PORTAL_POH)
				.origin(WorldPointUtil.packWorldPoint(PohService.POH_LANDING_X, PohService.POH_LANDING_Y, 0))
				.destination(landTile).quests("Pandemonium").objectInfo("Enter Boat Portal 60799").duration(1)
				.displayInfo("Boat Portal").build());
	}

	/**
	 * Sailing {@code vessel}'s stored legs from {@code from} to every other of {@code moorings} it fits, as transports from
	 * {@code origin} that take {@code before} ticks first and need {@code coins}.
	 */
	static List<Transport> legs(SailingVessel vessel, SailingMooring from, Collection<SailingMooring> moorings,
		SailingLegs stored, int origin, int before, int coins)
	{
		List<Transport> legs = new ArrayList<>();
		for (SailingMooring to : moorings)
		{
			SailingLegs.Leg leg = to == from || !to.fits(vessel) ? null : stored.leg(vessel, from, to);
			if (leg == null) continue;
			legs.add(transport(origin, to.landTile(), before + SailingLegs.ticks(leg, vessel) + SailingMooring.DISEMBARK_TICKS,
				to.name(), vessel, () -> SailingLegs.tiles(leg), coins));
		}
		return legs;
	}

	/**
	 * A sailing transport taking {@code ticks}, sailing {@code vessel} along {@code tiles} (null if nothing is drawn), shown
	 * as sailing it to {@code to}, or not at all if null, as from the boat the player is aboard. A boat a shipwright must
	 * first bring ({@code coins} above 0) needs the coins and {@link SailingMooring#RECOVER_TICKS} more, and one
	 * {@link #SUMMONED} the spell's runes and {@link #SUMMON_TICKS} more, and each says so.
	 */
	static Transport transport(int origin, int destination, int ticks, String to, SailingVessel vessel,
		Supplier<int[]> tiles, int coins)
	{
		String info = to == null ? null : coins > 0
			? String.format("Recover %s (%,d gp), then sail to %s", name(vessel), coins, to)
			: (coins == SUMMONED ? "Summon " + name(vessel) + ", then sail to " : "Sail " + name(vessel) + " to ") + to;
		Transport.TransportBuilder builder = new Transport.TransportBuilder().origin(origin).destination(destination)
			.type(TransportType.SAILING)
			.duration(ticks + (coins > 0 ? SailingMooring.RECOVER_TICKS : coins == SUMMONED ? SUMMON_TICKS : 0))
			.sailing(new Transport.Sailing(vessel.kind().gameType(), tiles))
			.displayInfo(info);
		if (coins > 0)
			builder.itemRequirements(new TransportItems(List.of(new ItemRequirement(new int[] {ItemID.COINS}, null, null, coins))));
		if (coins == SUMMONED) builder.itemRequirements(SUMMON_RUNES);
		return builder.build();
	}

	public Collection<Transport> all()
	{
		return all;
	}

	/**
	 * For each different boat, the moorings it can be boarded at, and the ways it can be that could be cheapest: 0
	 * where one is moored, else a shipwright's fee or {@link #SUMMONED}.
	 */
	Map<SailingVessel, Map<SailingMooring, Set<Integer>>> boardings()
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
