package shortestpath.presentation;

import static org.junit.Assert.assertEquals;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.Test;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.WorldPointUtil;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

public class WhyNotCandidatesTest
{
	private static final int HERE = WorldPointUtil.packWorldPoint(3200, 3200, 0);
	private static final int RING_A = WorldPointUtil.packWorldPoint(2500, 3000, 0);
	private static final int RING_B = WorldPointUtil.packWorldPoint(2800, 3400, 0);
	private static final int FAR = WorldPointUtil.packWorldPoint(3000, 2900, 0);

	@Test
	public void groupsTheWaysToMakeEachJourneyNearestFirst()
	{
		Transport ringAToHere = ring(RING_A, HERE), ringBToHere = ring(RING_B, HERE), ringHereToA = ring(HERE, RING_A);
		// Five tiles away, outside the radius of 3 used below.
		int nearby = WorldPointUtil.packWorldPoint(3205, 3200, 0);
		Transport door = new Transport.TransportBuilder().origin(nearby).destination(nearby + 1)
			.type(TransportType.TRANSPORT).objectInfo("Open Door 1234").duration(1).build();
		Transport teleport = new Transport.TransportBuilder().destination(WorldPointUtil.packWorldPoint(3202, 3200, 0))
			.type(TransportType.TELEPORTATION_SPELL).displayInfo("Varrock Teleport").duration(4).build();
		Transport elsewhere = new Transport.TransportBuilder().destination(FAR)
			.type(TransportType.TELEPORTATION_SPELL).displayInfo("Elsewhere").duration(4).build();
		PrimitiveIntHashMap<Transport[]> transports = new PrimitiveIntHashMap<>(4);
		transports.put(RING_A, new Transport[] {ringAToHere});
		transports.put(RING_B, new Transport[] {ringBToHere});
		transports.put(HERE, new Transport[] {ringHereToA});
		transports.put(nearby, new Transport[] {door});

		List<WhyNotCandidates.Choice> choices = WhyNotCandidates.near(3200, 3200, 3, transports,
			new Transport[] {teleport, elsewhere}, transport -> true, 4);

		assertEquals(List.of("Fairy ring from here", "Fairy ring to here", "Varrock Teleport"),
			choices.stream().map(WhyNotCandidates.Choice::getName).collect(Collectors.toList()));
		assertEquals(List.of(ringAToHere, ringBToHere), choices.get(1).getTransports());
		assertEquals(List.of(ringHereToA), choices.get(0).getTransports());
	}

	@Test
	public void offersAShortHopUnderTheMouseByItsMenuText()
	{
		int pipeStart = WorldPointUtil.packWorldPoint(3201, 3200, 0);
		int pipeEnd = WorldPointUtil.packWorldPoint(3205, 3200, 0);
		Transport there = shortcut(pipeStart, pipeEnd), back = shortcut(pipeEnd, pipeStart);
		PrimitiveIntHashMap<Transport[]> transports = new PrimitiveIntHashMap<>(2);
		transports.put(pipeStart, new Transport[] {there});
		transports.put(pipeEnd, new Transport[] {back});

		List<WhyNotCandidates.Choice> choices = WhyNotCandidates.near(3200, 3200, 10, transports,
			new Transport[0], transport -> true, 4);

		assertEquals(1, choices.size());
		assertEquals("Squeeze-through Pipe", choices.get(0).getName());
		assertEquals("both directions are one choice", Set.of(there, back), new HashSet<>(choices.get(0).getTransports()));

		assertEquals("a short hop outside the radius is not offered", List.of(),
			WhyNotCandidates.near(3199, 3198, 1, transports, new Transport[0], transport -> true, 4));
	}

	private static Transport shortcut(int origin, int destination)
	{
		return new Transport.TransportBuilder().origin(origin).destination(destination)
			.type(TransportType.AGILITY_SHORTCUT).objectInfo("Squeeze-through Pipe 16511").duration(4).build();
	}

	private static Transport ring(int origin, int destination)
	{
		return new Transport.TransportBuilder().origin(origin).destination(destination)
			.type(TransportType.FAIRY_RING).duration(5).build();
	}
}
