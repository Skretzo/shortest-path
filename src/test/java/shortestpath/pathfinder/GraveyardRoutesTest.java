package shortestpath.pathfinder;

import static org.junit.Assert.*;

import com.google.gson.GsonBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import net.runelite.api.Skill;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.astar.*;
import shortestpath.transport.Transport;

public class GraveyardRoutesTest
{
	private static final int DOCK = tile(2757, 3970), CAVE = tile(2803, 3994), ENTRY = tile(2719, 10482);
	private final CollisionMap collision = new CollisionMap(TestWorldData.map());
	private final List<Transport> area = TestWorldData.rawTransports().values().stream().flatMap(Set::stream)
		.filter(t -> local(t.getOrigin()) && local(t.getDestination()))
		.collect(Collectors.toList());
	private final List<Map<String, Object>> reports = new ArrayList<>();

	@Test
	public void routesCoverBothProwStatesAndEveryDraftDestination() throws Exception
	{
		List<Transport> locked = available(68, 1, 0, 0);
		check("cave-with-second-prow-locked", DOCK, CAVE, locked, true);
		int longCost = (int) reports.get(0).get("cost");
		check("return-with-second-prow-locked", CAVE, DOCK, locked, true);
		assertTrue(locked.stream().noneMatch(t -> t.getVarRequirements().stream().anyMatch(v -> v.getId() == 16978)));
		List<Transport> open = available(68, 1, 1, 1);
		check("cave-with-shortcut-open", DOCK, CAVE, open, true);
		assertTrue(longCost > (int) reports.get(2).get("cost"));
		check("rellekka-to-cave", tile(2632, 3703), ENTRY, open, true);
		check("cave-to-rellekka", ENTRY, tile(2632, 3703), open, true);
		check("course-to-first-debris-end", ENTRY, tile(2754, 10547), open, true);
		check("course-to-second-debris-end", ENTRY, tile(2684, 10509), open, true);
		check("course-finish", tile(2684, 10509), ENTRY, open, true);
		check("secret-chest-with-visibility", ENTRY, tile(2695, 10486), open, true);
		check("quest-eastern-echo", ENTRY, tile(2767, 10502), available(47, 1, 0, 0), true);
		check("quest-northern-echo", ENTRY, tile(2768, 10565), available(47, 1, 0, 0), true);
		check("quest-western-echo", ENTRY, tile(2668, 10553), available(47, 1, 0, 0), true);
		check("rellekka-before-warband", tile(2632, 3703), ENTRY, available(42, 1, 0, 0), false);
		check("secret-chest-without-visibility", ENTRY, tile(2695, 10486), available(68, 1, 1, 0), false);
		for (Transport t : area)
		{
			if (t.getVarRequirements().isEmpty()) continue;
			List<Transport> active = available(47, 1, 1, 1);
			if (!active.contains(t)) active = open;
			if (!active.contains(t)) continue;
			check("coverage-" + reports.size(), DOCK, t.getDestination(), active, true);
		}
		Path output = Path.of("build/transport-origin-maps/graveyard/routes.json");
		Files.createDirectories(output.getParent());
		Files.writeString(output, new GsonBuilder().setPrettyPrinting().create().toJson(reports));
	}

	private List<Transport> available(int quest, int firstProw, int secondProw, int visibility)
	{
		Map<Integer, Integer> vars = Map.of(16952, quest, 16957, firstProw, 16978, secondProw, 15152, visibility);
		return area.stream().filter(t -> t.getSkillLevels().get(Skill.AGILITY) <= 65)
			.filter(t -> t.getVarRequirements().stream().allMatch(v -> v.check(vars, 0)))
			.sorted(Comparator.comparingInt(Transport::getOrigin).thenComparingInt(Transport::getDestination))
			.collect(Collectors.toList());
	}

	private void check(String name, int start, int end, List<Transport> active, boolean expected)
	{
		TransportAvailability availability = TransportAvailabilityFixture.of(active.toArray(new Transport[0]));
		PreparedRoutingAccount account = PreparedRoutingAccount.compile(availability, availability, false,
			Set.of(), 0, true, ignored -> 0);
		TargetOverlay target = new TargetOverlay(new SiteGraph(TestWorldData.routingStatic(), account), collision, end);
		AStarForwardSearch.Result result = AStarForwardSearch.search(target,
			PreparedHeuristic.prepare(target, ReverseLabelsOracle.compute(target)), start);
		assertEquals(name, expected, result.reached());
		List<int[]> points = new ArrayList<>();
		List<Map<String, Object>> jumps = new ArrayList<>();
		List<PathStep> steps = result.path();
		for (int i = 0; i < steps.size(); i++)
		{
			int p = steps.get(i).getPackedPosition();
			points.add(xyz(p));
			if (i == 0) continue;
			int prev = steps.get(i - 1).getPackedPosition();
			active.stream().filter(t -> t.getOrigin() == prev && t.getDestination() == p).findFirst()
				.ifPresent(t -> jumps.add(Map.of("from", xyz(prev), "to", xyz(p), "action", t.getObjectInfo())));
		}
		reports.add(Map.of("name", name, "reached", result.reached(), "cost", result.cost(),
			"start", xyz(start), "target", xyz(end), "points", points, "transports", jumps));
		System.out.println(name + ": reached=" + result.reached() + ", cost=" + result.cost() + ", transports=" + jumps.size());
	}

	private static boolean local(int p)
	{
		int[] c = xyz(p);
		return c[2] == 0 && ((c[0] >= 2750 && c[0] <= 2820 && c[1] >= 3960 && c[1] <= 4040)
			|| (c[0] >= 2660 && c[0] <= 2790 && c[1] >= 10475 && c[1] <= 10625)
			|| (c[0] == 2632 && c[1] == 3703));
	}

	private static int tile(int x, int y) { return WorldPointUtil.packWorldPoint(x, y, 0); }
	private static int[] xyz(int p)
	{
		return new int[]{WorldPointUtil.unpackWorldX(p), WorldPointUtil.unpackWorldY(p), WorldPointUtil.unpackWorldPlane(p)};
	}
}
