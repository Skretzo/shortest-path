package shortestpath.pathfinder.astar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.*;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.TransportAvailabilityFixture;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

/** How the search takes a query's own transports, on a corridor of tiles 10 to 40 whose walk costs a tick a tile. */
public class QueryTransportsSearchTest
{
	private static final int TARGET = tile(40), AT_SEA = tile(100), ANY_LAYER = 3;

	private static Transport hop(int from, int to, int duration)
	{
		return new Transport.TransportBuilder().origin(from).destination(to).type(TransportType.SAILING).duration(duration).build();
	}

	private static QueryTransports both(boolean aboard, Transport... transports)
	{
		QueryTransports extra = new QueryTransports(aboard);
		for (Transport transport : transports) extra.add(List.of(BankVisitState.values()), transport);
		return extra;
	}

	private static AStarForwardSearch.Result search(int start, QueryTransports extra, Transport... account) throws Exception
	{
		return search(start, extra, new int[0], new int[0], account);
	}

	/** As above, the estimate also hinted at {@code hinted} tiles, from which the rest of a route costs {@code hints}. */
	private static AStarForwardSearch.Result search(int start, QueryTransports extra, int[] hinted, int[] hints,
		Transport... account) throws Exception
	{
		Set<Integer> walkable = new HashSet<>();
		List<int[]> steps = new ArrayList<>();
		for (int x = 10; x <= 40; x++)
		{
			walkable.add(tile(x));
			if (x > 10) steps.add(new int[] {tile(x - 1), tile(x)});
		}
		SyntheticCollisionMap collision = new SyntheticCollisionMap(walkable,
			SyntheticCollisionMap.symmetricAdjacency(steps.toArray(new int[0][])), 1);
		Map<Integer, Set<Transport>> byOrigin = new HashMap<>();
		for (Transport transport : account) byOrigin.put(transport.getOrigin(), Set.of(transport));
		RoutingStatic stat = RoutingStaticBuilder.build(collision, byOrigin, Set.of(tile(15), tile(20), tile(35)), Set.of(),
			new int[0], tile(10)).routingStatic;
		PreparedRoutingAccount prepared = PreparedRoutingAccount.compile(TransportAvailabilityFixture.of(account),
			TransportAvailabilityFixture.of(account), false, Set.of(), 0, Set.of(), 0, true, ignored -> 0);
		int[] tiles = new int[2 + hinted.length], layers = new int[tiles.length], seeds = new int[tiles.length];
		tiles[0] = TARGET;
		tiles[1] = AT_SEA;
		System.arraycopy(hinted, 0, tiles, 2, hinted.length);
		System.arraycopy(hints, 0, seeds, 2, hints.length);
		Arrays.fill(layers, ANY_LAYER);
		long[] targets = TargetOverlay.canonicalTargets(tiles, layers);
		return PreparedTarget.prepare(new SiteGraph(stat, prepared), collision, targets,
			TargetOverlay.canonicalSeedCosts(targets, tiles, seeds)).search(start, () -> false, 1, SearchRestrictions.none(),
			AStarForwardSearch.NO_PROGRESS, (tile, banked) -> tile == TARGET || tile == AT_SEA, StartOverlay.none(stat), extra);
	}

	@Test
	public void aQueryTransportCheaperThanWalkingIsTaken() throws Exception
	{
		Transport across = hop(tile(15), tile(35), 7);

		AStarForwardSearch.Result result = search(tile(10), both(false, across));

		assertTrue(result.reached());
		assertEquals("5 walked, 7 across, 5 walked", 17, result.cost());
		assertTrue(result.route().steps().stream().anyMatch(step -> step.getTransport() == across));
	}

	@Test
	public void anOfferedTransportIsWorkedOutOnceTheSearchReachesItsLeastCost() throws Exception
	{
		QueryTransports extra = new QueryTransports(false);
		int[] asked = {0};
		extra.offer(List.of(BankVisitState.CARRIED), hop(tile(15), AT_SEA, 2), most ->
		{
			asked[0]++;
			assertEquals("no route found yet", Integer.MAX_VALUE, most);
			return hop(tile(15), AT_SEA, 3);
		});

		AStarForwardSearch.Result result = search(tile(10), extra);

		assertEquals("5 walked, 3 sailed", 8, result.cost());
		assertEquals("worked out once", 1, asked[0]);
	}

	@Test
	public void anOfferedTransportNeedOnlyBeatTheBestRouteSoFar() throws Exception
	{
		// From tile 11, offered at 2 but 40 when worked out, which it is first
		QueryTransports extra = new QueryTransports(false).offer(List.of(BankVisitState.CARRIED), hop(tile(11), AT_SEA, 2),
			most -> hop(tile(11), AT_SEA, 40));
		int[] given = {-1};
		extra.offer(List.of(BankVisitState.CARRIED), hop(tile(15), AT_SEA, 2), most ->
		{
			given[0] = most;
			return hop(tile(15), AT_SEA, 3);
		});

		AStarForwardSearch.Result result = search(tile(10), extra);

		assertEquals("41 at sea from tile 11, less the 5 walked to tile 15", 36, given[0]);
		assertEquals(8, result.cost());
	}

