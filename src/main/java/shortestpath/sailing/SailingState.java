package shortestpath.sailing;

import java.util.*;
import lombok.*;
import lombok.experimental.Accessors;

import shortestpath.WorldPointUtil;

/**
 * One snapshot of the plugin's sailing state, captured on the client
 * thread and published as a single volatile reference so readers on other
 * threads never observe a torn mix of fields from different refreshes. It
 * never changes once published, but its area set and boat list are not
 * wrapped against changes: callers must not modify them. The
 * varbit side carries the boarded-boat flag, the raw side-panel speed
 * values (in the game's own units) and the restricted sea areas the boarded
 * boat's parts let it enter; the entity side carries the boarded
 * boat's hull bounds, packed world point and in-tile pivot.
 * Deliberately plain values only — no {@code Client},
 * {@code WorldEntity}, {@code LocalPoint}, or hull-type references — so the
 * sailing package never couples to the entity graph or the search engine.
 *
 * <p>Equality covers what a route depends on. The boat's position is left out
 * on purpose: ordinary boat movement never changes a route's sailing inputs,
 * and an unequal snapshot plans the route again.
 */
@Getter
@AllArgsConstructor(access = AccessLevel.PACKAGE)
@EqualsAndHashCode
public final class SailingState
{
	/**
	 * The never-refreshed snapshot: not aboard, no boat, no bounds, every
	 * numeric field at its documented empty value ({@code boatPoint} =
	 * {@link WorldPointUtil#UNDEFINED}, the rest 0).
	 */
	public static final SailingState EMPTY = new SailingState(
		false, 0, SeaArea.NONE, List.of(), 0, false, List.of(), WorldPointUtil.UNDEFINED, 0, 0);

	/** Whether the boarded-boat varbit reported the player on a boat. */
	private final boolean aboard;
	/** Raw {@code SAILING_SIDEPANEL_BOAT_BASESPEED} varbit value, in 1/128ths of a tile per tick. */
	private final int baseSpeed;
	/**
	 * The restricted sea areas the boarded boat's parts let it enter, from the side panel's resistances; none when
	 * not aboard.
	 */
	private final Set<SeaArea> seaAreas;
	/** The boats the player owns, from their slots' varbits ({@link SailingBoat}). */
	private final List<SailingBoat> boats;
	/** The slot of the boat the player is aboard, or 0 when not aboard one of their own. */
	private final int boardedSlot;
	/** Whether the entity-graph boat lookup resolved (the boat is in the scene). */
	@Getter @Accessors(fluent = true)
	private final boolean hasBoat;
	/** The boat's hull bounds in its entity config: across, along, width and length; empty when it didn't resolve. */
	private final List<Integer> bounds;
	/** Packed world point of the boat's location, or {@link WorldPointUtil#UNDEFINED} when there is none. */
	@EqualsAndHashCode.Exclude
	private final int boatPoint;
	/** The boat's position within its tile in local units, signed from the tile centre; 0 when there is no boat point. */
	@EqualsAndHashCode.Exclude
	private final int pivotX, pivotY;
}
