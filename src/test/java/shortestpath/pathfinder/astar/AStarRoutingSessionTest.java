package shortestpath.pathfinder.astar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.stream.Collectors;
import org.junit.Test;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.TransportAvailability;
import shortestpath.pathfinder.TransportAvailabilityFixture;
import shortestpath.requirement.model.ItemRequirement;
import shortestpath.requirement.model.TransportItems;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

public class AStarRoutingSessionTest
{
	private static final int A = RoutingStaticTestFixture.A;
	private static final int BANK = RoutingStaticTestFixture.BANK;
	private static final int C = RoutingStaticTestFixture.C;
	private static final int D = RoutingStaticTestFixture.D;

	@Test
	public void targetLayerTransitionsReuseOnlyMatchingMasks() throws Exception
	{
		AStarRoutingSession session = new AStarRoutingSession();
		SiteGraph graph = session.graph(RoutingStaticTestFixture.create(), account(global(D, 2))).value();
		CollisionMap collision = emptyCollision();
		PreparedTarget either = AStarTesting.target(session, graph, collision, new int[] {D}, new int[] {3}).value();
		assertTrue(AStarTesting.target(session, graph, collision, D).reused());
		AStarRoutingSession.Lookup<PreparedTarget> banked = AStarTesting.target(session, graph, collision, new int[] {D}, new int[] {2});
		assertFalse(banked.reused());
		assertNotSame(either, banked.value());
		assertTrue(AStarTesting.target(session, graph, collision, new int[] {D}, new int[] {2}).reused());
		assertSame(either, AStarTesting.target(session, graph, collision, new int[] {D}, new int[] {3}).value());
	}

	@Test
	public void targetLayersAreOrderIndependentUnionDuplicatesAndCopyInputs() throws Exception
	{
		AStarRoutingSession session = new AStarRoutingSession();
		SiteGraph graph = session.graph(RoutingStaticTestFixture.create(), account(global(D, 2))).value();
		CollisionMap collision = emptyCollision();
		int[] tiles = {D, C, D}, masks = {1, 2, 2};
		PreparedTarget first = AStarTesting.target(session, graph, collision, tiles, masks).value();
		tiles[0] = A;
		masks[0] = 2;
		AStarRoutingSession.Lookup<PreparedTarget> reordered = AStarTesting.target(session, graph, collision,
			new int[] {C, D}, new int[] {2, 3});
		assertTrue(reordered.reused());
		assertSame(first, reordered.value());
		assertFalse(first.overlay().isTerminal(0, BankVisitState.CARRIED));
		assertTrue(first.overlay().isTerminal(1, BankVisitState.CARRIED) && first.overlay().isTerminal(1, BankVisitState.BANKED));
		assertFalse(AStarTesting.target(session, graph, collision, new int[] {C, D}, new int[] {3, 2}).reused());
	}

	@Test
	public void canonicalTilesAreUnsigned() throws Exception
	{
		SiteGraph graph = new SiteGraph(RoutingStaticTestFixture.create(), account(global(D, 2)));
		CollisionMap collision = emptyCollision();
		int upper = shortestpath.WorldPointUtil.packWorldPoint(1000, 1000, 3);
		TargetOverlay overlay = AStarTesting.overlay(graph, collision, new int[] {upper, C}, new int[] {2, 3});
		assertEquals(C, overlay.packedTarget(0));
		assertEquals(upper, overlay.packedTarget(1));
		assertTrue(overlay.isTerminal(0, BankVisitState.CARRIED));
		assertFalse(overlay.isTerminal(1, BankVisitState.CARRIED));
	}

	@Test
	public void graphIsReusedForAnEqualAccountFromAFreshCompile() throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		AStarRoutingSession session = new AStarRoutingSession();

		AStarRoutingSession.Lookup<SiteGraph> first = session.graph(stat, account(global(D, 2)));
		AStarRoutingSession.Lookup<SiteGraph> second = session.graph(stat, account(global(D, 2)));