	@Test
	public void anOfferRemembersWhatWorkingItOutFound()
	{
		List<Integer> asked = new ArrayList<>();
		Transport quickest = hop(tile(15), AT_SEA, 12);
		QueryTransports.Offer offer = new QueryTransports.Offer(hop(tile(15), AT_SEA, 2), most ->
		{
			asked.add(most);
			return most >= 12 ? quickest : null;
		}, null);

		assertEquals(null, offer.workOut(10));
		assertEquals("none within 10 means none within 8", null, offer.workOut(8));
		assertEquals(quickest, offer.workOut(30));
		assertEquals("found once, known after", quickest, offer.workOut(50));
		assertEquals(List.of(10, 30), asked);
	}

	@Test
	public void anOfferDearerThanTheRouteFoundIsNeverWorkedOut() throws Exception
	{
		QueryTransports extra = both(false, hop(tile(11), AT_SEA, 4));
		extra.offer(List.of(BankVisitState.CARRIED), hop(tile(15), AT_SEA, 20), most ->
		{
			throw new AssertionError("worked out at " + most);
		});

		assertEquals(5, search(tile(10), extra).cost());
	}

	@Test
	public void aQueryTransportDearerThanWalkingIsNot() throws Exception
	{
		assertEquals(30, search(tile(10), both(false, hop(tile(15), tile(35), 40))).cost());
	}

	@Test
	public void aRouteCanEndAtSeaByAQueryTransport() throws Exception
	{
		AStarForwardSearch.Result result = search(tile(10), both(false, hop(tile(15), AT_SEA, 3)));

		assertTrue(result.reached());
		assertEquals(8, result.cost());
		List<PathStep> path = result.route().steps();
		assertEquals(AT_SEA, path.get(path.size() - 1).getPackedPosition());
	}

	@Test
	public void anEndAtSeaDearerThanWalkingToTheTargetLosesToIt() throws Exception
	{
		AStarForwardSearch.Result result = search(tile(10), both(false, hop(tile(15), AT_SEA, 60)));

		assertEquals(30, result.cost());
		List<PathStep> path = result.route().steps();
		assertEquals(TARGET, path.get(path.size() - 1).getPackedPosition());
	}

	@Test
	public void aRouteCanStartAboard() throws Exception
	{
		AStarForwardSearch.Result result = search(tile(101), both(true, hop(tile(101), tile(30), 50), hop(tile(101), tile(20), 5)));

		assertTrue(result.reached());
		assertEquals("5 to dock, then 20 on foot", 25, result.cost());
		List<PathStep> path = result.route().steps();
		assertEquals(tile(101), path.get(0).getPackedPosition());
		assertEquals(tile(20), path.get(1).getPackedPosition());
		assertEquals(TARGET, path.get(path.size() - 1).getPackedPosition());
	}

	@Test
	public void aRouteStartingAboardTeleportsOnceAshore() throws Exception
	{
		Transport teleport = new Transport.TransportBuilder().destination(tile(39)).type(TransportType.TELEPORTATION_ITEM)
			.duration(2).maxWildernessLevel(0).build();

		AStarForwardSearch.Result result = search(tile(101), both(true, hop(tile(101), tile(20), 4)), teleport);

		assertEquals("4 ashore, 2 teleporting, 1 walked", 7, result.cost());
		assertTrue(result.route().steps().stream().anyMatch(step -> step.getTransport() == teleport));
		assertTrue("never from the boat", result.route().steps().get(1).getPackedPosition() == tile(20));
	}

	@Test
	public void aRouteStartingAboardTeleportsOnceAshoreWhereTheEstimateIsHinted() throws Exception
	{
		// A mooring the estimate is hinted at, as one a boat is boarded at, is still ashore, not a destination
		Transport teleport = new Transport.TransportBuilder().destination(tile(39)).type(TransportType.TELEPORTATION_ITEM)
			.duration(2).maxWildernessLevel(0).build();

		AStarForwardSearch.Result result = search(tile(101), both(true, hop(tile(101), tile(20), 4)),
			new int[] {tile(20)}, new int[] {5}, teleport);

		assertEquals("4 ashore, 2 teleporting, 1 walked", 7, result.cost());
	}

	@Test
	public void aRouteStartingAboardWithNoWayOffIsUnreachable() throws Exception
	{
		assertFalse(search(tile(101), both(true)).reached());
	}

	@Test
	public void aTransportOnlyInTheBankedLayerIsNotTakenWithoutABank() throws Exception
	{
		QueryTransports banked = new QueryTransports(false).add(List.of(BankVisitState.BANKED), hop(tile(15), AT_SEA, 1));

		assertEquals("no bank on the corridor", 30, search(tile(10), banked).cost());
	}

	private static int tile(int x)
	{
		return WorldPointUtil.packWorldPoint(x, 10, 0);
	}
}
