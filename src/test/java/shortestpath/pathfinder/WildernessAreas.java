package shortestpath.pathfinder;

import java.util.Set;

import net.runelite.api.coords.WorldArea;
import shortestpath.WorldPointUtil;

/** The wilderness as plain areas: the reference the production bands are checked against. */
public class WildernessAreas
{

	private static final WorldArea WILDERNESS_ABOVE_GROUND = new WorldArea(2944, 3525, 448, 448, 0);
	private static final WorldArea WILDERNESS_UNDERGROUND = new WorldArea(2944, 9918, 518, 458, 0);

	private static final WorldArea FEROX_ENCLAVE_1 = new WorldArea(3123, 3622, 2, 10, 0);
	private static final WorldArea FEROX_ENCLAVE_2 = new WorldArea(3125, 3617, 16, 23, 0);
	private static final WorldArea FEROX_ENCLAVE_3 = new WorldArea(3138, 3636, 18, 10, 0);
	private static final WorldArea FEROX_ENCLAVE_4 = new WorldArea(3141, 3625, 14, 11, 0);
	private static final WorldArea FEROX_ENCLAVE_5 = new WorldArea(3141, 3619, 7, 6, 0);
	private static final WorldArea FEROX_ENCLAVE_UNDERGROUND = new WorldArea(3158, 10022, 18, 23, 0);

	private static final WorldArea NOT_WILDERNESS_1 = new WorldArea(2997, 3525, 34, 9, 0);
	private static final WorldArea NOT_WILDERNESS_2 = new WorldArea(3005, 3534, 21, 10, 0);
	private static final WorldArea NOT_WILDERNESS_3 = new WorldArea(3000, 3534, 5, 5, 0);
	private static final WorldArea NOT_WILDERNESS_4 = new WorldArea(3031, 3525, 2, 2, 0);

	private static final WorldArea WILDERNESS_ABOVE_GROUND_LEVEL_20 = new WorldArea(2944, 3680, 448, 448, 0);
	private static final WorldArea WILDERNESS_ABOVE_GROUND_LEVEL_30 = new WorldArea(2944, 3760, 448, 448, 0);
	private static final WorldArea WILDERNESS_UNDERGROUND_LEVEL_20 = new WorldArea(2944, 10075, 518, 301, 0);
	private static final WorldArea WILDERNESS_UNDERGROUND_LEVEL_30 = new WorldArea(2944, 10155, 518, 221, 0);

	public static boolean isInWilderness(int packedPoint)
	{
		return distanceToArea2D(packedPoint, WILDERNESS_ABOVE_GROUND) == 0
			&& distanceToArea2D(packedPoint, FEROX_ENCLAVE_1) != 0
			&& distanceToArea2D(packedPoint, FEROX_ENCLAVE_2) != 0
			&& distanceToArea2D(packedPoint, FEROX_ENCLAVE_3) != 0
			&& distanceToArea2D(packedPoint, FEROX_ENCLAVE_4) != 0
			&& distanceToArea2D(packedPoint, FEROX_ENCLAVE_5) != 0
			&& distanceToArea2D(packedPoint, NOT_WILDERNESS_1) != 0
			&& distanceToArea2D(packedPoint, NOT_WILDERNESS_2) != 0
			&& distanceToArea2D(packedPoint, NOT_WILDERNESS_3) != 0
			&& distanceToArea2D(packedPoint, NOT_WILDERNESS_4) != 0
			|| distanceToArea2D(packedPoint, WILDERNESS_UNDERGROUND) == 0
			&& distanceToArea2D(packedPoint, FEROX_ENCLAVE_UNDERGROUND) != 0;
	}

	public static boolean isInWilderness(Set<Integer> packedPoints)
	{
		for (int packedPoint : packedPoints)
		{
			if (isInWilderness(packedPoint))
			{
				return true;
			}
		}
		return false;
	}

	public static boolean isInLevel20Wilderness(int packedPoint)
	{
		return distanceToArea2D(packedPoint, WILDERNESS_ABOVE_GROUND_LEVEL_20) == 0
			|| distanceToArea2D(packedPoint, WILDERNESS_UNDERGROUND_LEVEL_20) == 0;
	}

	public static boolean isInLevel30Wilderness(int packedPoint)
	{
		return distanceToArea2D(packedPoint, WILDERNESS_ABOVE_GROUND_LEVEL_30) == 0
			|| distanceToArea2D(packedPoint, WILDERNESS_UNDERGROUND_LEVEL_30) == 0;
	}

	/**
	 * 2D distance (Chebyshev) from a packed point to a {@link WorldArea} ignoring
	 * plane, equivalent to
	 * {@link WorldArea#distanceTo(WorldPoint)} semantics in 2D.
	 */
	public static int distanceToArea2D(int packedPoint, WorldArea area)
	{
		final int y = WorldPointUtil.unpackWorldY(packedPoint);
		final int x = WorldPointUtil.unpackWorldX(packedPoint);
		final int areaMaxX = area.getX() + area.getWidth() - 1;
		final int areaMaxY = area.getY() + area.getHeight() - 1;
		final int dx = Math.max(Math.max(area.getX() - x, 0), x - areaMaxX);
		final int dy = Math.max(Math.max(area.getY() - y, 0), y - areaMaxY);

		return Math.max(dx, dy);
	}
}
