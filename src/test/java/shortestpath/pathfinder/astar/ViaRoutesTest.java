package shortestpath.pathfinder.astar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.TransportAvailabilityFixture;
import shortestpath.pathfinder.ViaRoute;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

public class ViaRoutesTest
{
	private static final int START = tile(1000);
	private static final int FAST = tile(2000);
	private static final int SLOWER = tile(3000);
	private static final int TARGET = tile(6000);
	private static final int NOWHERE = tile(7000);
	private static final int[] TILES = {START, FAST, SLOWER, TARGET, NOWHERE};

	// The bank network: A reaches the banks NEAR in 1 and FAR in 5.
	private static final int A = WorldPointUtil.packWorldPoint(1000, 1000, 0);
	private static final int X = WorldPointUtil.packWorldPoint(1000, 1001, 0);
	private static final int NEAR = WorldPointUtil.packWorldPoint(1000, 1002, 0);
	private static final int FAR = WorldPointUtil.packWorldPoint(1000, 1003, 0);
	private static final int Y = WorldPointUtil.packWorldPoint(1000, 1004, 0);
	private static final int D = WorldPointUtil.packWorldPoint(1000, 1005, 0);

	@Test
	public void aSlowerTransportIsTakenAndCosted()
	{
		Transport slower = local(SLOWER, TARGET, 113);
		ViaRoutes.Via via = via(slower, teleport(FAST), local(FAST, TARGET, 98), teleport(SLOWER), slower);

		assertEquals(ViaRoute.Outcome.FOUND, via.outcome());
		assertEquals(115, via.duration());
		assertEquals(List.of(START, SLOWER, TARGET), tiles(via.route()));
		assertSame(slower, via.route().steps().get(2).getTransport());
	}

	@Test
	public void aTeleportOnTheFastestRouteGivesTheFastestRoute()
	{
		Transport fast = teleport(FAST);
		ViaRoutes.Via via = via(fast, fast, local(FAST, TARGET, 98), teleport(SLOWER), local(SLOWER, TARGET, 113));

		assertEquals(100, via.duration());
		assertEquals(List.of(START, FAST, TARGET), tiles(via.route()));
		assertSame(fast, via.route().steps().get(1).getTransport());
	}

	@Test
	public void aGroupTakesTheJourneyFromTheNearestOrigin()
	{
		// Two rings dial SLOWER: one at FAST (reached in 2), one at the start itself.
		Transport fromFast = local(FAST, SLOWER, 5), fromStart = local(START, SLOWER, 5);
		PreparedRoutingAccount account = PreparedRoutingAccount.compile(TransportAvailabilityFixture.of(
				teleport(FAST), local(FAST, TARGET, 98), fromFast, fromStart, local(SLOWER, TARGET, 113)),
			TransportAvailabilityFixture.of(), false, Set.of(), 0, Set.of(), 0, true, ignored -> 0);
		SiteGraph graph = new SiteGraph(routingStatic(TILES), account);
		CollisionMap collision = emptyCollision();
		PreparedTarget prepared = PreparedTarget.prepare(graph, collision, TARGET);
		ViaRoutes.Via via = ViaRoutes.find(graph, collision, prepared, START, StartOverlay.none(graph.routingStatic()),
			List.of(fromFast, fromStart), SearchRestrictions.none(), (tile, banked) -> prepared.overlay().isTarget(tile),
			() -> false);

		// The ring at the start, then the teleport back to FAST beats SLOWER's own 113 on.
		assertEquals(5 + 2 + 98, via.duration());
		assertSame(fromStart, via.route().steps().get(1).getTransport());
	}

	@Test
	public void aTransportTheAccountLacksIsUnusable()
	{
		ViaRoutes.Via via = via(local(SLOWER, TARGET, 1), teleport(FAST), local(FAST, TARGET, 98));

		assertEquals(ViaRoute.Outcome.UNUSABLE, via.outcome());
		assertNull(via.route());
	}

	@Test
	public void aTransportNothingReachesHasNoRouteToIt()
	{
		Transport stranded = local(NOWHERE, TARGET, 1);
		assertEquals(ViaRoute.Outcome.NO_ROUTE_TO_IT,
			via(stranded, teleport(FAST), local(FAST, TARGET, 98), stranded).outcome());
	}

