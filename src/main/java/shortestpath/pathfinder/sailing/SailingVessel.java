package shortestpath.pathfinder.sailing;

import java.util.*;
import lombok.Getter;
import lombok.experimental.Accessors;
import shortestpath.sailing.*;

/**
 * One boat a route can sail: its kind, which sets its hull, its base speed in the game's units
 * ({@link BoatSpeed}), and the restricted sea areas its parts let it enter.
 */
@Getter
@Accessors(fluent = true)
public final class SailingVessel
{
	/** The boat kinds, smallest first. */
	public enum Kind
	{
		RAFT(SailingBoat.RAFT, 0, 0, 128, 384),
		SKIFF(SailingBoat.SKIFF, 0, 0, 256, 640),
		SLOOP(SailingBoat.SLOOP, 0, -256, 384, 1280);

		/** The game's number for the boat type, as a boat slot's type varbit and the sailing_boat table hold it. */
		private final int gameType;
		// The game's world-entity bounds, in local units: across, along (negative toward the bow), width and length
		private final int boundsX, boundsY, boundsWidth, boundsHeight;
		// How far the hull reaches from the centre of the boat's tile, facing any heading, in tiles
		private final double reach;

		Kind(int gameType, int boundsX, int boundsY, int boundsWidth, int boundsHeight)
		{
			this.gameType = gameType;
			this.boundsX = boundsX;
			this.boundsY = boundsY;
			this.boundsWidth = boundsWidth;
			this.boundsHeight = boundsHeight;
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

		/** The game's world-entity bounds: across, along, width and length, in local units. */
		int[] bounds()
		{
			return new int[] {boundsX, boundsY, boundsWidth, boundsHeight};
		}

		/** How far the hull reaches from the centre of the boat's tile, facing any heading, in tiles. */
		double reach()
		{
			return reach;
		}

		/** The kind the game's boat type {@code gameType} is, or {@code null} for a boat the router doesn't sail. */
		public static Kind ofGameType(int gameType)
		{
			for (Kind kind : values()) if (kind.gameType == gameType) return kind;
			return null;
		}

		/** The standard kind with exactly these bounds, or {@code null}. */
		public static Kind ofBounds(int boundsX, int boundsY, int boundsWidth, int boundsHeight)
		{
			for (Kind kind : values())
			{
				if (kind.boundsX == boundsX && kind.boundsY == boundsY && kind.boundsWidth == boundsWidth
					&& kind.boundsHeight == boundsHeight) return kind;
			}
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
	/** The restricted sea areas the boat's parts let it enter; open water it always may. */
	private final Set<SeaArea> areas;
	/** The moves this boat sails at its base speed. */
	private final SailingMoves moves;

	private SailingVessel(Kind kind, int speed, Set<SeaArea> areas, SailingMoves moves)
	{
		this.kind = kind;
		this.speed = speed;
		Set<SeaArea> fitted = EnumSet.noneOf(SeaArea.class);
		for (SeaArea area : areas)
		{
			if (kind.fits(area)) fitted.add(area);
		}
		this.areas = Collections.unmodifiableSet(fitted);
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

	/** This boat with every part its kind can take. */
	public SailingVessel fullyFitted()
	{
		return withAreas(SeaArea.ALL);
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

	@Override
	public boolean equals(Object other)
	{
		if (!(other instanceof SailingVessel)) return false;
		SailingVessel vessel = (SailingVessel) other;
		return kind == vessel.kind && speed == vessel.speed && areas.equals(vessel.areas);
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(kind, speed, areas);
	}

	@Override
	public String toString()
	{
		return kind + "@" + BoatSpeed.tilesPerTick(speed) + (areas.isEmpty() ? "" : areas.toString());
	}
}
