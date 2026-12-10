package shortestpath.pathfinder.sailing;

import java.util.*;
import java.util.function.Supplier;
import net.runelite.api.gameval.ItemID;
import shortestpath.pathfinder.PathStep;
import shortestpath.requirement.model.*;
import shortestpath.transport.*;

/**
 * Sailing between moorings as ordinary transports: one from a mooring's land tile to another's for each boat of the
 * fleet that can be boarded there and has a stored leg ({@link SailingLegs}) between them, costing boarding, the leg
 * and docking. Every sailing transport is made by {@link #transport}: it carries its boat and how to draw it
 * ({@link Transport#getSailing}), and a boat a shipwright must bring needs the fee in coins, like any transport's items.
 */
public final class SailingTransports
{
	public static final SailingTransports NONE = new SailingTransports(List.of(), Map.of());

	private final List<Transport> all;
	private final Map<SailingVessel, Map<SailingMooring, Integer>> boardings;

	private SailingTransports(List<Transport> all, Map<SailingVessel, Map<SailingMooring, Integer>> boardings)
	{
		this.all = all;
		this.boardings = boardings;
	}

	public static SailingTransports of(SailingFleet fleet, Collection<SailingMooring> moorings, SailingLegs stored)
	{
		if (fleet.boats().isEmpty() || !stored.present()) return NONE;
		Map<SailingVessel, Map<SailingMooring, Integer>> boardings = new LinkedHashMap<>();
		for (SailingFleet.Boat boat : fleet.boats())
		{
			for (SailingMooring mooring : moorings)
			{
				if (!boat.canBoard(mooring) || !stored.hasLegs(boat.vessel(), mooring)) continue;
				boardings.computeIfAbsent(boat.vessel(), k -> new LinkedHashMap<>())
					.merge(mooring, boat.boardingCost(mooring), Math::min);
			}
		}
		List<Transport> all = new ArrayList<>();
		boardings.forEach((vessel, from) -> from.forEach((mooring, coins) ->
			all.addAll(legs(vessel, mooring, moorings, stored, mooring.boardedFrom(coins), mooring.boardTicks(coins), coins))));
		return new SailingTransports(all, boardings);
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
	 * first bring ({@code coins} above 0) needs the coins and {@link SailingMooring#RECOVER_TICKS} more, and says so.
	 */
	static Transport transport(int origin, int destination, int ticks, String to, SailingVessel vessel,
		Supplier<int[]> tiles, int coins)
	{
		String info = to == null ? null : coins > 0
			? String.format("Recover %s (%,d gp), then sail to %s", name(vessel), coins, to) : "Sail " + name(vessel) + " to " + to;
		Transport.TransportBuilder builder = new Transport.TransportBuilder().origin(origin).destination(destination)
			.type(TransportType.SAILING).duration(coins > 0 ? ticks + SailingMooring.RECOVER_TICKS : ticks)
			.sailing(new Transport.Sailing(vessel.kind().gameType(), tiles))
			.displayInfo(info);
		if (coins > 0)
			builder.itemRequirements(new TransportItems(List.of(new ItemRequirement(new int[] {ItemID.COINS}, null, null, coins))));
		return builder.build();
	}

	public Collection<Transport> all()
	{
		return all;
	}

	/**
	 * For each different boat, the moorings it can be boarded at with the fewest coins to do so: 0 where one is moored,
	 * else a shipwright's fee.
	 */
	Map<SailingVessel, Map<SailingMooring, Integer>> boardings()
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
