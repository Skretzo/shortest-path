package shortestpath.pathfinder.sailing;

import shortestpath.sailing.SeaArea;
import java.util.ArrayList;
import java.util.List;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.PathStep;
import shortestpath.sailing.BoatSpeed;

/** Sails one leg in a test, as a route at sea is drawn: from a boat tile until its hull covers a target. */
final class TestSail
{
	// How far round the start and the target the way may go, in tiles: room for the tests' detours
	private static final int MARGIN = 96;

	private TestSail()
	{
	}

	/**
	 * The boat's tile at the start and after each move, from {@code start} until its hull covers {@code target}: the
	 * {@link SteeredSearch}'s path for a boat of {@code kind} with every part at the speed {@code moves} are for, within
	 * {@link #MARGIN} tiles of the box round both; null if there is none.
	 */
	static List<PathStep> sail(CollisionMap map, SailingMoves moves, SailingVessel.Kind kind, int start, int target)
	{
		SailingVessel vessel = SailingVessel.of(kind, speedOf(moves)).withAreas(SeaArea.ALL);
		int x0 = Math.min(WorldPointUtil.unpackWorldX(start), WorldPointUtil.unpackWorldX(target)) - MARGIN;
		int x1 = Math.max(WorldPointUtil.unpackWorldX(start), WorldPointUtil.unpackWorldX(target)) + MARGIN;
		int y0 = Math.min(WorldPointUtil.unpackWorldY(start), WorldPointUtil.unpackWorldY(target)) - MARGIN;
		int y1 = Math.max(WorldPointUtil.unpackWorldY(start), WorldPointUtil.unpackWorldY(target)) + MARGIN;
		// No estimate: every tile in the box is 0 ticks from the end, as far as the search knows
		SteeredSearch.Estimate inBox = tile -> WorldPointUtil.unpackWorldX(tile) >= x0 && WorldPointUtil.unpackWorldX(tile) <= x1
			&& WorldPointUtil.unpackWorldY(tile) >= y0 && WorldPointUtil.unpackWorldY(tile) <= y1 ? 0 : SteeredSearch.NO_ROUTE;
		SteeredSearch search = new SteeredSearch(map, SeaFlags.of(map), vessel, SeaGate.NONE);
		BoatHull cover = new BoatHull(vessel);
		SteeredSearch.Path sailed = search.sail(new int[] {start}, -1, inBox,
			(tile, facing) -> covers(cover, target, tile, facing), SteeredSearch.NO_ROUTE - 1, Integer.MAX_VALUE, () -> false);
		search.release();
		if (sailed == null) return null;
		List<PathStep> path = new ArrayList<>();
		for (int tile : sailed.tiles) path.add(PathStep.sailing(tile, BankVisitState.CARRIED));
		return path;
	}

	/** The heading of the move of {@code moves} that goes (dx, dy) tiles, or -1 if there is none. */
	static int headingOf(SailingMoves moves, int dx, int dy)
	{
		int move = moves.indexOf(dx, dy);
		return move < 0 ? -1 : moves.heading(move);
	}

	/** Whether {@code hull}, on a tile facing {@code heading}, overlaps the tile (dx, dy) tiles from it by more than touching. */
	static boolean overlaps(BoatHull hull, int heading, int dx, int dy)
	{
		int[] shape = hull.shape(heading, 0, 0, 0);
		int row = dy - shape[0];
		return row >= 0 && row < BoatHull.rows(shape) && dx >= shape[1 + 2 * row] && dx <= shape[2 + 2 * row];
	}

	/** Whether {@code hull} can be on tile (x, y, z) facing some heading. */
	static boolean fits(BoatHull hull, CollisionMap map, int x, int y, int z)
	{
		for (int heading = 0; heading < SailingMoves.HEADINGS; heading++)
			if (hull.canMove(map, x, y, z, heading, 0, 0)) return true;
		return false;
	}

	// Whether hull on tile facing heading (-1 any) covers target
	private static boolean covers(BoatHull hull, int target, int tile, int heading)
	{
		int dx = WorldPointUtil.unpackWorldX(target) - WorldPointUtil.unpackWorldX(tile);
		int dy = WorldPointUtil.unpackWorldY(target) - WorldPointUtil.unpackWorldY(tile);
		for (int facing = 0; facing < 16; facing++) if ((heading < 0 || facing == heading) && overlaps(hull, facing, dx, dy)) return true;
		return false;
	}

	// The base speed, in BoatSpeed units, that moves were made for
	private static int speedOf(SailingMoves moves)
	{
		for (int speed = 1; speed <= BoatSpeed.MAX; speed++)
		{
			SailingMoves at = SailingMoves.forSpeed(BoatSpeed.tilesPerTick(speed));
			boolean same = at.size() == moves.size();
			for (int m = 0; same && m < moves.size(); m++)
				same = at.dx(m) == moves.dx(m) && at.dy(m) == moves.dy(m) && at.ticks(m) == moves.ticks(m);
			if (same) return speed;
		}
		throw new IllegalArgumentException("no base speed has these moves");
	}
}
