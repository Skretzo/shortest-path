package shortestpath.pathfinder.sailing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.SplitFlagMap;
import shortestpath.pathfinder.TestWorldData;
import shortestpath.sailing.BoatSpeed;
import shortestpath.sailing.SeaArea;
import shortestpath.transport.Transport;

/** The generated sailing data: current with what it comes from, sailable, and what the search's estimate knows from it. */
public class SailingDataTest
{
	private static final CollisionMap MAP = new CollisionMap(TestWorldData.map());

	@Test
	public void theSailingLayerIsCurrent()
	{
		String expected = SailingDataFingerprint.of(SailingDataFingerprint.resource("/collision-map.zip"), SailingMoorings.all());
		assertEquals("the collision map's sailing layer is stale: run shortest-path-tooling's ./gradlew sailingData", expected,
			new String(MAP.layers(SeaFlags.LAYER).get(SeaFlags.INPUTS), java.nio.charset.StandardCharsets.UTF_8).trim());
	}

	@Test
	public void theRaftReachesFurtherThanTheSloop()
	{
		// Lum Lagoon, behind a channel the sloop's hull can't get through: no water for a sloop, though it is sea
		int lagoon = WorldPointUtil.packWorldPoint(3255, 3140, 0);
		SeaFlags flags = SeaFlags.of(MAP);
		assertTrue(flags.contains(lagoon));
		for (SailingVessel.Kind kind : new SailingVessel.Kind[] {SailingVessel.Kind.RAFT, SailingVessel.Kind.SLOOP})
		{
			SailingVessel vessel = SailingVessel.of(kind, BoatSpeed.ESTIMATED).withAreas(SeaArea.ALL);
			boolean any = false;
			for (int tile : Tiles.within(lagoon, 3)) any |= flags.water(vessel, tile);
			assertEquals(kind.toString(), kind == SailingVessel.Kind.RAFT, any);
		}
	}

	@Test
	public void aBoatSailsTheLegItsPartsAllow()
	{
		// Each boat sails a leg through only the areas its parts let it into; another part never makes it dearer, and
		// for some legs a boat without every part goes another way
		SailingLegs legs = SeaFlags.of(MAP).legs();
		List<SailingMooring> moorings = SailingMoorings.all();
		int differ = 0;
		for (SailingVessel.Kind kind : SailingVessel.Kind.values())
		{
			SailingVessel bare = SailingVessel.of(kind, BoatSpeed.FASTEST);
			for (int i = 0; i < moorings.size(); i += 3)
			{
				for (int j = 1; j < moorings.size(); j += 2)
				{
					SailingMooring from = moorings.get(i), to = moorings.get(j);
					if (from == to || !from.fits(bare) || !to.fits(bare)) continue;
					for (int mask = 0; mask < 1 << SeaArea.values().length; mask++)
					{
						SailingVessel vessel = bare.withAreas(areas(mask));
						SailingLegs.Leg leg = legs.leg(vessel, from, to);
						if (leg == null) continue;
						assertEquals(name(vessel, from, to), 0, leg.areas & ~SailingLegs.mask(vessel.areas()));
						for (SeaArea area : SeaArea.values())
						{
							if (vessel.areas().contains(area) || !kind.fits(area)) continue;
							Set<SeaArea> more = EnumSet.of(area);
							more.addAll(vessel.areas());
							SailingLegs.Leg fitted = legs.leg(bare.withAreas(more), from, to);
							assertNotNull(fitted);
							assertTrue(fitted.cost <= leg.cost);
							if (fitted != leg) differ++;
						}
					}
				}
			}
		}
		assertTrue(differ > 100);
	}

