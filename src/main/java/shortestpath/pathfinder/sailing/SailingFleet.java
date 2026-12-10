package shortestpath.pathfinder.sailing;

import java.util.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.experimental.Accessors;
import shortestpath.WorldPointUtil;
import shortestpath.sailing.*;

/**
 * What the router may assume about the player's boats, fixed when the route is asked for: the boats they can board on
 * foot and where, and the boat they are aboard, if any. Every fact comes from the account or the game, never from the
 * Sailing level. A boat stays where it was throughout a route.
 */
@Getter
@Accessors(fluent = true)
public final class SailingFleet
{
	/** No boats: routes walk. */
	public static final SailingFleet NONE = new SailingFleet(List.of(), null);

	/** {@link Boat#boardingCost} for a mooring the boat can't be boarded at. */
	public static final int UNAVAILABLE = -1;

	/** One of the player's boats, and what boarding it at each mooring costs. */
	@Getter
	@Accessors(fluent = true)
	public static final class Boat
	{
		/** {@link #dock} for a boat moored at every mooring. */
		private static final int EVERYWHERE = -2;

		private final SailingVessel vessel;
		/** The game's id of the dock the boat is moored at, or {@link #EVERYWHERE}; matches no mooring if unknown. */
		private final int dock;
		/** Coins to have the boat brought to a shipwright's mooring, or {@link #UNAVAILABLE}. */
		private final int recoveryCost;
		/** The teleport focus fitted, as {@link SailingBoat#getTeleportFocus}. */
		private final int teleportFocus;

		private Boat(SailingVessel vessel, int dock, int recoveryCost, int teleportFocus)
		{
			this.vessel = vessel;
			this.dock = dock;
			this.recoveryCost = recoveryCost;
			this.teleportFocus = teleportFocus;
		}

		/**
		 * A boat moored at the dock with the game's id {@code dock}, which a shipwright can bring to their own mooring
		 * for {@code recoveryCost} coins ({@link #UNAVAILABLE} if not), with the teleport focus {@code teleportFocus}
		 * fitted.
		 */
		public static Boat at(SailingVessel vessel, int dock, int recoveryCost, int teleportFocus)
		{
			return new Boat(vessel, dock, recoveryCost, teleportFocus);
		}

		/**
		 * A boat moored at every mooring: a declared assumption for accounts whose boat positions are not modelled, as
		 * if the boat had been moved to the mooring the route boards at before setting off.
		 */
		public static Boat everywhere(SailingVessel vessel)
		{
			return new Boat(vessel, EVERYWHERE, UNAVAILABLE, 0);
		}

		/** Whether the boat can be boarded at {@code mooring}: it fits there and is moored there or can be brought. */
		public boolean canBoard(SailingMooring mooring)
		{
			return mooring.fits(vessel) && boardingCost(mooring) != UNAVAILABLE;
		}

		/** Whether the boat is moored at {@code mooring}. */
		public boolean mooredAt(SailingMooring mooring)
		{
			return dock != EVERYWHERE && mooring.dock() >= 0 && mooring.dock() == dock;
		}

		/** Coins to board the boat at {@code mooring}: 0 where it is moored, its recovery at a shipwright's, else {@link #UNAVAILABLE}. */
		public int boardingCost(SailingMooring mooring)
		{
			if (dock == EVERYWHERE || mooredAt(mooring)) return 0;
			return mooring.shipwright() ? recoveryCost : UNAVAILABLE;
		}
	}

	/** The boat the player is aboard, and where it is. */
	@Getter
	@Accessors(fluent = true)
	@AllArgsConstructor
	public static final class Aboard
	{
		private final int tile;
		private final SailingVessel vessel;
	}

	/** The boats the player owns and can board on foot. */
	private final List<Boat> boats;
	/** The boat the player is aboard, or {@code null}. */
	private final Aboard aboard;
	public SailingFleet(List<Boat> boats, Aboard aboard)
	{
		this.boats = List.copyOf(boats);
		this.aboard = aboard;
	}

	/** Aboard {@code aboard}, with no other boats. */
	public static SailingFleet aboard(Aboard aboard)
	{
		return new SailingFleet(List.of(), aboard);
	}

	/** This fleet with the player on foot: no boat aboard. */
	public SailingFleet ashore()
	{
		return aboard == null ? this : new SailingFleet(boats, null);
	}

	/**
	 * The player's boats from {@code state}: each boat they own moored at its dock, with its own parts and its hull's
	 * base speed, and the boat they are aboard, if any, which is then not at its dock.
	 *
	 * @param recoveryLimit the most coins a route may spend having a shipwright bring a boat; whether the player has
	 *                      them, carried or banked, is checked like any transport's items
	 */
	public static SailingFleet of(SailingState state, int recoveryLimit)
	{
		List<SailingFleet.Boat> boats = new ArrayList<>();
		for (SailingBoat boat : state.getBoats())
		{
			SailingVessel.Kind kind = SailingVessel.Kind.ofGameType(boat.getType());
			if (kind == null || boat.getSlot() == state.getBoardedSlot()) continue;
			SailingVessel vessel = SailingVessel.of(kind, BoatSpeed.orEstimate(boat.getBaseSpeed())).withAreas(boat.getSeaAreas());
			int cost = boat.getRecoveryCost();
			boolean recoverable = cost > 0 && cost <= recoveryLimit;
			boats.add(SailingFleet.Boat.at(vessel, boat.getDock(), recoverable ? cost : SailingFleet.UNAVAILABLE,
				boat.getTeleportFocus()));
		}
		return new SailingFleet(boats, aboardIn(state));
	}

	/**
	 * The boat the player is aboard, or {@code null} unless it is in the scene and a kind of boat the router sails: by its
	 * world entity's bounds, or else by the boat they last boarded.
	 */
	public static SailingFleet.Aboard aboardIn(SailingState state)
	{
		if (!state.isAboard() || !state.hasBoat() || state.getBoatPoint() == WorldPointUtil.UNDEFINED) return null;
		SailingVessel.Kind kind = aboardKind(state);
		if (kind == null) return null;
		// The restricted sea areas its parts let it enter, from the side panel's resistances
		SailingVessel vessel = SailingVessel.of(kind, BoatSpeed.orEstimate(state.getBaseSpeed())).withAreas(state.getSeaAreas());
		return new SailingFleet.Aboard(state.getBoatPoint(), vessel);
	}

	private static SailingVessel.Kind aboardKind(SailingState state)
	{
		SailingVessel.Kind kind = !state.hasBounds() ? null : SailingVessel.Kind.ofBounds(state.getBoundsX(),
			state.getBoundsY(), state.getBoundsWidth(), state.getBoundsHeight());
		if (kind != null) return kind;
		for (SailingBoat boat : state.getBoats())
		{
			if (boat.getSlot() == state.getBoardedSlot()) return SailingVessel.Kind.ofGameType(boat.getType());
		}
		return null;
	}
}
