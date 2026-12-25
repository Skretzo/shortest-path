package shortestpath.sailing;

import java.util.*;
import lombok.Value;

/**
 * One boat the player owns, as its slot's varbits describe it: what kind it is, the dock it is moored at, the
 * restricted sea areas its parts let it enter and its base speed. Plain values only, like {@link SailingState}.
 */
@Value
public class SailingBoat
{
	/** The game's boat types the router sails, as a slot's type varbit and the sailing_boat table number them. */
	public static final int RAFT = 0, SKIFF = 1, SLOOP = 2;
	/** A slot's teleport focus varbit: a basic focus lets Summon Boat bring the boat, a greater one also lets the player teleport to it. */
	public static final int BASIC_FOCUS = 1, GREATER_FOCUS = 2;
	/** A slot's port varbit when the boat isn't at a dock: it is lost at sea, it capsized, or it was bottled. */
	public static final int DOCK_LOST = 253, DOCK_CAPSIZED = 254, DOCK_BOTTLED = 255;

	/** The boat's slot, 1 to 5, as the game numbers them. */
	int slot;
	/** The game's boat type: {@link #RAFT}, {@link #SKIFF} or {@link #SLOOP}, or one the router doesn't sail. */
	int type;
	/** The game's id of the dock the boat is moored at. */
	int dock;
	/** The restricted sea areas the boat's parts let it enter. Callers must not modify the set. */
	Set<SeaArea> seaAreas;
	/** Base speed in 1/128ths of a tile per tick, from the hull. */
	int baseSpeed;
	/** Coins to recover this boat, or -1 when its price is unknown. */
	int recoveryCost;
	/** The teleport focus fitted: 0 for none, {@link #BASIC_FOCUS} or {@link #GREATER_FOCUS}. */
	int teleportFocus;

}
