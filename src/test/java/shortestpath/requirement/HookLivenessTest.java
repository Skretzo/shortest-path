package shortestpath.requirement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.leagues.LeagueModeState;
import shortestpath.requirement.model.DestinationRequirements;
import shortestpath.requirement.model.VarCheckType;
import shortestpath.requirement.model.VarRequirement;
import shortestpath.settings.RespawnPoint;
import shortestpath.settings.TeleportationItem;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportCells;
import shortestpath.transport.TransportType;

/**
 * Hook liveness: every {@link RequirementHooks} seam must reach BOTH
 * consumers — the transport verdict and the bank-destination verdict —
 * after the middleware extraction. A hook that stopped being consulted
 * would fail to move either side of the matrix asserted here.
 *
 * <p>The seams under test are the same ones {@code PathfinderConfig}
 * implements through its private adapter and {@code TestPathfinderConfig}
 * overrides: {@code getQuestState} feeds the captured quest map, and the
 * varbit/varplayer methods are consulted per check against the captured
 * values. No {@code Requirements} internals are mocked — the chains are
 * real and the verdicts come from {@code check}/{@code satisfied}.
 */
public class HookLivenessTest
{
	private static final TeleportationItem MODE = TeleportationItem.INVENTORY;
	private static final int BANK_TILE = WorldPointUtil.packWorldPoint(1804, 9501, 0);

	private static RequirementContext capture(MapPlayerStateSource source, TestRequirementHooks hooks,
		List<Transport> transports, Map<Integer, List<DestinationRequirements>> bankRequirements)
	{
		return RequirementContext.capture(source, hooks, RequirementTestFixtures.policy(MODE), 0L,
			transports, bankRequirements.values().stream().flatMap(java.util.List::stream).collect(java.util.stream.Collectors.toList()), null, Set.of(), RespawnPoint.LUMBRIDGE, new LeagueModeState(), null, Set.of());
	}

	private static Requirements chain(RequirementContext context, TestRequirementHooks hooks)
	{
		return new Requirements(context, RequirementTestFixtures.policy(MODE), hooks);
	}

	// ------------------------------------------------------------------
	// getQuestState — consulted while capture snapshots declared quests.
	// ------------------------------------------------------------------

	@Test
	public void questHookMovesTheTransportVerdict()
	{
		Transport gated = new Transport.TransportBuilder()
			.type(TransportType.TRANSPORT)
			.origin(WorldPointUtil.packWorldPoint(2965, 3378, 0))
			.destination(WorldPointUtil.packWorldPoint(3213, 3424, 0))
			.quests(Set.of(Quest.TREE_GNOME_VILLAGE))
			.build();

		TestRequirementHooks finished = new TestRequirementHooks()
			.questState(QuestState.FINISHED);
		RequirementContext done = capture(new MapPlayerStateSource(), finished,
			List.of(gated), Map.of());
		assertTrue(chain(done, finished).check(gated) == RejectionReason.NONE);

		TestRequirementHooks unfinished = new TestRequirementHooks()
			.questState(QuestState.NOT_STARTED);
		RequirementContext notDone = capture(new MapPlayerStateSource(), unfinished,
			List.of(gated), Map.of());
		assertFalse(chain(notDone, unfinished).check(gated) == RejectionReason.NONE);
		assertEquals(RejectionReason.QUEST, chain(notDone, unfinished).check(gated));
	}

	@Test
	public void questHookMovesTheBankVerdict()
	{
		DestinationRequirements gated = RequirementTestFixtures.bankRequirements(
			null, Set.of(Quest.BONE_VOYAGE), null, null);

		TestRequirementHooks finished = new TestRequirementHooks()
			.questState(QuestState.FINISHED);
		RequirementContext done = capture(new MapPlayerStateSource(), finished,
			List.of(), Map.of(BANK_TILE, List.of(gated)));
		assertTrue(chain(done, finished).satisfied(gated));

		TestRequirementHooks unfinished = new TestRequirementHooks()
			.questState(QuestState.NOT_STARTED);
		RequirementContext notDone = capture(new MapPlayerStateSource(), unfinished,
			List.of(), Map.of(BANK_TILE, List.of(gated)));
		assertFalse(chain(notDone, unfinished).satisfied(gated));
		assertEquals(RejectionReason.QUEST, chain(notDone, unfinished).check(gated));
	}

	// ------------------------------------------------------------------
	// varChecks(VARBIT) — consulted per check against the captured map.
	// ------------------------------------------------------------------

	@Test
	public void varbitHookMovesTheTransportVerdictOnTheSameChain()
	{
		Transport gated = new Transport.TransportBuilder()
			.type(TransportType.TRANSPORT)
			.origin(WorldPointUtil.packWorldPoint(2965, 3378, 0))
			.destination(WorldPointUtil.packWorldPoint(3213, 3424, 0))
			.varRequirements(TransportCells.vars("4481=1", null))
			.build();
		RequirementContext context = RequirementTestFixtures.context()
			.varbitValues(Map.of(4481, 1)).build();
		TestRequirementHooks hooks = new TestRequirementHooks();
		Requirements requirements = chain(context, hooks);

		// The map satisfies the check; flipping the bypass flag forces the
		// failure polarity through the same already-built chain — proof the
		// gate reads the seam per call, not a verdict frozen at capture.
		assertTrue(requirements.check(gated) == RejectionReason.NONE);
		hooks.failVarbits(true);
		assertFalse(requirements.check(gated) == RejectionReason.NONE);
		assertEquals(RejectionReason.VARBIT, requirements.check(gated));
	}

