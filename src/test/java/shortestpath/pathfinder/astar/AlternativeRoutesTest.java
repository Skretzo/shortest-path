package shortestpath.pathfinder.astar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.Test;
import shortestpath.PrimitiveIntList;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.TransportAvailability;
import shortestpath.pathfinder.TransportAvailabilityFixture;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

public class AlternativeRoutesTest
{
	private static final int START = tile(1000);
	private static final int NEAR_START = tile(1003);
	private static final int FAST = tile(2000);
	private static final int NEAR_FAST = tile(2005);
	private static final int SLOWER = tile(3000);
	private static final int SLOWEST = tile(4000);
	private static final int GATE = tile(5000);
	private static final int TARGET = tile(6000);
	private static final int BANK = tile(7000);
	private static final int OTHER_BANK = tile(8000);
	private static final int ELSEWHERE = tile(9000);
	private static final int[] TILES = {START, NEAR_START, FAST, NEAR_FAST, SLOWER, SLOWEST, GATE, TARGET, BANK, OTHER_BANK, ELSEWHERE};
	private static final int[] BANKS = {BANK, OTHER_BANK};

	@Test
	public void eachRouteGoesSomewhereNewAndCostsWhatItTakes()
	{
		List<AlternativeRoutes.Alternative> found = find(3, teleport(FAST), local(FAST, TARGET, 98),
			teleport(SLOWEST), local(SLOWEST, TARGET, 118), teleport(SLOWER), local(SLOWER, TARGET, 108));

		assertEquals(List.of(110, 120), costs(found));
		assertEquals(List.of(START, SLOWER, TARGET), tiles(found.get(0)));
		assertEquals(List.of(START, SLOWEST, TARGET), tiles(found.get(1)));
	}

	@Test
	public void aRouteOverTheBudgetIsNotOffered()
	{
		// The first takes 100, so others may take 125
		assertEquals(List.of(125), costs(find(1, teleport(FAST), local(FAST, TARGET, 98),
			teleport(SLOWER), local(SLOWER, TARGET, 123))));
		assertEquals(List.of(), costs(find(1, teleport(FAST), local(FAST, TARGET, 98),
			teleport(SLOWER), local(SLOWER, TARGET, 124))));
	}

	@Test
	public void aRouteOverTheBudgetDoesNotHideOneWithinIt()
	{
		// The way round the gate shares nothing, so it is found first, but at 130 it is over the budget of 125
		List<AlternativeRoutes.Alternative> found = find(1, teleport(FAST), local(FAST, GATE, 48),
			teleport(SLOWER), local(SLOWER, GATE, 58), local(GATE, TARGET, 50),
			teleport(SLOWEST), local(SLOWEST, TARGET, 128));

		assertEquals(List.of(110), costs(found));
		assertEquals(List.of(START, SLOWER, GATE, TARGET), tiles(found.get(0)));
	}

	@Test
	public void aRejectedRouteDoesNotUseUpThePlacesItGoes()
	{
		// The route from SLOWEST is found first and is over the budget; the one offered goes through SLOWER as it did
		List<AlternativeRoutes.Alternative> found = find(2, teleport(FAST), local(FAST, GATE, 48), local(GATE, TARGET, 50),
			teleport(SLOWEST), local(SLOWEST, ELSEWHERE, 10), local(ELSEWHERE, SLOWER, 64), local(SLOWER, TARGET, 50),
			local(FAST, SLOWER, 53));

		assertEquals(List.of(105), costs(found));
		assertEquals(List.of(START, FAST, SLOWER, TARGET), tiles(found.get(0)));
	}

	@Test
	public void teleportsLandingAtOnePlaceAreOneChoice()
	{
		assertEquals(List.of(), costs(find(2, teleport(FAST), teleport(FAST, 4), local(FAST, TARGET, 98),
			teleport(NEAR_FAST), local(NEAR_FAST, TARGET, 99))));
	}

	@Test
	public void walkingAllTheWayIsAnAlternativeButHasNone()
	{
		assertEquals(List.of(60), costs(find(2, walkOr(50), NEAR_START)));
		assertEquals(List.of(), costs(find(2, walkOr(70), NEAR_START)));
	}

	@Test
	public void theWayToABankIsNotAChoice()
	{
		Transport[] carried = {teleport(BANK), teleport(OTHER_BANK, 3)};
		Transport[] onlyOne = {teleport(FAST), local(FAST, TARGET, 50)};
		Transport[] two = {teleport(FAST), local(FAST, TARGET, 50), teleport(SLOWER), local(SLOWER, TARGET, 55)};

		assertEquals(List.of(), costs(find(2, account(carried, onlyOne), TARGET)));
		assertEquals(List.of(59), costs(find(2, account(carried, two), TARGET)));
	}