	@Test
	public void everyLegIsSailable()
	{
		// Replayed move by move at the fastest speed: it casts off and docks in range, turns a heading a tick at most,
		// clears its hull, and goes only through the areas it says
		SailingLegs legs = SeaFlags.of(MAP).legs();
		SeaFlags flags = SeaFlags.of(MAP);
		SailingMoves moves = SailingMoves.forSpeed(BoatSpeed.tilesPerTick(BoatSpeed.FASTEST)).withSlow();
		List<SailingMooring> moorings = SailingMoorings.all();
		int sailed = 0;
		for (SailingVessel.Kind kind : SailingVessel.Kind.values())
		{
			BoatHull hull = new BoatHull(SailingVessel.of(kind, BoatSpeed.FASTEST));
			for (SailingVessel vessel : List.of(SailingVessel.of(kind, BoatSpeed.FASTEST), SailingVessel.of(kind, BoatSpeed.FASTEST).withAreas(SeaArea.ALL)))
			{
				for (int i = 0; i < moorings.size(); i += 2)
				{
					for (int j = 0; j < moorings.size(); j += 3)
					{
						SailingMooring from = moorings.get(i), to = moorings.get(j);
						SailingLegs.Leg leg = from == to ? null : legs.leg(vessel, from, to);
						if (leg == null) continue;
						String name = name(vessel, from, to);
						int[] tiles = SailingLegs.tiles(leg);
						assertTrue(name, from.inDockingRange(tiles[0]));
						assertTrue(name, to.inDockingRange(tiles[tiles.length - 1]));
						int ticks = 0, facing = leg.heading;
						for (int k = 1; k < tiles.length; k++)
						{
							int x = WorldPointUtil.unpackWorldX(tiles[k - 1]), y = WorldPointUtil.unpackWorldY(tiles[k - 1]);
							int dx = WorldPointUtil.unpackWorldX(tiles[k]) - x, dy = WorldPointUtil.unpackWorldY(tiles[k]) - y;
							int move = moves.indexOf(dx, dy);
							assertTrue(name + " move " + k, move >= 0);
							int heading = moves.heading(move), turn = Math.abs(heading - facing);
							assertTrue(name + " move " + k, Math.min(turn, 16 - turn) <= moves.ticks(move));
							ticks += moves.ticks(move);
							facing = heading;
							assertTrue(name + " move " + k, hull.canMove(MAP, x, y, 0, heading, dx, dy));
							SeaArea area = flags.area(tiles[k]);
							assertTrue(name + " move " + k, area == null || (leg.areas & 1 << area.ordinal()) != 0);
						}
						assertEquals(name, leg.ticks, ticks);
						sailed++;
					}
				}
			}
		}
		assertTrue(sailed > 1000);
	}

	@Test
	public void aBoatWithoutThePartTakesTheLegRound()
	{
		// Pandemonium to Dognose Island: a raft with the stormy sails goes through Tempor Tantrum, one without them
		// round it
		SailingLegs legs = SeaFlags.of(MAP).legs();
		SailingMooring pandemonium = mooring("The Pandemonium"), dognose = mooring("Dognose Island");
		SailingVessel raft = SailingVessel.of(SailingVessel.Kind.RAFT, BoatSpeed.FASTEST);
		SailingVessel stormy = raft.withAreas(Set.of(SeaArea.TEMPOR_TANTRUM));
		SailingLegs.Leg through = legs.leg(stormy, pandemonium, dognose), round = legs.leg(raft, pandemonium, dognose);
		assertTrue((through.areas & 1 << SeaArea.TEMPOR_TANTRUM.ordinal()) != 0);
		assertTrue(round.cost > through.cost);
		assertTrue((round.areas & 1 << SeaArea.TEMPOR_TANTRUM.ordinal()) == 0);
	}

	@Test
	public void aSlowerBoatsLegIsTimedByItsOwnMoves()
	{
		// A slower boat follows the line the fastest sailed, timed by its own moves: about as long as its own way between
		// the same tiles, and never much quicker, as scaling by its top speed alone made it. The fastest boat's leg takes
		// what it was sailed in
		SailingLegs legs = SeaFlags.of(MAP).legs();
		SeaFlags flags = SeaFlags.of(MAP);
		List<SailingMooring> moorings = SailingMoorings.all();
		SailingVessel fastest = SailingVessel.of(SailingVessel.Kind.RAFT, BoatSpeed.FASTEST).withAreas(SeaArea.ALL);
		int checked = 0;
		for (int speed : new int[] {192, 256})
		{
			SailingVessel vessel = SailingVessel.of(SailingVessel.Kind.RAFT, speed).withAreas(SeaArea.ALL);
			for (int i = 0; i < moorings.size(); i += 9)
			{
				for (int j = 4; j < moorings.size(); j += 11)
				{
					SailingMooring from = moorings.get(i), to = moorings.get(j);
					SailingLegs.Leg leg = from == to ? null : legs.leg(vessel, from, to);
					if (leg == null) continue;
					String name = name(vessel, from, to);
					assertEquals(name, leg.ticks, SailingLegs.ticks(leg, fastest));
					int[] tiles = SailingLegs.tiles(leg);
					SeaSearch.Path own = new SeaSearch(flags, vessel, new int[] {tiles[tiles.length - 1]}).sail(new int[] {tiles[0]}, Integer.MAX_VALUE);
					// Over a short way a tick's rounding is most of the difference
					if (own == null || own.ticks < 20) continue;
					int timed = SailingLegs.ticks(leg, vessel);
					assertTrue(name + ": " + timed + " against its own " + own.ticks,
						timed >= 0.97 * own.ticks && timed <= 1.1 * own.ticks);
					checked++;
				}
			}
		}
		assertTrue(checked > 20);
	}

