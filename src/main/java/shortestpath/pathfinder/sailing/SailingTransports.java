package shortestpath.pathfinder.sailing;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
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
 * as one summoned by the Summon Boat spell needs its runes. The boat spells are rows of {@code sailing/boat_spells.tsv},
 * and their Spellbook Swap twins generated from them.
 */
public final class SailingTransports
{
	public static final SailingTransports NONE = new SailingTransports(List.of(), Map.of());

	private static final List<Transport> SPELLS = ResourceLoader.boatSpells();
	/** Each way of casting Summon Boat (as itself, or through Spellbook Swap), and each of Teleport to Boat. */
	static final List<Transport> SUMMONS = named("Summon Boat"), TELEPORTS = named("Teleport to Boat");
	/**
	 * A boarding's {@code coins} when the boat is summoned to the mooring by {@code SUMMONS.get(0)}; by the i-th, i
	 * less. The boarding needs the cast's items and takes its duration first.
	 */
	static final int SUMMONED = -2;

	private final List<Transport> all;
	private final Map<SailingVessel, Map<SailingMooring, Set<Integer>>> boardings;

	private SailingTransports(List<Transport> all, Map<SailingVessel, Map<SailingMooring, Set<Integer>>> boardings)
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
		List<Integer> summons = new ArrayList<>();
		for (int i = 0; i < SUMMONS.size(); i++) if (allowed.test(SUMMONS.get(i))) summons.add(SUMMONED - i);
		Map<SailingVessel, Map<SailingMooring, Set<Integer>>> boardings = new LinkedHashMap<>();
		List<Transport> all = new ArrayList<>();
		for (SailingFleet.Boat boat : fleet.boats())
		{
			for (SailingMooring mooring : moorings)
			{
				if (boat.teleportFocus() >= SailingBoat.GREATER_FOCUS && boat.mooredAt(mooring))
					toBoat(mooring.landTile()).stream().filter(allowed).forEach(all::add);
				if (!mooring.fits(boat.vessel()) || !stored.hasLegs(boat.vessel(), mooring)) continue;
				Set<Integer> ways = new TreeSet<>();
				int coins = boat.boardingCost(mooring);
				if (coins != SailingFleet.UNAVAILABLE) ways.add(coins);
				if (coins != 0 && boat.teleportFocus() >= SailingBoat.BASIC_FOCUS) ways.addAll(summons);
				if (!ways.isEmpty()) boardings.computeIfAbsent(boat.vessel(), k -> new LinkedHashMap<>())
					.computeIfAbsent(mooring, k -> new TreeSet<>()).addAll(ways);
			}
		}
		boardings.forEach((vessel, from) -> from.forEach((mooring, ways) -> ways.forEach(coins ->
			all.addAll(legs(vessel, mooring, moorings, stored, mooring.landTile(), SailingMooring.BOARD_TICKS, coins)))));
		return new SailingTransports(all, boardings);
	}

	// The boat spells whose display info ends with name
	private static List<Transport> named(String name)
	{
		return SPELLS.stream().filter(spell -> spell.getDisplayInfo().endsWith(name)).collect(Collectors.toList());
	}

	// Teleporting to a boat moored at landTile: by each Teleport to Boat, and by the house's boat portal
	private static List<Transport> toBoat(int landTile)
	{
		List<Transport> teleports = new ArrayList<>();
		for (Transport spell : TELEPORTS) teleports.add(spell.withDestination(landTile));
		teleports.add(new Transport.TransportBuilder().type(TransportType.TELEPORTATION_PORTAL_POH)
			.origin(WorldPointUtil.packWorldPoint(PohService.POH_LANDING_X, PohService.POH_LANDING_Y, 0))
			.destination(landTile).quests("Pandemonium").objectInfo("Enter Boat Portal 60799").duration(1)
			.displayInfo("Boat Portal").build());
		return teleports;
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
	 * {@link #SUMMONED} the cast's runes and ticks, and each says so.
	 */
	static Transport transport(int origin, int destination, int ticks, String to, SailingVessel vessel,
		Supplier<int[]> tiles, int coins)
	{
		Transport summon = coins <= SUMMONED ? SUMMONS.get(SUMMONED - coins) : null;
		String info = to == null ? null : coins > 0
			? String.format("Recover %s (%,d gp), then sail to %s", name(vessel), coins, to)
			: summon != null ? summon.getDisplayInfo().replace("Summon Boat", "Summon " + name(vessel)) + ", then sail to " + to
			: "Sail " + name(vessel) + " to " + to;
		Transport.TransportBuilder builder = new Transport.TransportBuilder().origin(origin).destination(destination)
			.type(TransportType.SAILING)
			.duration(ticks + (coins > 0 ? SailingMooring.RECOVER_TICKS : summon != null ? summon.getDuration() : 0))
			.sailing(new Transport.Sailing(vessel.kind().gameType(), tiles))
			.displayInfo(info);
		if (coins > 0)
			builder.itemRequirements(new TransportItems(List.of(new ItemRequirement(new int[] {ItemID.COINS}, null, null, coins))));
		if (summon != null) builder.itemRequirements(summon.getItemRequirements());
		return builder.build();
	}

	public Collection<Transport> all()
	{
		return all;
	}

	/**
	 * For each different boat, the moorings it can be boarded at, and each way it can be: 0 where one is moored, a
	 * shipwright's fee, or {@link #SUMMONED}.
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
