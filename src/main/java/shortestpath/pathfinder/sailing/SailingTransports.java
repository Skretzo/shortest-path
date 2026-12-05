package shortestpath.pathfinder.sailing;

import java.util.*;
import net.runelite.api.gameval.ItemID;
import shortestpath.requirement.model.*;
import shortestpath.transport.*;

/**
 * Sailing between moorings as ordinary transports: one from a mooring's land tile to another's for each different boat
 * of the fleet that can be boarded there and has a stored leg ({@link SailingLegs}) between them, costing boarding, the
 * leg and docking. A boat a shipwright must bring needs the fee in coins, like any transport's items. Each transport
 * keeps its leg, for drawing.
 */
public final class SailingTransports
{
	public static final SailingTransports NONE = new SailingTransports(Map.of(), Map.of());

	private final Map<Transport, SailingLegs.Leg> legs;
	// The shipwright's fee each needs, for those that need one
	private final Map<Transport, Integer> fees;
	// The legs by what their transport is: a route may carry an equal transport from an earlier refresh, as the search
	// keeps its prepared graph while the account's transports are unchanged
	private final Map<String, SailingLegs.Leg> byKey = new HashMap<>();

	private SailingTransports(Map<Transport, SailingLegs.Leg> legs, Map<Transport, Integer> fees)
	{
		this.legs = legs;
		this.fees = fees;
		legs.forEach((transport, leg) -> byKey.put(key(transport), leg));
	}

	private static String key(Transport transport)
	{
		return transport.getOrigin() + ":" + transport.getDestination() + ":" + transport.getDuration() + ":"
			+ transport.getDisplayInfo();
	}

	public static SailingTransports of(SailingFleet fleet, Collection<SailingMooring> moorings, SailingLegs stored)
	{
		if (fleet.boats().isEmpty() || !stored.present()) return NONE;
		Map<Transport, SailingLegs.Leg> legs = new IdentityHashMap<>();
		Map<Transport, Integer> fees = new IdentityHashMap<>();
		Set<String> keys = new HashSet<>();
		for (Map.Entry<SailingVessel, Map<SailingMooring, Integer>> boat : boardings(fleet, moorings, stored).entrySet())
		{
			SailingVessel vessel = boat.getKey();
			for (Map.Entry<SailingMooring, Integer> from : boat.getValue().entrySet())
			{
				for (SailingMooring to : moorings)
				{
					if (to == from.getKey() || !to.fits(vessel)) continue;
					SailingLegs.Leg leg = stored.leg(vessel, from.getKey(), to);
					if (leg == null) continue;
					Transport transport = new Transport.TransportBuilder().origin(from.getKey().landTile())
						.destination(to.landTile()).type(TransportType.SAILING)
						.duration(SailingMooring.BOARD_TICKS + SailingLegs.ticks(leg, vessel) + SailingMooring.DISEMBARK_TICKS)
						.displayInfo("Sail " + name(vessel) + " to " + to.name()).build();
					Transport offered = withRecovery(transport, from.getValue());
					// Two boats can give equal transports, which the search can't tell apart: keep one, so a transport
					// from an earlier refresh finds its own leg
					if (!keys.add(key(offered))) continue;
					legs.put(offered, leg);
					if (from.getValue() > 0) fees.put(offered, from.getValue());
				}
			}
		}
		return new SailingTransports(legs, fees);
	}

	/**
	 * For each different boat, the moorings it can be boarded at with the fewest coins to do so: 0 where one is moored,
	 * else a shipwright's fee.
	 */
	static Map<SailingVessel, Map<SailingMooring, Integer>> boardings(SailingFleet fleet, Collection<SailingMooring> moorings,
		SailingLegs stored)
	{
		Map<SailingVessel, Map<SailingMooring, Integer>> boardings = new LinkedHashMap<>();
		for (SailingFleet.Boat boat : fleet.boats())
		{
			for (SailingMooring mooring : moorings)
			{
				int coins = boat.boardingCost(mooring);
				if (coins == SailingFleet.UNAVAILABLE || !mooring.fits(boat.vessel()) || stored.launch(boat.vessel(), mooring) < 0)
					continue;
				boardings.computeIfAbsent(boat.vessel(), k -> new LinkedHashMap<>()).merge(mooring, coins, Math::min);
			}
		}
		return boardings;
	}

	public Collection<Transport> all()
	{
		return legs.keySet();
	}

	/** The coins a shipwright asks before {@code transport} can be taken: 0 for a boat moored there. */
	public int fee(Transport transport)
	{
		return fees.getOrDefault(transport, 0);
	}

	/** The stored leg {@code transport} sails, or null if it is no transport of these. */
	SailingLegs.Leg leg(Transport transport)
	{
		SailingLegs.Leg leg = legs.get(transport);
		return leg != null || transport.getType() == null || !transport.getType().isSailing() ? leg : byKey.get(key(transport));
	}

	static String name(SailingVessel vessel)
	{
		return vessel.kind().name().toLowerCase(Locale.ROOT);
	}

	/**
	 * {@code transport} for a boat a shipwright must first bring to the mooring for {@code cost} coins: it then needs
	 * the coins, and says so. Unchanged for a boat already moored there ({@code cost} 0).
	 */
	static Transport withRecovery(Transport transport, int cost)
	{
		if (cost <= 0) return transport;
		return transport.withItemRequirements(TransportItems.merge(
			transport.getItemRequirements(), new TransportItems(List.of(
				new ItemRequirement(new int[]{ItemID.COINS}, null, null, cost)))))
			.withDisplayInfo("Recover boat (" + cost + " gp), then " + transport.getDisplayInfo());
	}
}
