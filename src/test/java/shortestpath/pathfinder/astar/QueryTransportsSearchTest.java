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
		for (Transport transport : transports)
		{
			extra.add(BankVisitState.CARRIED, transport);
			extra.add(BankVisitState.BANKED, transport);
		}
		return extra;
	}

	private static AStarForwardSearch.Result search(int start, QueryTransports extra, Transport... account) throws Exception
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
		return PreparedTarget.prepare(new SiteGraph(stat, prepared), collision, new int[] {TARGET, AT_SEA},
			new int[] {ANY_LAYER, ANY_LAYER}).search(start, () -> false, 1, SearchRestrictions.none(),
			AStarForwardSearch.NO_PROGRESS, (tile, banked) -> true, StartOverlay.none(stat), extra);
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
	public void aRouteStartingAboardWithNoWayOffIsUnreachable() throws Exception
	{
		assertFalse(search(tile(101), both(true)).reached());
	}

	@Test
	public void aTransportOnlyInTheBankedLayerIsNotTakenWithoutABank() throws Exception
	{
		QueryTransports banked = new QueryTransports(false).add(BankVisitState.BANKED, hop(tile(15), AT_SEA, 1));

		assertEquals("no bank on the corridor", 30, search(tile(10), banked).cost());
	}

	private static int tile(int x)
	{
		return WorldPointUtil.packWorldPoint(x, 10, 0);
	}
}
