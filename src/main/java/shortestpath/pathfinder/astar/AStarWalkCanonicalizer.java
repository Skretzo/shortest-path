package shortestpath.pathfinder.astar;

import java.util.*;
import java.util.function.*;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.experimental.Accessors;
import shortestpath.*;
import shortestpath.pathfinder.*;
import shortestpath.transport.Transport;

/**
 * Rewrites the walking legs of an A* route into the tiles the game's own walking takes when the
 * player clicks along them, without changing what the route costs or does.
 * <p>
 * The A* search minimises route cost only. Walking costs one tick in each of the eight
 * directions, so a walking leg usually has many equally cheap realisations, and the search
 * returns whichever its queue order found. The player does not walk tiles, though; they click a
 * tile, and the game runs a breadth-first search over a 128x128 window centred on them,
 * expanding neighbours in the order W, E, S, N, SW, SE, NW, NE, and walks the path traced back
 * from the clicked tile along each tile's first discoverer.
 * <p>
 * Each leg is walked end to end. A breadth-first search from the leg's start, in the game's order,
 * explores only the tiles that can lie on a walk of the leg's length (a tile's distance from the
 * start plus a straight walk to the end must fit), so the path traced back from the end through
 * each tile's first discoverer is the game's own walk to it, whatever detour the A* search took.
 * Every stretch of it is also the game's path between its own two tiles, so the player can click
 * along it. The clicks are placed afterwards: from each tile, the furthest one in a
 * {@link #CLICK_RADIUS minimap click's reach} whose path needs at most {@link #MAX_CHECKPOINTS}
 * checkpoint tiles, which the game would walk only up to the 25th corner. Steps the search's
 * {@link SearchRestrictions} gate off are not taken, since the game does not know those gates and
 * keeping the search's step preserves both the cost and the restriction. A leg no game walk
 * matches in length keeps the search's steps, and so does a step no click realises: the search's
 * own step onto a blocked transport origin, and the game's first step on its way off a blocked
 * tile a transport landed on. Legs keep their length and their first tile, so every other step of
 * the route, and the route's cost, are unchanged.
 * <p>
 * A leg need not end on the tile the search chose. The leg before a global teleport may end on any
 * tile the teleport can be cast from, and the leg before a transport on any origin of the same
 * action (the prepared account's local action class). It ends on the first such tile the game's
 * search discovers at exactly the leg's length, so the cost is unchanged; a qualifying tile nearer
 * than that is never taken, and without one the leg ends on the search's own end tile. Every other leg keeps its end tile: the
 * final destination, a bank visit, or a transport taken straight after banking.
 */
@Accessors(fluent = true)
public final class AStarWalkCanonicalizer
{
	/** Roughly the reach of a minimap click, in tiles. */
	static final int CLICK_RADIUS = 35;

	/**
	 * Checkpoint tiles the client keeps for one click's walk: the direction-change corners of
	 * the path plus the destination. A click needing more is walked only up to the 25th
	 * checkpoint and the player stops short, so a click never spans more.
	 */
	private static final int MAX_CHECKPOINTS = 25;

	private static final int UNVISITED = -1;

	private final CollisionMap map;
	private final PreparedRoutingAccount account;
	private final SearchRestrictions restrictions;
	/** The rewritten route, as long as the search's and with the same steps outside its walking legs. */
	@Getter private final List<PathStep> path;
	/**
	 * Ascending indices into {@link #path()} of the tiles to click, one per click. Every
	 * index is a real click: the game's own walking path lands on that tile.
	 */
	@Getter private final List<Integer> clickPoints = new ArrayList<>();
	/**
	 * Ascending indices into {@link #path()} of the steps no in-game click realises, such as
	 * onto a blocked transport origin or off a blocked landing; they are not clicks.
	 */
	@Getter private final List<Integer> keptStepIndices = new ArrayList<>();

