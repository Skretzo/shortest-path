package shortestpath.pathfinder.astar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.TransportAvailabilityFixture;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;
import static shortestpath.pathfinder.astar.AStarForwardSearch.Counter.*;

public class BankDominanceTest
{
	@Test
	public void optimizedSearchMatchesUnprunedAndExercisesDominance()
	{
		RoutingStatic stat = dominanceStatic();
		PreparedRoutingAccount account = account();
		TargetOverlay target = new TargetOverlay(new SiteGraph(stat, account), emptyCollision(), D);
		PreparedHeuristic heuristic = PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target));

		AStarForwardSearch.Result oracle = AStarForwardSearch.search(target, heuristic, A, () -> false, false, 1, SearchRestrictions.none(), AStarForwardSearch.NO_PROGRESS);
		AStarForwardSearch.Result optimized = AStarForwardSearch.search(target, heuristic, A, () -> false, true, 1, SearchRestrictions.none(), AStarForwardSearch.NO_PROGRESS);

		assertEquals(oracle.reached(), optimized.reached());
		assertEquals(oracle.cost(), optimized.cost());
		assertEquals(12, optimized.cost());
		assertTrue(optimized.counters().get(BEST_BANK_UPDATES) >= 2);
		assertTrue(optimized.counters().get(BANK_DOMINATED) > 0);
		assertTrue(String.valueOf(optimized.counters().get(BANK_GLOBAL_SUPPRESSED)), optimized.counters().get(BANK_GLOBAL_SUPPRESSED) > 0);
		assertTrue(String.valueOf(optimized.counters().get(REKEYS)), optimized.counters().get(REKEYS) > 0);
		assertEquals(0, oracle.counters().get(BANK_GLOBAL_SUPPRESSED));
		assertEquals(0, oracle.counters().get(REKEYS));
	}

	private static final int A = WorldPointUtil.packWorldPoint(1000, 1000, 0);
	private static final int X = WorldPointUtil.packWorldPoint(1000, 1001, 0);
	private static final int BANK1 = WorldPointUtil.packWorldPoint(1000, 1002, 0);
	private static final int BANK2 = WorldPointUtil.packWorldPoint(1000, 1003, 0);
	private static final int Y = WorldPointUtil.packWorldPoint(1000, 1004, 0);
	private static final int D = WorldPointUtil.packWorldPoint(1000, 1005, 0);

	private static RoutingStatic dominanceStatic()
	{
		try
		{
			return RoutingStaticTestFixture.takeOwnershipWithNetwork(new int[0], new TileComponents(0, 1), new byte[0],
				new char[0], new char[0],
				new int[] {A, X, BANK1, BANK2, Y, D}, new int[] {0, 1, 2, 3, 4, 5, 6},
				new int[] {0, 0, 0, 0, 1, 1}, 2, new int[] {0, 4, 6},
				new int[] {0, 1, 2, 3, 4, 5}, new int[] {BANK1, BANK2}, new int[0], new int[0], new int[0]);
		}
		catch (Exception error)
		{
			throw new AssertionError(error);
		}
	}

	private static PreparedRoutingAccount account()
	{
		return PreparedRoutingAccount.compile(
			TransportAvailabilityFixture.of(local(A, X, 1), local(A, BANK2, 5), local(X, BANK1, 1), local(BANK2, D, 7)),
			TransportAvailabilityFixture.of(local(BANK2, Y, 10), local(Y, D, 1), global(D, 100)), true,
			java.util.Set.of(BANK1, BANK2), 0, java.util.Set.of(), 0, true, ignored -> 0);
	}

	private static Transport local(int origin, int destination, int duration)
	{
		return new Transport.TransportBuilder().origin(origin).destination(destination)
			.type(TransportType.TRANSPORT).duration(duration).build();
	}

	private static Transport global(int destination, int duration)
	{
		return new Transport.TransportBuilder().destination(destination)
			.type(TransportType.TELEPORTATION_ITEM).duration(duration).maxWildernessLevel(0).build();
	}

	private static CollisionMap emptyCollision()
	{
		return new CollisionMap(null)
		{
			@Override public int[] ordinaryWalkingNeighbors(int packedPoint)
		{ return new int[0];
		}
			@Override public boolean isBlocked(int x, int y, int z)
		{ return false;
		}
		};
	}
}