	@Test
	public void aLegTransportIsTheBoatsOwnLeg()
	{
		// Sailing between moorings is a transport: boarding, the boat's stored leg and stepping off, with or without
		// its parts
		SailingLegs legs = SeaFlags.of(MAP).legs();
		List<SailingMooring> moorings = SailingMoorings.all();
		int sailed = 0;
		for (SailingVessel.Kind kind : SailingVessel.Kind.values())
		{
			for (SailingVessel vessel : List.of(SailingVessel.of(kind, 192), SailingVessel.of(kind, 384).withAreas(SeaArea.ALL)))
			{
				Map<Long, Integer> edges = durations(SailingTransports.of(atEveryDock(vessel), moorings, legs, transport -> false));
				for (int i = 0; i < moorings.size(); i += 7)
				{
					for (int j = 3; j < moorings.size(); j += 11)
					{
						SailingMooring from = moorings.get(i), to = moorings.get(j);
						if (from == to || !from.fits(vessel) || !to.fits(vessel)) continue;
						SailingLegs.Leg leg = legs.leg(vessel, from, to);
						Integer estimate = edges.get(key(from.landTile(), to.landTile()));
						assertEquals(name(vessel, from, to), leg == null, estimate == null);
						if (leg == null) continue;
						sailed++;
						assertEquals(name(vessel, from, to),
							SailingMooring.BOARD_TICKS + SailingLegs.ticks(leg, vessel) + SailingMooring.DISEMBARK_TICKS, (int) estimate);
					}
				}
			}
		}
		assertTrue(sailed > 50);
	}

	@Test
	public void aSailingTransportCarriesItsBoatAndHowToDrawIt()
	{
		// The search keeps its prepared graph across refreshes, so a route may carry a transport an earlier refresh made:
		// it draws by what it carries, not by looking it up
		SailingFleet fleet = new SailingFleet(List.of(SailingFleet.Boat.at(SailingVessel.of(SailingVessel.Kind.RAFT, 256),
			mooring("Port Sarim").dock(), SailingFleet.UNAVAILABLE, 0)), null);
		Collection<Transport> transports = SailingTransports.of(fleet, SailingMoorings.all(), SeaFlags.of(MAP).legs(), transport -> false).all();
		assertFalse(transports.isEmpty());
		for (Transport transport : transports)
		{
			assertEquals(SailingVessel.Kind.RAFT.ordinal(), transport.getSailing().getBoatType());
			assertTrue(transport.getSailing().getTiles().get().length > 0);
		}
	}

	@Test
	public void aBoatAShipwrightBringsNeedsItsFee()
	{
		SailingMooring sarim = mooring("Port Sarim"), pandemonium = mooring("The Pandemonium");
		SailingVessel vessel = SailingVessel.of(SailingVessel.Kind.SKIFF, 256);
		// Moored at the Pandemonium, brought to Port Sarim for 500 coins
		SailingFleet fleet = new SailingFleet(List.of(SailingFleet.Boat.at(vessel, pandemonium.dock(), 500, 0)), null);
		boolean fromSarim = false, fromPandemonium = false;
		for (Transport transport : SailingTransports.of(fleet, SailingMoorings.all(), SeaFlags.of(MAP).legs(), transport -> false).all())
		{
			boolean fee = transport.getItemRequirements() != null && !transport.getItemRequirements().getRequirements().isEmpty();
			if (transport.getOrigin() == sarim.landTile())
			{
				fromSarim = true;
				assertTrue(fee);
				assertTrue(transport.getDisplayInfo().startsWith("Recover skiff (500 gp), then sail to "));
			}
			if (transport.getOrigin() == pandemonium.landTile())
			{
				fromPandemonium = true;
				assertFalse(fee);
			}
		}
		assertTrue(fromSarim && fromPandemonium);
	}

