package shortestpath.pathfinder.sailing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.*;
import net.runelite.api.Quest;
import net.runelite.api.Skill;
import org.junit.Test;
import shortestpath.sailing.BoatSpeed;
import shortestpath.Util;
import shortestpath.requirement.model.VarRequirement;
import shortestpath.WorldPointUtil;
import shortestpath.transport.Transport;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.TestWorldData;
import shortestpath.transport.parser.Tsv;

/** The mooring data and the sea it opens onto. */
public class SailingMooringsTest
{
	@Test
	public void everyLandTileIsWalkable()
	{
		// Boarding and docking are transports, and obey their rule: a route walks onto the land tile to board, and off it
		// once docked, so it is never blocked
		CollisionMap map = new CollisionMap(TestWorldData.map());
		List<String> blocked = new ArrayList<>();
		for (SailingMooring mooring : SailingMoorings.all())
		{
			int tile = mooring.landTile();
			if (map.isBlocked(WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile), WorldPointUtil.unpackWorldPlane(tile)))
				blocked.add(mooring.name() + " " + WorldPointUtil.unpackWorldX(tile) + " " + WorldPointUtil.unpackWorldY(tile));
		}
		assertEquals("blocked land tiles: " + blocked, List.of(), blocked);
	}

	@Test
	public void everyLandTileOpensOntoLand()
	{
		// A walkable tile can still be cut off by the rocks or water round it, and a route can't walk on from there
		CollisionMap map = new CollisionMap(TestWorldData.map());
		for (SailingMooring mooring : SailingMoorings.all())
		{
			Set<Integer> reached = new LinkedHashSet<>(Set.of(mooring.landTile()));
			Deque<Integer> open = new ArrayDeque<>(reached);
			while (!open.isEmpty() && reached.size() < 30)
			{
				int tile = open.remove(), x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile);
				if (map.n(x, y, 0) && reached.add(point(x, y + 1))) open.add(point(x, y + 1));
				if (map.s(x, y, 0) && reached.add(point(x, y - 1))) open.add(point(x, y - 1));
				if (map.e(x, y, 0) && reached.add(point(x + 1, y))) open.add(point(x + 1, y));
				if (map.w(x, y, 0) && reached.add(point(x - 1, y))) open.add(point(x - 1, y));
			}
			assertTrue(mooring.name() + " lands on only " + reached.size() + " tiles", reached.size() >= 30);
		}
	}

	@Test
	public void everyBoatTeleportWithADestinationBringsItToAMooring()
	{
		// They are matched by tile, so one that is off by a tile is never offered
		assertFalse(SailingTransports.SUMMONS_TO.isEmpty());
		for (Transport teleport : SailingTransports.SUMMONS_TO)
			assertNotNull(teleport.getDisplayInfo(), SailingMoorings.atLand(teleport.getDestination()));
	}

	@Test
	public void everyMooringParsesWithItsRequirements()
	{
		List<SailingMooring> moorings = SailingMoorings.all();
		assertEquals(61, moorings.size());
		SailingMooring sarim = byName(moorings, "Port Sarim");
		assertEquals(1, sarim.requirements().getSkillLevels().get(Skill.SAILING));
		SailingMooring summerShore = byName(moorings, "The Summer Shore");
		assertEquals(45, summerShore.requirements().getSkillLevels().get(Skill.SAILING));
		// Troubled Tortugans started: its progress varbit above 0
		VarRequirement started = summerShore.requirements().getVarRequirements().iterator().next();
		assertEquals(net.runelite.api.gameval.VarbitID.TT, started.getId());
		assertEquals(0, started.getValue());
		assertTrue(started.isVarbit());
		assertTrue(byName(moorings, "Corsair Cove").requirements().getQuests().contains(Quest.THE_CORSAIR_CURSE));
		// Wyrmscraig Cavern: only a raft or a skiff, with Fallen From Grace started
		SailingMooring cavern = byName(moorings, "Wyrmscraig Cavern");
		assertEquals(60, cavern.dock());
		assertTrue(cavern.fits(SailingVessel.of(SailingVessel.Kind.SKIFF, 256)));
		assertFalse(cavern.fits(SailingVessel.of(SailingVessel.Kind.SLOOP, 256)));
		assertEquals(net.runelite.api.gameval.VarbitID.FFG, cavern.requirements().getVarRequirements().iterator().next().getId());
		for (int i = 0; i < moorings.size(); i++) assertEquals(i, moorings.get(i).id());
	}

	@Test
	public void everyLandTileIsWalkableAndEveryBerthOpensOntoTheSea()
	{
		CollisionMap map = new CollisionMap(TestWorldData.map());
		List<SailingMooring> moorings = SailingMoorings.all();
		SeaFlags sea = SeaFlags.of(map);
		for (SailingMooring mooring : moorings)
		{
			int land = mooring.landTile();
			assertFalse(mooring + " land is blocked",
				map.isBlocked(WorldPointUtil.unpackWorldX(land), WorldPointUtil.unpackWorldY(land), 0));
			assertFalse(mooring + " land is not sea", sea.contains(land));
			int berth = mooring.berthTile();
			boolean opens = false;
			for (int dy = -3; dy <= 3; dy++)
				for (int dx = -3; dx <= 3; dx++)
					opens |= sea.contains(WorldPointUtil.packWorldPoint(WorldPointUtil.unpackWorldX(berth) + dx,
						WorldPointUtil.unpackWorldY(berth) + dy, 0));
			assertTrue(mooring + " berth", opens);
		}
	}

	@Test
	public void theSeaIsWaterNotLand()
	{
		CollisionMap map = new CollisionMap(TestWorldData.map());
		SeaFlags sea = SeaFlags.of(map);
		assertTrue(sea.contains(point(3045, 3180)));
		assertTrue("the Mudskipper Point dive site", sea.contains(point(2979, 3085)));
		assertTrue("past the Elid Delta islands", sea.contains(point(3273, 2738)));
		assertFalse("Lumbridge", sea.contains(point(3222, 3218)));
		assertFalse("a clue on the Great Conch", sea.contains(point(3143, 2423)));
		assertFalse("Dognose Island's mooring", sea.contains(point(3060, 2639)));
		List<SailingMooring> moorings = SailingMoorings.all();
		SailingVessel raft = SailingVessel.of(SailingVessel.Kind.RAFT, BoatSpeed.ESTIMATED)
			.withAreas(shortestpath.sailing.SeaArea.ALL);
		assertTrue(sea.castOff(byName(moorings, "Port Sarim"), raft).length > 0);
		assertNotNull("Port Sarim and Dognose Island are on the same sea",
			SeaFlags.of(map).legs().leg(raft, byName(moorings, "Port Sarim"), byName(moorings, "Dognose Island")));
		assertTrue("a raft can get to the dive site", sea.water(raft, point(2979, 3085)));
	}

	@Test
	public void everyMooringQuestIsKnown() throws Exception
	{
		// The loader drops a quest name it doesn't know, which would drop a requirement
		List<SailingMooring> moorings = SailingMoorings.all();
		List<Map<String, String>> rows = Tsv.rows(Util.resourceString(SailingMoorings.RESOURCE));
		for (int i = 0; i < rows.size(); i++)
		{
			assertEquals(rows.get(i).get("Name"), names(rows.get(i).get("Quests")),
				moorings.get(i).requirements().getQuests().size());
		}
	}

	private static int names(String quests)
	{
		return quests.isEmpty() ? 0 : quests.split(";").length;
	}

	private static SailingMooring byName(List<SailingMooring> moorings, String name)
	{
		return moorings.stream().filter(m -> m.name().equals(name)).findFirst().orElseThrow();
	}

	private static int point(int x, int y)
	{
		return WorldPointUtil.packWorldPoint(x, y, 0);
	}
}
