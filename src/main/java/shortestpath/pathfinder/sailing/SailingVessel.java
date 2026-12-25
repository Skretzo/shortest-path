package shortestpath.pathfinder.sailing;

import java.util.*;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.experimental.Accessors;
import shortestpath.sailing.*;

/**
 * One boat a route can sail: its kind, which sets its hull, its base speed in the game's units
 * ({@link BoatSpeed}), and the restricted sea areas its parts let it enter.
 */
@Getter
@EqualsAndHashCode
@Accessors(fluent = true)
public final class SailingVessel
{
	/** The boat kinds, smallest first, in the order of the game's boat type numbers ({@link SailingBoat#RAFT} on). */
	public enum Kind
	{
		RAFT(0, 0, 128, 384),
		SKIFF(0, 0, 256, 640),
		SLOOP(0, -256, 384, 1280);

		// The game's world-entity bounds, in local units: across, along (negative toward the bow), width and length
		final List<Integer> bounds;
		// The shapes this kind's hull sweeps, by heading, move and side (BoatHull#shape), shared by every search on any
		// thread and never modified. Only as many as there are moves up to BoatSpeed#MAX
		final Map<Long, int[]> shapes = new java.util.concurrent.ConcurrentHashMap<>();
		// How far the hull reaches from the centre of the boat's tile, facing any heading, in tiles
		private final double reach;

		Kind(int boundsX, int boundsY, int boundsWidth, int boundsHeight)
		{
			bounds = List.of(boundsX, boundsY, boundsWidth, boundsHeight);
			// The farthest corner of the rectangle from the tile's centre, and a local unit more for the game's
			// rounding when it turns the hull
			double corner = 0;
			for (int across = -1; across <= 1; across += 2)
			{
				for (int along = -1; along <= 1; along += 2)
				{
					corner = Math.max(corner, Math.hypot(boundsX + across * boundsWidth / 2.0, boundsY + along * boundsHeight / 2.0));
				}
			}
			this.reach = (corner + 1) / 128;
		}

		/** How far the hull reaches from the centre of the boat's tile, facing any heading, in tiles. */
		double reach()
		{
			return reach;
		}

		/** The kind the game's boat type {@code gameType} is, or {@code null} for a boat the router doesn't sail. */
		public static Kind ofGameType(int gameType)
		{
			return gameType >= 0 && gameType < values().length ? values()[gameType] : null;
		}

		/** The standard kind with exactly these bounds, or {@code null}. */
		public static Kind ofBounds(List<Integer> bounds)
		{
			for (Kind kind : values()) if (kind.bounds.equals(bounds)) return kind;
			return null;
		}

		/**
		 * Whether the part for {@code area} can be fitted to a boat of this kind: a raft, by the game's boat tables,
		 * has no keel and no room for an inoculation station.
		 */
		public boolean fits(SeaArea area)
		{
			return this != RAFT || area != SeaArea.CRYSTALLINE && area != SeaArea.FETID;
		}
	}

	private final Kind kind;
	/** Base speed, in {@link BoatSpeed} units. */
	private final int speed;
	/**
	 * The restricted sea areas the boat's parts let it enter; open water it always may. Callers must not modify the set:
	 * it is part of the boat's equality, and boats are map keys.
	 */
	private final Set<SeaArea> areas;
	/** The moves this boat sails at its base speed. */
	@EqualsAndHashCode.Exclude
	private final SailingMoves moves;

	private SailingVessel(Kind kind, int speed, Set<SeaArea> areas, SailingMoves moves)
	{
		this.kind = kind;
		this.speed = speed;
		this.areas = EnumSet.allOf(SeaArea.class);
		this.areas.removeIf(area -> !areas.contains(area) || !kind.fits(area));
		this.moves = moves;
	}

	/**
	 * A boat of {@code kind} at base speed {@code speed} ({@link BoatSpeed} units), with no parts for the restricted
	 * areas.
	 */
	public static SailingVessel of(Kind kind, int speed)
	{
		return new SailingVessel(kind, speed, SeaArea.NONE, SailingMoves.forSpeed(BoatSpeed.tilesPerTick(speed)));
	}

	/**
	 * This boat fitted for {@code areas}: the restricted areas whose parts it has. A part its kind can't take is left
	 * out.
	 */
	public SailingVessel withAreas(Set<SeaArea> areas)
	{
		return new SailingVessel(kind, speed, areas, moves);
	}

	/** Whether the boat may sail into {@code area}; {@code null} is open water. */
	public boolean canEnter(SeaArea area)
	{
		return area == null || areas.contains(area);
	}

	/** Whether the boat on {@code tile} has reached {@code target}: within its hull's reach of it. */
	public boolean reaches(int target, int tile)
	{
		return Tiles.distance(tile, target) <= kind.reach;
	}

}
