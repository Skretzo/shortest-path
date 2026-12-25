package shortestpath.pathfinder;

import java.util.Set;

import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.astar.TeleportCapability;

public class WildernessChecker
{
	/** Whether the tile is in a wilderness teleport band, on any plane. */
	public static boolean isInWilderness(int packedPoint)
	{
		// The level bands reach further north than the above-ground wilderness itself, which ends at y = 3973.
		int y = WorldPointUtil.unpackWorldY(packedPoint);
		return TeleportCapability.at(packedPoint).castLevel() > 0 && (y < 3973 || y >= 9918);
	}

	public static boolean isInWilderness(Set<Integer> packedPoints)
	{
		return packedPoints.stream().anyMatch(WildernessChecker::isInWilderness);
	}
}
