package shortestpath;

import net.runelite.api.*;
import net.runelite.api.coords.*;

/**
 * Utility functions for packing, unpacking, and transforming {@link WorldPoint}
 * coordinates as compact {@code int} values.
 * <p>
 * A packed world point encodes {@code x}, {@code y}, and {@code plane} into a
 * single 32-bit integer using:
 *
 * <pre>
 * bits 0..14   : x (15 bits)
 * bits 15..29  : y (15 bits)
 * bits 30..31  : plane (2 bits)
 * </pre>
 * <p>
 * This representation allows efficient storage and hashing of coordinates
 * within the pathfinding data structures.
 */
public class WorldPointUtil
{
	public static final int CHEBYSHEV_DISTANCE_METRIC = 1;
	public static final int EUCLIDEAN_SQUARED_DISTANCE_METRIC = 1414213562;
	public static final int MANHATTAN_DISTANCE_METRIC = 2;
	public static final int UNDEFINED = -1;

	/**
	 * Packs a {@link WorldPoint} into a compact {@code int} encoding.
	 *
	 * @param point world point (may be {@code null}).
	 * @return packed integer value, or {@link #UNDEFINED} if {@code point} is
	 * {@code null}.
	 */
	public static int packWorldPoint(WorldPoint point)
	{
		if (point == null)
		{
			return -1;
		}
		return packWorldPoint(point.getX(), point.getY(), point.getPlane());
	}

	/**
	 * Packs the provided coordinate triple into a single {@code int}.
	 * First 15 bits are {@code x}, next 15 bits are {@code y}, final 2 bits are the
	 * plane.
	 * Values are masked into range; overflow bits are discarded.
	 *
	 * @param x     world x (0..32767 effectively supported).
	 * @param y     world y (0..32767 effectively supported).
	 * @param plane plane (0..3).
	 * @return packed integer representation.
	 */
	public static int packWorldPoint(int x, int y, int plane)
	{
		return (x & 0x7FFF) | ((y & 0x7FFF) << 15) | ((plane & 0x3) << 30);
	}

	/**
	 * Unpacks a packed world point into a new {@link WorldPoint} instance.
	 *
	 * @param packedPoint packed coordinate.
	 * @return decoded {@link WorldPoint}.
	 */
	public static WorldPoint unpackWorldPoint(int packedPoint)
	{
		return new WorldPoint(unpackWorldX(packedPoint), unpackWorldY(packedPoint), unpackWorldPlane(packedPoint));
	}

	/**
	 * Extracts the x component from a packed world point.
	 *
	 * @param packedPoint packed coordinate.
	 * @return x value.
	 */
	public static int unpackWorldX(int packedPoint)
	{
		return packedPoint & 0x7FFF;
	}

	/**
	 * Extracts the y component from a packed world point.
	 *
	 * @param packedPoint packed coordinate.
	 * @return y value.
	 */
	public static int unpackWorldY(int packedPoint)
	{
		return (packedPoint >> 15) & 0x7FFF;
	}

	/**
	 * Extracts the plane component from a packed world point.
	 *
	 * @param packedPoint packed coordinate.
	 * @return plane value (0..3).
	 */
	public static int unpackWorldPlane(int packedPoint)
	{
		return (packedPoint >> 30) & 0x3;
	}

	/**
	 * Offsets a packed world point by {@code (dx, dy)} on the same plane.
	 *
	 * @param packedPoint base packed point.
	 * @param dx          delta x to add.
	 * @param dy          delta y to add.
	 * @return packed point after applying deltas.
	 */
	public static int dxdy(int packedPoint, int dx, int dy)
	{
		int x = unpackWorldX(packedPoint);
		int y = unpackWorldY(packedPoint);
		int z = unpackWorldPlane(packedPoint);
		return packWorldPoint(x + dx, y + dy, z);
	}

	/**
	 * Computes the distance between two packed points using Chebyshev metric
	 * (diagonal = 1).
	 */
	public static int distanceBetween(int previousPacked, int currentPacked)
	{
		return distanceBetween(previousPacked, currentPacked, 1);
	}

	/**
	 * Computes the 2D distance (ignoring plane) between two packed points using
	 * Chebyshev metric (diagonal = 1).
	 */
	public static int distanceBetween2D(int previousPacked, int currentPacked)
	{
		return distanceBetween2D(previousPacked, currentPacked, 1);
	}