	@Test
	public void varbitHookMovesTheBankVerdictOnTheSameChain()
	{
		DestinationRequirements gated = RequirementTestFixtures.bankRequirements(
			null, null, Set.of(new VarRequirement(VarRequirement.VarType.VARBIT, 4481, 1, VarCheckType.EQUAL)), null);
		RequirementContext context = RequirementTestFixtures.context()
			.varbitValues(Map.of(4481, 1)).build();
		TestRequirementHooks hooks = new TestRequirementHooks();
		Requirements requirements = chain(context, hooks);

		assertTrue(requirements.satisfied(gated));
		hooks.failVarbits(true);
		assertFalse(requirements.satisfied(gated));
		assertEquals(RejectionReason.VARBIT, requirements.check(gated));
	}

	// ------------------------------------------------------------------
	// varChecks(VARPLAYER) — same polarity, bank and transport.
	// ------------------------------------------------------------------

	@Test
	public void varPlayerHookMovesTheTransportVerdictOnTheSameChain()
	{
		Transport gated = new Transport.TransportBuilder()
			.type(TransportType.TRANSPORT)
			.origin(WorldPointUtil.packWorldPoint(2965, 3378, 0))
			.destination(WorldPointUtil.packWorldPoint(3213, 3424, 0))
			.varRequirements(TransportCells.vars(null, "4130>1999"))
			.build();
		RequirementContext context = RequirementTestFixtures.context()
			.varPlayerValues(Map.of(4130, 2000)).build();
		TestRequirementHooks hooks = new TestRequirementHooks();
		Requirements requirements = chain(context, hooks);

		assertTrue(requirements.check(gated) == RejectionReason.NONE);
		hooks.failVarPlayers(true);
		assertFalse(requirements.check(gated) == RejectionReason.NONE);
		assertEquals(RejectionReason.VARPLAYER, requirements.check(gated));
	}

	@Test
	public void varPlayerHookMovesTheBankVerdictOnTheSameChain()
	{
		DestinationRequirements gated = RequirementTestFixtures.bankRequirements(
			null, null, null,
			Set.of(new VarRequirement(VarRequirement.VarType.VARPLAYER, 4130, 1999, VarCheckType.GREATER)));
		RequirementContext context = RequirementTestFixtures.context()
			.varPlayerValues(Map.of(4130, 2000)).build();
		TestRequirementHooks hooks = new TestRequirementHooks();
		Requirements requirements = chain(context, hooks);

		assertTrue(requirements.satisfied(gated));
		hooks.failVarPlayers(true);
		assertFalse(requirements.satisfied(gated));
		assertEquals(RejectionReason.VARPLAYER, requirements.check(gated));
	}

	// ------------------------------------------------------------------
	// Kind isolation — each dispatched call sees only its own var family.
	// ------------------------------------------------------------------

	@Test
	public void varKindKnobsStayIsolatedAcrossTheCollapsedSeam()
	{
		Transport both = new Transport.TransportBuilder()
			.type(TransportType.TRANSPORT)
			.origin(WorldPointUtil.packWorldPoint(2965, 3378, 0))
			.destination(WorldPointUtil.packWorldPoint(3213, 3424, 0))
			.varRequirements(TransportCells.vars("4481=1", "4130>1999"))
			.build();
		Transport varPlayerOnly = new Transport.TransportBuilder()
			.type(TransportType.TRANSPORT)
			.origin(WorldPointUtil.packWorldPoint(2965, 3378, 0))
			.destination(WorldPointUtil.packWorldPoint(3213, 3424, 0))
			.varRequirements(TransportCells.vars(null, "4130>1999"))
			.build();
		Transport varbitOnly = new Transport.TransportBuilder()
			.type(TransportType.TRANSPORT)
			.origin(WorldPointUtil.packWorldPoint(2965, 3378, 0))
			.destination(WorldPointUtil.packWorldPoint(3213, 3424, 0))
			.varRequirements(TransportCells.vars("4481=1", null))
			.build();
		RequirementContext context = RequirementTestFixtures.context()
			.varbitValues(Map.of(4481, 1))
			.varPlayerValues(Map.of(4130, 2000))
			.build();
		TestRequirementHooks hooks = new TestRequirementHooks();
		Requirements requirements = chain(context, hooks);

		// All requirement sets pass their checks.
		assertTrue(requirements.check(both) == RejectionReason.NONE);
		assertTrue(requirements.check(varPlayerOnly) == RejectionReason.NONE);
		assertTrue(requirements.check(varbitOnly) == RejectionReason.NONE);

		// The varbit knob only fails the VARBIT dispatch — a varplayer-only
		// transport's verdict is unmoved.
		hooks.failVarbits(true);
		assertFalse(requirements.check(both) == RejectionReason.NONE);
		assertFalse(requirements.check(varbitOnly) == RejectionReason.NONE);
		assertEquals(RejectionReason.VARBIT, requirements.check(both));
		assertTrue(requirements.check(varPlayerOnly) == RejectionReason.NONE);

		// And symmetrically the varplayer knob only fails the VARPLAYER
		// dispatch — the varbit side keeps passing on the same chain.
		hooks.failVarbits(false);
		hooks.failVarPlayers(true);
		assertFalse(requirements.check(both) == RejectionReason.NONE);
		assertEquals(RejectionReason.VARPLAYER, requirements.check(both));
		assertTrue(requirements.check(varbitOnly) == RejectionReason.NONE);
	}
}