	/** On random graphs, every alternative is a real route whose cost is its transports' own durations. */
	@Test
	public void costsLeaveTheChargesOut()
	{
		Random random = new Random(20261230);
		int checked = 0;
		for (int graph = 0; graph < 1000; graph++)
		{
			List<Transport> transports = new ArrayList<>();
			for (int edge = 0; edge < 20; edge++)
			{
				int from = TILES[random.nextInt(TILES.length)], to = TILES[random.nextInt(TILES.length)];
				if (from != to) transports.add(local(from, to, 1 + random.nextInt(30)));
			}
			for (int global = 0; global < 4; global++)
				transports.add(teleport(TILES[1 + random.nextInt(TILES.length - 1)], 1 + random.nextInt(30)));
			Transport[] all = transports.toArray(new Transport[0]);
			PreparedTarget target = target(account(all, all), TARGET);
			AStarForwardSearch.Result first = search(target);
			if (!first.reached()) continue;
			Set<List<Integer>> routes = new HashSet<>(List.of(positions(first.path())));
			for (AlternativeRoutes.Alternative found : AlternativeRoutes.find(target, first, 3, AlternativeRoutesTest::search))
			{
				checked++;
				assertEquals("graph " + graph, found.cost, found.result.path().stream().map(PathStep::getTransport)
					.filter(transport -> transport != null).mapToInt(Transport::getDuration).sum());
				assertTrue("graph " + graph, found.cost >= first.cost() && found.cost <= first.cost() + 20);
				assertTrue("graph " + graph + " repeats a route", routes.add(positions(found.result.path())));
			}
		}
		assertTrue("the graphs have alternatives: " + checked, checked > 100);
	}

	private static List<AlternativeRoutes.Alternative> find(int count, Transport... transports)
	{
		return find(count, account(transports, transports), TARGET);
	}

	// To NEAR_START in 60 by a step too short to be a journey, or by a teleport
	private static PreparedRoutingAccount walkOr(int teleport)
	{
		Transport[] transports = {local(START, NEAR_START, 60), teleport(NEAR_START, teleport)};
		return account(transports, transports);
	}

	private static List<AlternativeRoutes.Alternative> find(int count, PreparedRoutingAccount account, int end)
	{
		PreparedTarget target = target(account, end);
		AStarForwardSearch.Result first = search(target);
		assertTrue(first.reached());
		return AlternativeRoutes.find(target, first, count, AlternativeRoutesTest::search);
	}

	private static AStarForwardSearch.Result search(PreparedTarget target)
	{
		return AStarTesting.search(target, START, () -> false, 1);
	}

	private static PreparedTarget target(PreparedRoutingAccount account, int end)
	{
		return AStarTesting.prepare(new SiteGraph(routingStatic(TILES), account), emptyCollision(), end);
	}

	private static PreparedRoutingAccount account(Transport[] carried, Transport[] banked)
	{
		TransportAvailability afterBanking = TransportAvailabilityFixture.of(banked);
		return new PreparedRoutingAccount(TransportAvailabilityFixture.of(carried), afterBanking, true,
			Set.of(BANK, OTHER_BANK), 0, Set.of(), 0, ignored -> 0);
	}

	private static List<Integer> costs(List<AlternativeRoutes.Alternative> found)
	{
		return found.stream().map(alternative -> alternative.cost).collect(Collectors.toList());
	}

	private static List<Integer> tiles(AlternativeRoutes.Alternative alternative)
	{
		return positions(alternative.result.path());
	}

	private static List<Integer> positions(List<PathStep> path)
	{
		return path.stream().map(PathStep::getPackedPosition).collect(Collectors.toList());
	}

	private static int tile(int x)
	{
		return WorldPointUtil.packWorldPoint(x, 1000, 0);
	}

	private static Transport local(int origin, int destination, int cost)
	{
		return new Transport.TransportBuilder().origin(origin).destination(destination)
			.type(TransportType.TRANSPORT).duration(cost).build();
	}

	private static Transport teleport(int destination)
	{
		return teleport(destination, 2);
	}

	private static Transport teleport(int destination, int cost)
	{
		return new Transport.TransportBuilder().destination(destination).type(TransportType.TELEPORTATION_MINIGAME)
			.duration(cost).maxWildernessLevel(30).build();
	}

	/** One site per tile, no walking: every move is a transport. */
	private static RoutingStatic routingStatic(int[] tiles)
	{
		int[] sites = Arrays.stream(tiles).map(t -> t ^ Integer.MIN_VALUE).sorted().map(t -> t ^ Integer.MIN_VALUE).toArray();
		int[][] components = new int[sites.length][1];
		RoutingStatic stat = new RoutingStatic(new int[0], new char[0], new byte[0], 1, sites, components, BANKS, new int[0]);
		stat.sparse = new ReverseEdges(new PrimitiveIntList(1), sites.length);
		return stat;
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