	@Test
	public void aTransportLandingAwayFromTheTargetHasNoRouteFromIt()
	{
		// No teleports: one cast from anywhere would leave NOWHERE.
		Transport away = local(START, NOWHERE, 1);
		assertEquals(ViaRoute.Outcome.NO_ROUTE_FROM_IT,
			via(away, local(START, FAST, 2), local(FAST, TARGET, 98), away).outcome());
	}

	@Test
	public void aBankedTeleportIsCastAfterTheNearestBank()
	{
		Transport teleport = global(D, 1);
		ViaRoutes.Via via = bankVia(teleport, account(teleport));

		assertEquals(2, via.duration());
		assertEquals(List.of(A, NEAR, NEAR, D), tiles(via.route()));
		PathStep landing = via.route().steps().get(3);
		assertSame(teleport, landing.getTransport());
		assertEquals(BankVisitState.BANKED, landing.getBankVisitState());
	}

	@Test
	public void aTransportNeedingBankedItemsIsTakenAfterBanking()
	{
		Transport banked = local(FAR, D, 3);
		ViaRoutes.Via via = bankVia(banked, account(global(D, 1), banked));

		// A -> FAR 5, bank at FAR, then the banked transport 3.
		assertEquals(8, via.duration());
		assertEquals(List.of(A, FAR, FAR, D), tiles(via.route()));
		assertEquals(BankVisitState.BANKED, via.route().steps().get(3).getBankVisitState());
	}

	/** The joined route agrees with min over the transport's uses of Dijkstra to it, it, and Dijkstra on. */
	@Test
	public void joinedRouteMatchesTwoDijkstras()
	{
		Random random = new Random(20261128);
		int found = 0;
		for (int graph = 0; graph < 300; graph++)
		{
			int[] tiles = new int[8];
			for (int i = 0; i < tiles.length; i++)
				tiles[i] = WorldPointUtil.packWorldPoint(1000 + i * 100, 1000, 0);
			List<Transport> transports = new ArrayList<>();
			for (int edge = 0; edge < 14; edge++)
			{
				int from = tiles[random.nextInt(tiles.length)], to = tiles[random.nextInt(tiles.length)];
				if (from != to) transports.add(local(from, to, 1 + random.nextInt(30)));
			}
			for (int global = 0; global < 2; global++)
				transports.add(teleport(tiles[1 + random.nextInt(tiles.length - 1)], 1 + random.nextInt(30)));
			Transport chosen = transports.get(random.nextInt(transports.size()));
			int start = tiles[0], target = tiles[tiles.length - 1];

			int toIt = chosen.getOrigin() == Transport.UNDEFINED_ORIGIN ? 0
				: dijkstra(transports, start, chosen.getOrigin());
			int fromIt = dijkstra(transports, chosen.getDestination(), target);
			int expected = toIt == CostArithmetic.INF || fromIt == CostArithmetic.INF ? CostArithmetic.INF
				: toIt + chosen.getDuration() + fromIt;

			ViaRoutes.Via via = via(tiles, start, target, chosen, transports.toArray(new Transport[0]));
			assertEquals("graph " + graph, expected != CostArithmetic.INF, via.outcome() == ViaRoute.Outcome.FOUND);
			if (via.outcome() != ViaRoute.Outcome.FOUND) continue;
			found++;
			assertEquals("graph " + graph, expected, via.duration());
			assertTrue("graph " + graph + " takes it",
				via.route().steps().stream().anyMatch(step -> step.getTransport() == chosen));
		}
		assertTrue("the graphs exercise the search: " + found, found > 100);
	}

	private static int dijkstra(List<Transport> transports, int from, int to)
	{
		Map<Integer, Integer> best = new HashMap<>();
		PriorityQueue<int[]> queue = new PriorityQueue<>(Comparator.comparingInt((int[] entry) -> entry[0]));
		queue.add(new int[] {0, from});
		for (Transport transport : transports)
			if (transport.getOrigin() == Transport.UNDEFINED_ORIGIN)
				queue.add(new int[] {transport.getDuration(), transport.getDestination()});
		while (!queue.isEmpty())
		{
			int[] entry = queue.poll();
			if (best.containsKey(entry[1])) continue;
			best.put(entry[1], entry[0]);
			if (entry[1] == to) return entry[0];
			for (Transport transport : transports)
				if (transport.getOrigin() == entry[1])
					queue.add(new int[] {entry[0] + transport.getDuration(), transport.getDestination()});
		}
		return CostArithmetic.INF;
	}

