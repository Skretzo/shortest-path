package shortestpath.pathfinder.astar;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.TransportAvailabilityFixture;
import static shortestpath.pathfinder.astar.AStarForwardSearch.Counter.*;

/**
 * Bank-dependent queries on a 4,096-tile world; correctness, not wall-clock time, is asserted. Each
 * scenario runs twice, so the cached-session scenario also answers from its reused lookup. Set
 * {@value #TIMINGS_VARIABLE} to time the queries instead: 200 repetitions after 200 warm-ups, with
 * the medians printed.
 */
public class BankedGoalPerformanceTest
{
	private static final String TIMINGS_VARIABLE = "BANKED_GOAL_TIMINGS";

	@Test
	public void measureBankDependentQueries() throws Exception
	{
		Set<Integer> tiles = new HashSet<>();
		int[][] edges = new int[64 * 63 * 2][2];
		int edge = 0;
		for (int y = 0; y < 64; y++)
		{
			for (int x = 0; x < 64; x++)
			{
				tiles.add(tile(x, y));
				if (x < 63) edges[edge++] = new int[] {tile(x, y), tile(x + 1, y)};
				if (y < 63) edges[edge++] = new int[] {tile(x, y), tile(x, y + 1)};
			}
		}
		SyntheticCollisionMap collision = new SyntheticCollisionMap(tiles,
			SyntheticCollisionMap.symmetricAdjacency(edges), 1);
		int start = tile(0, 0), bank = tile(1, 1), destination = tile(63, 63);
		boolean timed = System.getenv(TIMINGS_VARIABLE) != null;
		int warmups = timed ? 200 : 0;
		int measured = timed ? 200 : 2;
		RoutingStatic stat = RoutingStaticBuilder.build(collision, Map.of(), Set.of(bank), new int[0], start).routingStatic;
		for (String scenario : new String[] {"bank-unreachable", "bank-reachable", "carried", "cached-carried"})
		{
			boolean bankedOnly = scenario.startsWith("bank-");
			boolean accessible = scenario.equals("bank-reachable");
			PreparedRoutingAccount account = new PreparedRoutingAccount(TransportAvailabilityFixture.of(),
				TransportAvailabilityFixture.of(), true, accessible ? Set.of(bank) : Set.of(), 5, java.util.Set.of(), 0, ignored -> 0);
			AStarRoutingSession cached = new AStarRoutingSession();
			long[][] measurements = new long[6][measured];
			AStarForwardSearch.Result result = null;
			for (int repetition = -warmups; repetition < measured; repetition++)
			{
				long started = System.nanoTime();
				AStarRoutingSession session = scenario.equals("cached-carried") ? cached : new AStarRoutingSession();
				SiteGraph graph = session.graph(stat, account).value();
				AStarRoutingSession.Lookup<PreparedTarget> lookup = AStarTesting.target(session, graph, collision,
					new int[] {destination}, new int[] {bankedOnly ? 2 : 3});
				PreparedTarget target = lookup.value();
				long forwardStarted = System.nanoTime();
				result = AStarTesting.search(target, start, () -> false, 1, SearchRestrictions.none(), AStarTesting.NO_PROGRESS,
					(tile, banked) -> !bankedOnly || banked == BankVisitState.BANKED,
					StartOverlay.none(target.overlay().routingStatic()), QueryTransports.NONE);
				long finished = System.nanoTime();
				assertEquals(!scenario.equals("bank-unreachable"), result.reached());
				if (bankedOnly && !accessible) assertEquals(0, result.counters().get(STATES_POPPED));
				if (result.reached()) assertEquals(accessible ? 131 : 126, result.cost());
				if (repetition >= 0)
				{
					measurements[0][repetition] = lookup.reused() ? 0 : target.reverseSearchNanos() + target.heuristicPrepareNanos();
					measurements[1][repetition] = finished - forwardStarted;
					measurements[2][repetition] = finished - started;
					measurements[3][repetition] = lookup.reused() ? 0 : target.reverseSearchNanos();
					measurements[4][repetition] = result.counters().get(STATES_POPPED);
					measurements[5][repetition] = result.counters().get(UNIQUE_STATES_REACHED);
				}
			}
			if (!timed) continue;
			for (long[] values : measurements) Arrays.sort(values);
			System.out.println(scenario + " median_ns: preparation=" + measurements[0][measured / 2]
				+ " reverse=" + measurements[3][measured / 2] + " forward=" + measurements[1][measured / 2]
				+ " total=" + measurements[2][measured / 2] + " statesPopped=" + measurements[4][measured / 2]
				+ " uniqueStatesReached=" + measurements[5][measured / 2]
				+ " heuristicUnreachable=" + result.counters().get(HEURISTIC_UNREACHABLE));
		}
	}

	private static int tile(int x, int y)
	{
		return WorldPointUtil.packWorldPoint(x, y, 0);
	}
}