	/**
	 * @param restrictions the search's positional gates: the in-game paths must obey them too, or a
	 * leg could be drawn through tiles the forward search was not allowed to enter
	 */
	public AStarWalkCanonicalizer(CollisionMap map, PreparedRoutingAccount account, SearchRestrictions restrictions,
		AStarRoute route)
	{
		this.map = map;
		this.account = account;
		this.restrictions = restrictions;
		path = new ArrayList<>(route.steps());
		for (int i = 1, start = 0; i <= path.size(); i++)
		{
			if (i < path.size() && isWalk(route, i)) continue;
			if (i - 1 > start) rewriteLeg(start, i - 1, goal(route, i - 1));
			start = i;
		}
	}

	/** Whether step {@code index} is a walking move from the previous step: every other way there leaves its mark. */
	private static boolean isWalk(AStarRoute route, int index)
	{
		PathStep to = route.steps().get(index);
		return route.arrival(index) == AStarRoute.FROM_STEP && to.getTransport() == null
			&& route.steps().get(index - 1).getBankVisitState() == to.getBankVisitState();
	}

	/**
	 * The tiles the leg ending at step {@code end} may end on instead of there, given the route's
	 * next action; {@code null} when it has to end where it does.
	 */
	private IntPredicate goal(AStarRoute route, int end)
	{
		List<PathStep> steps = route.steps();
		PathStep last = steps.get(end);
		int tile = last.getPackedPosition();
		if (end + 1 == steps.size()) return null;
		byte arrival = route.arrival(end + 1);
		if (arrival != AStarRoute.FROM_STEP)
		{
			// A global teleport: castable anywhere its hub's capability is.
			TeleportCapability capability = AStarRoute.hubCapability(arrival);
			return TeleportCapability.at(tile).allows(capability)
				? other -> TeleportCapability.at(other).allows(capability) : null;
		}
		PathStep next = steps.get(end + 1);
		// A bank visit, or a transport taken with banked items straight after it, stays where it is.
		if (next.getBankVisitState() != last.getBankVisitState()) return null;
		int[] origins = actionOrigins(tile, next.getPackedPosition(), route.cost(end + 1) - route.cost(end),
			last.getBankVisitState());
		return origins == null ? null : other -> IntArrays.contains(origins, other);
	}

	/**
	 * The origins of the local transport action from {@code origin} to {@code destination} that cost
	 * {@code cost}, or {@code null} unless exactly one action matches.
	 */
	private int[] actionOrigins(int origin, int destination, int cost, BankVisitState banked)
	{
		PreparedRoutingAccount.Row[] alike = Arrays.stream(account.localView(banked).rows)
			.filter(row -> row.destination == destination && row.cost == cost).toArray(PreparedRoutingAccount.Row[]::new);
		List<List<Object>> actions = Arrays.stream(alike).filter(row -> row.origin == origin)
			.map(row -> action(row.transport)).distinct().collect(Collectors.toList());
		// An action without an object description is never grouped with others
		return actions.size() != 1 || actions.get(0).get(0) == null ? null : Arrays.stream(alike)
			.filter(row -> actions.contains(action(row.transport))).mapToInt(row -> row.origin).toArray();
	}

	private static List<Object> action(Transport transport)
	{
		return Arrays.asList(transport.getObjectInfo(), transport.getType(), transport.getMaxWildernessLevel(),
			transport.getDisplayInfo(), transport.isConsumable(), transport.getItemRequirements());
	}

	private int tile(int step)
	{
		return path.get(step).getPackedPosition();
	}

	/**
	 * Replaces steps {@code from + 1..to} by the game's walk, recording each click along it and each step the game does
	 * not walk. A {@code goal} lets the leg end on another tile than step {@code to}'s.
	 */
	private void rewriteLeg(int from, int to, IntPredicate goal)
	{
		// The search may cross a blocked tile the game's search cannot, so the game's walk to the leg's
		// end would not exist from before it: each side is rewritten on its own around the kept step.
		for (int k = from + 1; k < to; k++)
		{
			if (!map.isBlocked(tile(k))) continue;
			if (k - 1 > from) rewriteLeg(from, k - 1, null);
			keptStepIndices.add(k);
			rewriteLeg(k, to, goal);
			return;
		}
		// The step onto a blocked transport origin is the search's own: the game does not walk it.
		boolean blockedEnd = map.isBlocked(tile(to));
		int last = blockedEnd ? to - 1 : to;
		if (last > from && walk(from, last, blockedEnd ? null : goal))
		{
			// A transport may land on a blocked tile: the game walks off it, but is not clicked from it.
			int first = from;
			if (map.isBlocked(tile(from))) keptStepIndices.add(++first);
			while (first < last) clickPoints.add(first = click(first, last));
		}
		else
		{
			// No game walk has the leg's length: the search's own steps stand.
			for (int k = from + 1; k <= last; k++) keptStepIndices.add(k);
		}
		if (blockedEnd) keptStepIndices.add(to);
	}