		assertFalse(first.reused());
		assertTrue(second.reused());
		assertSame(first.value(), second.value());
	}

	@Test
	public void changedAccountRebuildsTheGraphAndDropsPreparedTargets() throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		CollisionMap collision = emptyCollision();
		AStarRoutingSession session = new AStarRoutingSession();
		SiteGraph before = session.graph(stat, account(global(D, 2))).value();
		AStarTesting.target(session, before, collision, D);

		AStarRoutingSession.Lookup<SiteGraph> after = session.graph(stat, account(global(D, 3)));

		assertFalse(after.reused());
		assertNotSame(before, after.value());
		assertFalse(AStarTesting.target(session, after.value(), collision, D).reused());
	}

	/** The route shows the graph's transports, so a spell must not stand in for a tablet that costs the same. */
	@Test
	public void swappingToAnotherKindOfTeleportRebuildsTheGraph() throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		AStarRoutingSession session = new AStarRoutingSession();
		Transport.TransportBuilder teleport = new Transport.TransportBuilder().destination(D).duration(2);
		session.graph(stat, account(teleport.type(TransportType.TELEPORTATION_SPELL).maxWildernessLevel(20).build()));

		Transport tablet = teleport.type(TransportType.TELEPORTATION_TABLET).maxWildernessLevel(20).build();
		AStarRoutingSession.Lookup<SiteGraph> swapped = session.graph(stat, account(tablet));
		assertFalse(swapped.reused());
		assertSame(tablet, swapped.value().preparedAccount().globalView(TeleportCapability.ALL, BankVisitState.CARRIED).rows[0].transport);

		assertFalse("usable deeper in the wilderness",
			session.graph(stat, account(teleport.maxWildernessLevel(30).build())).reused());
	}

	private static TransportItems item(int id, int quantity)
	{
		return new TransportItems(List.of(new ItemRequirement(new int[] {id}, new int[0], new int[0], quantity)));
	}

	/** As Kharedst's memoirs and the Book of the dead: the same trip at the same cost, by another name, item or object. */
	@Test
	public void swappingToAnotherTeleportOfTheSameKindRebuildsTheGraph() throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		AStarRoutingSession session = new AStarRoutingSession();
		Transport.TransportBuilder teleport = new Transport.TransportBuilder().destination(D).duration(2)
			.type(TransportType.TELEPORTATION_ITEM).maxWildernessLevel(20);
		session.graph(stat, account(teleport.displayInfo("Memoirs").itemRequirements(item(995, 1)).build()));

		assertFalse("another name", session.graph(stat, account(teleport.displayInfo("Book").build())).reused());
		Transport other = teleport.itemRequirements(item(995, 2)).build();
		AStarRoutingSession.Lookup<SiteGraph> swapped = session.graph(stat, account(other));
		assertFalse("another item", swapped.reused());
		assertSame(other, swapped.value().preparedAccount().globalView(TeleportCapability.ALL, BankVisitState.CARRIED).rows[0].transport);
		assertTrue("the same item, read anew",
			session.graph(stat, account(teleport.itemRequirements(item(995, 2)).build())).reused());
		assertFalse("another object", session.graph(stat, account(teleport.objectInfo("Travel Jeb 4803").build())).reused());
	}

	@Test
	public void changedBankAccessRebuildsTheGraphInBothDirections() throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		CollisionMap collision = emptyCollision();
		AStarRoutingSession session = new AStarRoutingSession();

		SiteGraph inaccessible = session.graph(stat, bankingAccount(java.util.Set.of())).value();
		AStarRoutingSession.Lookup<SiteGraph> accessible = session.graph(stat, bankingAccount(java.util.Set.of(BANK)));
		assertFalse(accessible.reused());
		assertTrue(search(accessible.value(), collision).reached());

		AStarRoutingSession.Lookup<SiteGraph> again = session.graph(stat, bankingAccount(java.util.Set.of()));
		assertFalse("a graph that may bank must not be reused for an account that may not", again.reused());
		assertNotSame(inaccessible, again.value());
		AStarForwardSearch.Result result = search(again.value(), collision);
		assertFalse(result.reached());
		assertFalse(result.path().stream().anyMatch(step -> step.getBankVisitState() == BankVisitState.BANKED));
	}

	@Test
	public void differentStaticDataRebuildsTheGraph() throws Exception
	{
		AStarRoutingSession session = new AStarRoutingSession();
		session.graph(RoutingStaticTestFixture.create(), account(global(D, 2)));

		assertFalse(session.graph(RoutingStaticTestFixture.create(), account(global(D, 2))).reused());
	}

	@Test
	public void preparedTargetIsReusedForNewStartsWithIdenticalResults() throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		CollisionMap collision = emptyCollision();
		PreparedRoutingAccount account = account(global(D, 2));
		AStarRoutingSession session = new AStarRoutingSession();
		SiteGraph graph = session.graph(stat, account).value();

		AStarRoutingSession.Lookup<PreparedTarget> first = AStarTesting.target(session, graph, collision, D);
		AStarRoutingSession.Lookup<PreparedTarget> second = AStarTesting.target(session, graph, collision, D);

		assertFalse(first.reused());
		assertTrue(second.reused());
		assertSame(first.value(), second.value());
		for (int start : new int[] {A, BANK, C})
		{
			TargetOverlay fresh = AStarTesting.overlay(new SiteGraph(stat, account), collision, D);
			AStarForwardSearch.Result expected = AStarTesting.search(fresh,
				PreparedHeuristic.prepare(fresh, ReverseLabelsOracle.compute(fresh)), start);
			AStarForwardSearch.Result actual = AStarTesting.search(second.value(), start, () -> false, 1);
			assertEquals(expected.reached(), actual.reached());
			assertEquals(expected.cost(), actual.cost());
			assertEquals(positions(expected), positions(actual));
		}
	}

	@Test
	public void leastRecentlyUsedTargetIsEvicted() throws Exception
	{
		CollisionMap collision = emptyCollision();
		AStarRoutingSession session = new AStarRoutingSession();
		SiteGraph graph = session.graph(RoutingStaticTestFixture.create(), account(global(D, 2))).value();
		// A session holds sixteen targets
		int[][] sets = java.util.stream.IntStream.range(0, 17).mapToObj(i -> new int[] {D + i}).toArray(int[][]::new);
		for (int i = 0; i < 16; i++) AStarTesting.target(session, graph, collision, sets[i]);
		assertTrue(AStarTesting.target(session, graph, collision, sets[0]).reused());

		AStarTesting.target(session, graph, collision, sets[16]);

		assertTrue(AStarTesting.target(session, graph, collision, sets[0]).reused());
		assertFalse(AStarTesting.target(session, graph, collision, sets[1]).reused());
	}

	@Test
	public void targetsAreNotSharedAcrossCollisionMaps() throws Exception
	{
		AStarRoutingSession session = new AStarRoutingSession();
		SiteGraph graph = session.graph(RoutingStaticTestFixture.create(), account(global(D, 2))).value();
		AStarTesting.target(session, graph, emptyCollision(), D);

		assertFalse(AStarTesting.target(session, graph, emptyCollision(), D).reused());
	}

	@Test
	public void graphsFromOutsideTheSessionAreNotCached() throws Exception
	{
		RoutingStatic stat = RoutingStaticTestFixture.create();
		CollisionMap collision = emptyCollision();
		AStarRoutingSession session = new AStarRoutingSession();
		SiteGraph outside = new SiteGraph(stat, account(global(D, 2)));

		AStarTesting.target(session, outside, collision, D);

		assertFalse(AStarTesting.target(session, outside, collision, D).reused());
	}

	private static List<Integer> positions(AStarForwardSearch.Result result)
	{
		return result.path().stream().map(PathStep::getPackedPosition).collect(Collectors.toList());
	}

	private static PreparedRoutingAccount account(Transport global)
	{
		TransportAvailability availability = TransportAvailabilityFixture.of(global);
		return new PreparedRoutingAccount(availability, availability, false, java.util.Set.of(), 0, java.util.Set.of(), 0,
			ignored -> 0);
	}

	/** Banks at BANK (reached by a local transport from A) to take the only teleport to D. */
	private static PreparedRoutingAccount bankingAccount(java.util.Set<Integer> accessibleBanks)
	{
		Transport toBank = new Transport.TransportBuilder().origin(A).destination(BANK)
			.type(TransportType.TRANSPORT).duration(1).build();
		return new PreparedRoutingAccount(TransportAvailabilityFixture.of(toBank),
			TransportAvailabilityFixture.of(global(D, 3)), true, accessibleBanks, 0, java.util.Set.of(), 0, ignored -> 0);
	}

	private static AStarForwardSearch.Result search(SiteGraph graph, CollisionMap collision)
	{
		TargetOverlay target = AStarTesting.overlay(graph, collision, D);
		return AStarTesting.search(target, PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target)), A);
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
