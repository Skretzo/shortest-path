package shortestpath.pathfinder.sailing;

import java.util.List;
import java.util.function.BiPredicate;
import lombok.Getter;
import lombok.experimental.Accessors;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.transport.Transport;

/**
 * One query's sailing capability: what the router needs to know about the player's sailing, prepared from the
 * account before the search. The moorings are those whose requirements the account meets; the fleet says which
 * boats can be boarded where, and which the player is aboard; each boat carries its speed and the restricted sea areas
 * its parts let it enter ({@link SailingVessel}).
 */
@Getter
@Accessors(fluent = true)
public final class PreparedSailingCapability
{
	public static final PreparedSailingCapability NONE = new PreparedSailingCapability(SailingFleet.NONE, List.of(),
		SailingTransports.NONE, (transport, banked) -> true);

	private final SailingFleet fleet;
	/** The moorings the account may dock at. */
	private final List<SailingMooring> moorings;
	/** The account's transports between moorings, and where each boat can be boarded. */
	private final SailingTransports transports;
	/** Whether a transport's items, such as a shipwright's fee, are had in a bank layer, as for any transport. */
	private final BiPredicate<Transport, BankVisitState> usable;

	public PreparedSailingCapability(SailingFleet fleet, List<SailingMooring> moorings, SailingTransports transports,
		BiPredicate<Transport, BankVisitState> usable)
	{
		this.fleet = fleet;
		this.moorings = List.copyOf(moorings);
		this.transports = transports;
		this.usable = usable;
	}

	/** The same capability for a route that starts on foot, wherever the player is. */
	public PreparedSailingCapability onFoot()
	{
		return fleet.aboard() == null ? this : new PreparedSailingCapability(fleet.ashore(), moorings, transports, usable);
	}

	/** Whether any route can sail: the player is aboard, or some boat can be boarded somewhere. */
	public boolean active()
	{
		return fleet.aboard() != null || !transports.boardings().isEmpty();
	}
}