	/** The distance between two tiles, or {@link Integer#MAX_VALUE} when they are on different planes. */
	public static int distanceBetween(int previousPacked, int currentPacked, int diagonal)
	{
		return unpackWorldPlane(previousPacked) == unpackWorldPlane(currentPacked)
			? distanceBetween2D(previousPacked, currentPacked, diagonal) : Integer.MAX_VALUE;
	}

	public static int distanceBetween2D(int previousPacked, int currentPacked, int diagonal)
	{
		final int dx = unpackWorldX(previousPacked) - unpackWorldX(currentPacked);
		final int dy = unpackWorldY(previousPacked) - unpackWorldY(currentPacked);

		if (diagonal == CHEBYSHEV_DISTANCE_METRIC)
		{
			return Math.max(Math.abs(dx), Math.abs(dy));
		}
		else if (diagonal == MANHATTAN_DISTANCE_METRIC)
		{
			return Math.abs(dx) + Math.abs(dy);
		}

		return dx * dx + dy * dy;
	}

	public static int fromLocalInstance(Client client, Player localPlayer)
	{
		WorldView worldView = localPlayer.getWorldView();
		int worldViewId = worldView.getId();
		boolean isOnBoat = worldViewId != WorldView.TOPLEVEL;
		if (isOnBoat)
		{
			WorldEntity worldEntity = client.getTopLevelWorldView().worldEntities().byIndex(worldViewId);
			return fromLocalInstance(client, worldEntity.getLocalLocation());
		}
		return fromLocalInstance(client, localPlayer.getLocalLocation());
	}

	/**
	 * The position of the boat the player is on, in the top-level world and in local units (128 per tile,
	 * so the low 7 bits are the position within the tile). Uses the server's position for this tick rather
	 * than the smoothed render position. Returns {@code null} when the player is not on a boat.
	 */
	public static LocalPoint boatLocation(Client client, Player localPlayer)
	{
		WorldEntity boat = boat(client, localPlayer);
		if (boat == null)
		{
			return null;
		}
		LocalPoint target = boat.getTargetLocation();
		return target != null ? target : boat.getLocalLocation();
	}

	/**
	 * The boat the player is on, or {@code null} when the player is not on a boat. The world-view
	 * chain tolerates transient nulls — during a world hop a live player can sit on a world view
	 * that is still being rebuilt.
	 */
	public static WorldEntity boat(Client client, Player localPlayer)
	{
		WorldView worldView = localPlayer.getWorldView();
		if (worldView == null || worldView.getId() == WorldView.TOPLEVEL)
		{
			return null;
		}
		WorldView topLevel = client.getTopLevelWorldView();
		if (topLevel == null || topLevel.worldEntities() == null)
		{
			return null;
		}
		return topLevel.worldEntities().byIndex(worldView.getId());
	}

	/**
	 * The template tile a point in the scene shows, or {@link #UNDEFINED} when its world view is gone
	 * or the point lies outside an instance's scene, where no template chunk covers it.
	 */
	public static int fromLocalInstance(Client client, LocalPoint localPoint)
	{
		WorldView worldView = client.getWorldView(localPoint.getWorldView());
		if (worldView == null || worldView.isInstance() && !localPoint.isInScene())
		{
			return UNDEFINED;
		}
		// Outside an instance the client's own fromLocalInstance reads the top-level view, wrong for a boat's.
		return packWorldPoint(worldView.isInstance() ? WorldPoint.fromLocalInstance(client, localPoint)
			: WorldPoint.fromLocal(worldView, localPoint.getX(), localPoint.getY(), worldView.getPlane()));
	}

	/** Every scene tile that shows the given tile: itself outside an instance, or several inside one. */
	public static PrimitiveIntList toLocalInstance(Client client, int packedPoint)
	{
		WorldView worldView = client.getTopLevelWorldView();
		PrimitiveIntList worldPoints = new PrimitiveIntList(10);
		if (!worldView.isInstance())
		{
			worldPoints.add(packedPoint);
			return worldPoints;
		}
		for (WorldPoint point : WorldPoint.toLocalInstance(worldView, unpackWorldPoint(packedPoint)))
		{
			worldPoints.add(packWorldPoint(point));
		}
		return worldPoints;
	}

	/** The centre of a tile in the scene, or {@code null} when it is outside it or on another plane. */
	public static LocalPoint toLocalPoint(Client client, int packedPoint)
	{
		WorldView worldView = client.getTopLevelWorldView();
		return worldView.getPlane() != unpackWorldPlane(packedPoint) ? null
			: LocalPoint.fromWorld(worldView, unpackWorldX(packedPoint), unpackWorldY(packedPoint));
	}
}