	/**
	 * Walks steps {@code from..last} the way the game's search would from its start to its end: a
	 * breadth-first search in the game's order whose first-discoverer path back from the end is the
	 * game's walk. Only tiles that can lie on a walk of the leg's length are explored, so the end
	 * is found at exactly that length or the leg keeps its steps (returns false). With a
	 * {@code goal}, the end is the first tile it accepts that the search discovers at that length.
	 */
	private boolean walk(int from, int last, IntPredicate goal)
	{
		int length = last - from, side = 2 * length + 1, start = tile(from), end = tile(last), found = UNVISITED;
		int left = WorldPointUtil.unpackWorldX(start) - length, bottom = WorldPointUtil.unpackWorldY(start) - length;
		// Where a tile lies in the square a walk of the leg's length can reach
		IntUnaryOperator at = tile ->
			(WorldPointUtil.unpackWorldY(tile) - bottom) * side + WorldPointUtil.unpackWorldX(tile) - left;
		PagedSearchArray distance = new PagedSearchArray(side * side, UNVISITED);
		PagedSearchArray parent = new PagedSearchArray(side * side, UNVISITED);
		PrimitiveIntList queue = new PrimitiveIntList(256);
		distance.set(at.applyAsInt(start), 0);
		queue.add(start);
		for (int head = 0; head < queue.size() && found == UNVISITED; head++)
		{
			int tile = queue.get(head), steps = distance.get(at.applyAsInt(tile)) + 1;
			if (steps > length) break;
			int mask = map.ordinaryWalkingMask(tile);
			for (int i = 0; i < 8 && found == UNVISITED; i++)
			{
				int next = GameWalkOrder.step(tile, i);
				// A blocked start is walked off as the A* search does.
				if ((mask & 1 << GameWalkOrder.ORDER_BITS[i]) == 0
					&& (tile != start || !IntArrays.contains(map.ordinaryWalkingNeighbors(tile), next))
					|| distance.get(at.applyAsInt(next)) != UNVISITED
					|| goal == null && steps + WorldPointUtil.distanceBetween(next, end) > length
					|| !restrictions.stepAllowed(tile, next)) continue;
				distance.set(at.applyAsInt(next), steps);
				parent.set(at.applyAsInt(next), tile);
				if (goal == null ? next == end : steps == length && goal.test(next)) found = next;
				queue.add(next);
			}
		}
		if (found == UNVISITED) found = end;
		if (distance.get(at.applyAsInt(found)) != length) return false;
		BankVisitState banked = path.get(from).getBankVisitState();
		for (int i = last; i > from; i--, found = parent.get(at.applyAsInt(found))) path.set(i, new PathStep(found, banked));
		return true;
	}

	/**
	 * The step to click from step {@code from} of a walk the game takes: the furthest one up to {@code last} within a
	 * minimap click's reach whose path needs at most {@link #MAX_CHECKPOINTS} checkpoint tiles (its direction-change
	 * corners plus the destination), or the game would stop short of the click.
	 */
	private int click(int from, int last)
	{
		int turns = 0;
		for (int k = from + 2; k <= last; k++)
		{
			// Two single steps have the same direction exactly when their packed tiles differ by the same
			if (tile(k) - tile(k - 1) != tile(k - 1) - tile(k - 2)) turns++;
			if (turns + 1 > MAX_CHECKPOINTS || WorldPointUtil.distanceBetween(tile(from), tile(k),
				WorldPointUtil.EUCLIDEAN_SQUARED_DISTANCE_METRIC) > CLICK_RADIUS * CLICK_RADIUS) return k - 1;
		}
		return last;
	}
}
