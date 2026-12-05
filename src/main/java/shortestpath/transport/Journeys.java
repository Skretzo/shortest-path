package shortestpath.transport;

import shortestpath.WorldPointUtil;

/**
 * Which transports a player would see as a choice of route. A teleport or a ship is; a door, a
 * stair or a short jump is not, because it doesn't change which way the player goes.
 */
public final class Journeys
{
	/** A transport moving at most this many tiles is a door, a stair or a step. */
	private static final int MAX_LOCAL_TILES = 8;

	private Journeys()
	{
	}

	/** Whether {@code transport} is a teleport, or moves the player more than eight tiles. */
	public static boolean isJourney(Transport transport)
	{
		int origin = transport.getOrigin();
		if (origin == Transport.UNDEFINED_ORIGIN || origin == Transport.LOCATION_PERMUTATION) return true;
		int destination = transport.getDestination();
		return Math.max(Math.abs(WorldPointUtil.unpackWorldX(origin) - WorldPointUtil.unpackWorldX(destination)),
			Math.abs(WorldPointUtil.unpackWorldY(origin) - WorldPointUtil.unpackWorldY(destination)))
			> MAX_LOCAL_TILES;
	}
}