	private static ViaRoutes.Via via(Transport via, Transport... transports)
	{
		return via(TILES, START, TARGET, via, transports);
	}

	private static ViaRoutes.Via via(int[] tiles, int start, int target, Transport via, Transport... transports)
	{
		PreparedRoutingAccount account = PreparedRoutingAccount.compile(TransportAvailabilityFixture.of(transports),
			TransportAvailabilityFixture.of(), false, Set.of(), 0, Set.of(), 0, true, ignored -> 0);
		return find(new SiteGraph(routingStatic(tiles), account), start, target, via);
	}

	private static ViaRoutes.Via bankVia(Transport via, PreparedRoutingAccount account)
	{
		return find(new SiteGraph(bankNetwork(), account), A, D, via);
	}

	private static ViaRoutes.Via find(SiteGraph graph, int start, int target, Transport via)
	{
		CollisionMap collision = emptyCollision();
		PreparedTarget prepared = PreparedTarget.prepare(graph, collision, target);
		return ViaRoutes.find(graph, collision, prepared, start, StartOverlay.none(graph.routingStatic()), List.of(via),
			SearchRestrictions.none(), (tile, banked) -> prepared.overlay().isTarget(tile), () -> false);
	}

	/** Carried: A to NEAR in 1 and to FAR in 5. Banked: {@code banked}. NEAR and FAR are banks. */
	private static PreparedRoutingAccount account(Transport... banked)
	{
		return PreparedRoutingAccount.compile(
			TransportAvailabilityFixture.of(local(A, NEAR, 1), local(A, FAR, 5)),
			TransportAvailabilityFixture.of(banked), true, Set.of(NEAR, FAR), 0, Set.of(), 0, true, ignored -> 0);
	}

	private static List<Integer> tiles(AStarRoute route)
	{
		return route.steps().stream().map(PathStep::getPackedPosition).collect(Collectors.toList());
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

	private static Transport global(int destination, int duration)
	{
		return new Transport.TransportBuilder().destination(destination)
			.type(TransportType.TELEPORTATION_ITEM).duration(duration).maxWildernessLevel(0).build();
	}

	/** One site per tile, no walking: every move is a transport. */
	private static RoutingStatic routingStatic(int[] tiles)
	{
		int[] sites = Arrays.stream(tiles).map(t -> t ^ Integer.MIN_VALUE).sorted().map(t -> t ^ Integer.MIN_VALUE).toArray();
		int n = sites.length;
		int[] offsets = new int[n + 1], ids = new int[n], members = new int[n];
		for (int i = 0; i <= n; i++) offsets[i] = i;
		for (int i = 0; i < n; i++) members[i] = i;
		try
		{
			return RoutingStatic.takeOwnership(new int[0], new TileComponents(0, 1), new byte[0], new char[0], new char[0], sites, offsets,
				ids, 1, new int[] {0, n}, members, new int[0], new int[0], new int[0], new int[0], n, n, 0, 0, 0,
				new int[n + 1], new int[0], new int[0]);
		}
		catch (java.io.IOException e)
		{
			throw new AssertionError(e);
		}
	}

	private static RoutingStatic bankNetwork()
	{
		try
		{
			return RoutingStaticTestFixture.takeOwnershipWithNetwork(new int[0], new TileComponents(0, 1), new byte[0],
				new char[0], new char[0],
				new int[] {A, X, NEAR, FAR, Y, D}, new int[] {0, 1, 2, 3, 4, 5, 6},
				new int[] {0, 0, 0, 0, 1, 1}, 2, new int[] {0, 4, 6},
				new int[] {0, 1, 2, 3, 4, 5}, new int[] {NEAR, FAR}, new int[0], new int[0], new int[0]);
		}
		catch (Exception error)
		{
			throw new AssertionError(error);
		}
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
