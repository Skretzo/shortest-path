package shortestpath.pathfinder.sailing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.BankVisitState;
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
			SeaFlags.of(MAP).inputs());
	}

	@Test
	public void theRaftReachesFurtherThanTheSloop()
	{
		// Lum Lagoon, behind a channel the sloop's hull can't get through: no water for a sloop, though it is sea
		int lagoon = WorldPointUtil.packWorldPoint(3277, 3135, 0);
		SeaFlags flags = SeaFlags.of(MAP);
		assertTrue(flags.contains(lagoon));
		for (SailingVessel.Kind kind : new SailingVessel.Kind[] {SailingVessel.Kind.RAFT, SailingVessel.Kind.SLOOP})
		{
			SailingVessel vessel = SailingVessel.of(kind, BoatSpeed.ESTIMATED).fullyFitted();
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
		SailingLegs legs = SailingLegs.of(MAP);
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
						assertEquals(vessel + " " + from.name() + " to " + to.name(), 0, leg.areas & ~SailingLegs.mask(vessel.areas()));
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
		SailingLegs legs = SailingLegs.of(MAP);
		SeaFlags flags = SeaFlags.of(MAP);
		SailingMoves moves = SailingMoves.forSpeed(BoatSpeed.tilesPerTick(BoatSpeed.FASTEST)).withSlow();
		List<SailingMooring> moorings = SailingMoorings.all();
		int sailed = 0;
		for (SailingVessel.Kind kind : SailingVessel.Kind.values())
		{
			BoatHull hull = BoatHull.of(SailingVessel.of(kind, BoatSpeed.FASTEST));
			for (SailingVessel vessel : List.of(SailingVessel.of(kind, BoatSpeed.FASTEST), SailingVessel.of(kind, BoatSpeed.FASTEST).fullyFitted()))
			{
				for (int i = 0; i < moorings.size(); i += 2)
				{
					for (int j = 0; j < moorings.size(); j += 3)
					{
						SailingMooring from = moorings.get(i), to = moorings.get(j);
						SailingLegs.Leg leg = from == to ? null : legs.leg(vessel, from, to);
						if (leg == null) continue;
						String name = vessel + " " + from.name() + " to " + to.name();
						SailingLegs.Replay replay = SailingLegs.replay(leg);
						int[] tiles = replay.tiles;
						assertTrue(name, from.inDockingRange(tiles[0]));
						assertTrue(name, to.inDockingRange(tiles[tiles.length - 1]));
						assertEquals(name, leg.ticks, replay.ticks[tiles.length - 1]);
						for (int k = 1; k < tiles.length; k++)
						{
							int x = WorldPointUtil.unpackWorldX(tiles[k - 1]), y = WorldPointUtil.unpackWorldY(tiles[k - 1]);
							int dx = WorldPointUtil.unpackWorldX(tiles[k]) - x, dy = WorldPointUtil.unpackWorldY(tiles[k]) - y;
							int heading = replay.headings[k], turn = Math.abs(heading - replay.headings[k - 1]);
							assertTrue(name + " move " + k, Math.min(turn, 16 - turn) <= replay.ticks[k] - replay.ticks[k - 1]);
							assertEquals(name + " move " + k, heading, moves.headingOf(dx, dy));
							assertTrue(name + " move " + k, hull.canMove(MAP, x, y, 0, heading, dx, dy));
							SeaArea area = flags.area(tiles[k]);
							assertTrue(name + " move " + k, area == null || (leg.areas & 1 << area.ordinal()) != 0);
						}
						sailed++;
					}
				}
			}
			hull.release();
		}
		assertTrue(sailed > 1000);
	}

	@Test
	public void aBoatWithoutThePartTakesTheLegRound()
	{
		// Pandemonium to Dognose Island: a raft with the stormy sails goes through Tempor Tantrum, one without them
		// round it
		SailingLegs legs = SailingLegs.of(MAP);
		SailingMooring pandemonium = mooring("The Pandemonium"), dognose = mooring("Dognose Island");
		SailingVessel raft = SailingVessel.of(SailingVessel.Kind.RAFT, BoatSpeed.FASTEST);
		SailingVessel stormy = raft.withAreas(Set.of(SeaArea.TEMPOR_TANTRUM));
		SailingLegs.Leg through = legs.leg(stormy, pandemonium, dognose), round = legs.leg(raft, pandemonium, dognose);
		assertTrue((through.areas & 1 << SeaArea.TEMPOR_TANTRUM.ordinal()) != 0);
		assertTrue(round.cost > through.cost);
		assertTrue((round.areas & 1 << SeaArea.TEMPOR_TANTRUM.ordinal()) == 0);
	}

	@Test
	public void aLegTransportIsTheBoatsOwnLeg()
	{
		// Sailing between moorings is a transport: boarding, the boat's stored leg and stepping off, with or without
		// its parts
		SailingLegs legs = SailingLegs.of(MAP);
		List<SailingMooring> moorings = SailingMoorings.all();
		int sailed = 0;
		for (SailingVessel.Kind kind : SailingVessel.Kind.values())
		{
			for (SailingVessel vessel : List.of(SailingVessel.of(kind, 192), SailingVessel.of(kind, 384).fullyFitted()))
			{
				Map<Long, Integer> edges = durations(SailingTransports.of(new SailingFleet(List.of(SailingFleet.Boat.everywhere(vessel)), null, Integer.MAX_VALUE), moorings, legs));
				for (int i = 0; i < moorings.size(); i += 7)
				{
					for (int j = 3; j < moorings.size(); j += 11)
					{
						SailingMooring from = moorings.get(i), to = moorings.get(j);
						if (from == to || !from.fits(vessel) || !to.fits(vessel)) continue;
						SailingLegs.Leg leg = legs.leg(vessel, from, to);
						Integer estimate = edges.get(key(from.landTile(), to.landTile()));
						assertEquals(vessel + " " + from.name() + " to " + to.name(), leg == null, estimate == null);
						if (leg == null) continue;
						sailed++;
						assertEquals(vessel + " " + from.name() + " to " + to.name(),
							SailingMooring.BOARD_TICKS + SailingLegs.ticks(leg, vessel) + SailingMooring.DISEMBARK_TICKS, (int) estimate);
					}
				}
			}
		}
		assertTrue(sailed > 50);
	}

	@Test
	public void aLegIsFoundForAnEqualTransportFromAnEarlierRefresh()
	{
		// The search keeps its prepared graph across refreshes, so a route may carry the transport an earlier refresh made
		SailingFleet fleet = new SailingFleet(List.of(SailingFleet.Boat.at(SailingVessel.of(SailingVessel.Kind.RAFT, 256),
			mooring("Port Sarim").dock(), SailingFleet.UNAVAILABLE)), null, 0);
		SailingTransports earlier = SailingTransports.of(fleet, SailingMoorings.all(), SailingLegs.of(MAP));
		SailingTransports now = SailingTransports.of(fleet, SailingMoorings.all(), SailingLegs.of(MAP));
		assertFalse(earlier.all().isEmpty());
		for (Transport transport : earlier.all()) assertNotNull(now.leg(transport));
	}

	@Test
	public void aBoatAShipwrightBringsNeedsItsFee()
	{
		SailingMooring sarim = mooring("Port Sarim"), pandemonium = mooring("The Pandemonium");
		SailingVessel vessel = SailingVessel.of(SailingVessel.Kind.SKIFF, 256);
		// Moored at the Pandemonium, brought to Port Sarim for 500 coins
		SailingFleet fleet = new SailingFleet(List.of(SailingFleet.Boat.at(vessel, pandemonium.dock(), 500)), null, 100);
		boolean fromSarim = false, fromPandemonium = false;
		for (Transport transport : SailingTransports.of(fleet, SailingMoorings.all(), SailingLegs.of(MAP)).all())
		{
			boolean fee = transport.getItemRequirements() != null && !transport.getItemRequirements().getRequirements().isEmpty();
			if (transport.getOrigin() == sarim.landTile())
			{
				fromSarim = true;
				assertTrue(fee);
				assertTrue(transport.getDisplayInfo().startsWith("Recover boat (500 gp)"));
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
				SailingVessel vessel = SailingVessel.of(kind, BoatSpeed.ESTIMATED).fullyFitted();
				if (!mooring.fits(vessel)) continue;
				BoatHull hull = BoatHull.of(vessel);
				for (int tile : flags.castOff(mooring, vessel))
				{
					// Never the berth: a boat state, in docking range, its hull clear facing some heading
					assertTrue(mooring.inDockingRange(tile));
					assertTrue(vessel.canEnter(flags.area(tile)));
					assertTrue(hull.fits(MAP, WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile),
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

	static SailingMooring mooring(String name)
	{
		return SailingMoorings.all().stream().filter(m -> m.name().equals(name)).findFirst().orElseThrow();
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
	private static Map<Long, Integer> durations(SailingTransports transports)
	{
		Map<Long, Integer> found = new HashMap<>();
		for (Transport transport : transports.all())
			found.merge(key(transport.getOrigin(), transport.getDestination()), transport.getDuration(), Math::min);
		return found;
	}

}