	@Test
	public void aBoatCastsOffWhereItCouldDock()
	{
		SeaFlags flags = SeaFlags.of(MAP);
		for (SailingMooring mooring : SailingMoorings.all())
		{
			for (SailingVessel.Kind kind : SailingVessel.Kind.values())
			{
				SailingVessel vessel = SailingVessel.of(kind, BoatSpeed.ESTIMATED).withAreas(SeaArea.ALL);
				if (!mooring.fits(vessel)) continue;
				BoatHull hull = new BoatHull(vessel);
				for (int tile : flags.castOff(mooring, vessel))
				{
					// Never the berth: a boat state, in docking range, its hull clear facing some heading
					assertTrue(mooring.inDockingRange(tile));
					assertTrue(vessel.canEnter(flags.area(tile)));
					assertTrue(TestSail.fits(hull, MAP, WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile),
						WorldPointUtil.unpackWorldPlane(tile)));
				}
			}
		}
	}

	@Test
	public void theSeaLayerIsNotKeptAtRuntime()
	{
		SplitFlagMap runtime = SplitFlagMap.fromResources();
		assertTrue(runtime.layers("sea").isEmpty());
		assertEquals(Set.of(SeaFlags.ENTRY, SeaFlags.INPUTS, SailingLegs.ENTRY),
			runtime.layers(SeaFlags.LAYER).keySet());
	}

	@Test
	public void theCellsReachAndNeverPriceATripAboveItsStoredLeg()
	{
		// Every stored leg sails a way between two moorings, so the cells must show the boat gets there, in no more than it takes
		SeaFlags flags = SeaFlags.of(MAP);
		SailingLegs legs = flags.legs();
		int checked = 0, tighter = 0;
		for (SailingVessel.Kind kind : SailingVessel.Kind.values())
		{
			SailingVessel vessel = SailingVessel.of(kind, BoatSpeed.FASTEST).withAreas(SeaArea.ALL);
			// Each mooring arrived at in turn, so the cells' distances to it are worked out once
			for (SailingMooring to : SailingMoorings.all())
			{
				for (SailingMooring from : SailingMoorings.all())
				{
					SailingLegs.Leg leg = from == to || !from.fits(vessel) || !to.fits(vessel) ? null : legs.leg(vessel, from, to);
					if (leg == null) continue;
					int[] a = flags.castOff(from, vessel), b = flags.castOff(to, vessel);
					int least = new SeaSearch(flags, vessel, b).leastTicks(a), sailed = SailingLegs.ticks(leg, vessel);
					assertTrue(kind + " " + from.name() + " to " + to.name() + ": " + least + " > " + sailed, least <= sailed);
					if (least > 0) tighter++;
					checked++;
				}
			}
		}
		assertTrue(checked > 1000);
		assertTrue(tighter > checked / 2);
	}

	static SailingMooring mooring(String name)
	{
		return SailingMoorings.all().stream().filter(m -> m.name().equals(name)).findFirst().orElseThrow();
	}

	// A boat and the moorings it sails between, for a failure's message
	private static String name(SailingVessel vessel, SailingMooring from, SailingMooring to)
	{
		return vessel.kind() + "@" + vessel.speed() + vessel.areas() + " " + from.name() + " to " + to.name();
	}

	private static Set<SeaArea> areas(int mask)
	{
		Set<SeaArea> areas = EnumSet.noneOf(SeaArea.class);
		for (SeaArea area : SeaArea.values()) if ((mask & 1 << area.ordinal()) != 0) areas.add(area);
		return areas;
	}

	private static long key(int origin, int destination)
	{
		return ((long) origin << 32) | (destination & 0xFFFFFFFFL);
	}

	// Each transport's duration, by origin and destination
	// The vessel moored at every dock
	private static SailingFleet atEveryDock(SailingVessel vessel)
	{
		List<SailingFleet.Boat> boats = new ArrayList<>();
		for (SailingMooring mooring : SailingMoorings.all())
			if (mooring.dock() >= 0) boats.add(SailingFleet.Boat.at(vessel, mooring.dock(), SailingFleet.UNAVAILABLE, 0));
		return new SailingFleet(boats, null);
	}

	private static Map<Long, Integer> durations(SailingTransports transports)
	{
		Map<Long, Integer> found = new HashMap<>();
		for (Transport transport : transports.all())
			found.merge(key(transport.getOrigin(), transport.getDestination()), transport.getDuration(), Math::min);
		return found;
	}

}
