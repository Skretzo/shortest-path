package shortestpath.pathfinder.sailing;

import java.util.*;
import java.util.function.Supplier;
import lombok.Getter;
import lombok.experimental.Accessors;
import shortestpath.pathfinder.*;
import shortestpath.pathfinder.astar.*;
import shortestpath.sailing.BoatSpeed;
import shortestpath.transport.*;

/**
 * What sailing adds to one route query beyond the account's transports between moorings ({@link SailingTransports}):
 * transports to each target at sea from the nearest moorings a boat can leave from, and, for a route that starts
 * aboard, off the boat to the nearest moorings or straight to a target. They are planned on a {@link SeaFlood}, the
 * boat as a point on water it fits. Once a route is found, {@link #fill} draws its stretches at sea: a stored leg as it
 * was sailed, anything else along its flood, straightened ({@link SeaLines}).
 */
public final class SailingQuery
{
	/** The heuristic's accepted layers for a boarding: reached with or without a bank visit. */
	private static final int ANY_BANK_STATE = 3;
	// A flood from a place at sea stops this much further than its nearest moorings
	private static final int NEAREST_MOORINGS = 4;
	private static final double MARGIN = 1.25;
	private static final double MARGIN_TO_BOAT = 1.3;

	/** The heuristic's targets: tiles, the bank states each accepts, and the cost left from each. */
	@Getter
	@Accessors(fluent = true)
	public static final class HeuristicTargets
	{
		private final int[] tiles, layers, seedCosts;

		HeuristicTargets(int[] tiles, int[] layers, int[] seedCosts)
		{
			this.tiles = tiles;
			this.layers = layers;
			this.seedCosts = seedCosts;
		}
	}

	private final int start;
	private final Set<Integer> landTargets;
	private final Set<Integer> seaTargets = new HashSet<>();
	private final QueryTransports transports;
	// The least cost of boarding at each land tile and sailing on to a target at sea, for the heuristic
	private final Map<Integer, Integer> boardingBounds = new LinkedHashMap<>();
	private final SailingTransports legs;
	// How to draw each of this query's transports, on first ask
	private final Map<Transport, Supplier<int[]>> drawings = new IdentityHashMap<>();
	private long nanos;

	private SailingQuery(int start, Set<Integer> targets, boolean startsAboard, SailingTransports legs)
	{
		this.start = start;
		this.landTargets = new HashSet<>(targets);
		this.transports = new QueryTransports(startsAboard);
		this.legs = legs;
	}

	/** The sailing for a query from {@code start} to {@code targets} with {@code capability}. */
	public static SailingQuery prepare(CollisionMap map, PreparedSailingCapability capability, int start, Set<Integer> targets)
	{
		long started = System.nanoTime();
		if (!capability.active()) return new SailingQuery(start, targets, false, SailingTransports.NONE);
		SeaFlags flags = SeaFlags.of(map);
		SailingLegs stored = SailingLegs.of(map);
		SailingFleet fleet = capability.fleet();
		boolean sails = flags.present() && stored.present();
		SailingFleet.Aboard aboard = sails ? fleet.aboard() : null;
		SailingQuery query = new SailingQuery(start, targets, aboard != null, sails ? capability.legs() : SailingTransports.NONE);
		if (!sails) return query;
		int[] seaTargets = targets.stream().filter(flags::contains).mapToInt(Integer::intValue).toArray();
		Planner planner = query.new Planner(map, flags, stored, fleet, capability.moorings(), seaTargets);
		for (Map.Entry<SailingVessel, Map<SailingMooring, Integer>> boat
			: SailingTransports.boardings(fleet, capability.moorings(), stored).entrySet())
			planner.toTargets(boat.getKey(), boat.getValue());
		if (aboard != null) planner.fromAboard(aboard);
		query.landTargets.removeAll(query.seaTargets);
		query.nanos = System.nanoTime() - started;
		return query;
	}

	/** This query's own transports, for the search. */
	public QueryTransports transports()
	{
		return transports;
	}

	/** The targets walked to: all of them but those reached aboard. */
	public Set<Integer> landTargets()
	{
		return landTargets;
	}

	/** Whether {@code tile} is a target at sea some route sails to. */
	public boolean isSeaTarget(int tile)
	{
		return seaTargets.contains(tile);
	}

	/** Whether the query adds anything to the search. */
	public boolean sails()
	{
		return !seaTargets.isEmpty() || transports.startsAboard();
	}

	/**
	 * The heuristic's targets: the land goals {@code tiles} with their {@code layers}, each target at sea, and each
	 * mooring a target at sea is boarded at, seeded with a bound on boarding and sailing from it.
	 */
	public HeuristicTargets heuristicTargets(int[] tiles, int[] layers)
	{
		int total = tiles.length + seaTargets.size() + boardingBounds.size();
		int[] allTiles = Arrays.copyOf(tiles, total), allLayers = Arrays.copyOf(layers, total), seeds = new int[total];
		int i = tiles.length;
		for (int target : seaTargets)
		{
			allTiles[i] = target;
			allLayers[i++] = ANY_BANK_STATE;
		}
		for (Map.Entry<Integer, Integer> boarding : boardingBounds.entrySet())
		{
			allTiles[i] = boarding.getKey();
			allLayers[i] = ANY_BANK_STATE;
			seeds[i++] = boarding.getValue();
		}
		return new HeuristicTargets(allTiles, allLayers, seeds);
	}

	/** Time spent planning at sea and drawing, in nanoseconds. */
	public long nanos()
	{
		return nanos;
	}

	/** A route with its stretches at sea drawn, and where each step of the route it was made from went. */
	public static final class Filled
	{
		public final List<PathStep> path;
		public final int[] indices;

		Filled(List<PathStep> path, int[] indices)
		{
			this.path = path;
			this.indices = indices;
		}
	}

	/**
	 * {@code path} with each stretch at sea drawn as the boat's tile after every move, before the step that docks. A
	 * route that ends at sea ends on the last of them, with the boarding shown at the first.
	 */
	public Filled fill(List<PathStep> path)
	{
		long started = System.nanoTime();
		List<PathStep> out = new ArrayList<>(path.size() + 64);
		int[] indices = new int[path.size()];
		for (int i = 0; i < path.size(); i++)
		{
			PathStep step = path.get(i);
			Transport transport = step.getTransport();
			int[] tiles = transport == null || !transport.getType().isSailing() ? null : draw(transport);
			if (tiles == null)
			{
				indices[i] = out.size();
				out.add(step);
				continue;
			}
			BankVisitState banked = path.get(i - 1).getBankVisitState();
			boolean fromBoat = transport.getOrigin() == start && transports.startsAboard();
			// Leaving the boat the route started aboard: the start is the boat at sea
			if (fromBoat) out.set(out.size() - 1, PathStep.sailing(start, banked));
			boolean ashore = !seaTargets.contains(step.getPackedPosition());
			tiles = fromBerth(tiles, fromBoat ? null : SailingMoorings.atLand(transport.getOrigin()),
				ashore ? SailingMoorings.atLand(step.getPackedPosition()) : null);
			for (int k = 0; k < tiles.length; k++)
			{
				Transport shown = k == 0 && !ashore && !fromBoat ? transport : null;
				out.add(PathStep.sailing(tiles[k], banked, shown));
			}
			if (ashore)
			{
				indices[i] = out.size();
				out.add(step);
			}
			else
			{
				indices[i] = out.size() - 1;
			}
		}
		nanos += System.nanoTime() - started;
		return new Filled(out, indices);
	}

	/**
	 * {@code tiles}, from where the boat is moored at {@code from} and to where it moors at {@code to} (either null for
	 * none): a stretch is drawn from the dock, not from where the boat first reaches open water.
	 */
	private static int[] fromBerth(int[] tiles, SailingMooring from, SailingMooring to)
	{
		List<Integer> out = new ArrayList<>(tiles.length + 2);
		if (from != null && tiles[0] != from.berthTile()) out.add(from.berthTile());
		for (int tile : tiles) out.add(tile);
		if (to != null && tiles[tiles.length - 1] != to.berthTile()) out.add(to.berthTile());
		return out.stream().mapToInt(Integer::intValue).toArray();
	}

	private int[] draw(Transport transport)
	{
		SailingLegs.Leg leg = legs.leg(transport);
		if (leg != null) return SailingLegs.tiles(leg);
		Supplier<int[]> drawing = drawings.get(transport);
		return drawing == null ? null : drawing.get();
	}

	/** Plans one query's transports at sea. */
	private final class Planner
	{
		private final CollisionMap map;
		private final SeaFlags flags;
		private final SailingLegs stored;
		private final SailingFleet fleet;
		private final Collection<SailingMooring> moorings;
		private final int[] targets;

		Planner(CollisionMap map, SeaFlags flags, SailingLegs stored, SailingFleet fleet, Collection<SailingMooring> moorings,
			int[] targets)
		{
			this.map = map;
			this.flags = flags;
			this.stored = stored;
			this.fleet = fleet;
			this.moorings = moorings;
			this.targets = targets;
		}

		// Each target at sea from the nearest moorings this boat can be boarded at
		void toTargets(SailingVessel vessel, Map<SailingMooring, Integer> boardings)
		{
			if (targets.length == 0) return;
			SailingVessel fast = fastest(vessel);
			Map<Integer, Integer> departures = new HashMap<>();
			Map<Integer, SailingMooring> byId = new HashMap<>();
			// A boat casts off anywhere in its mooring's docking range
			for (SailingMooring mooring : boardings.keySet())
			{
				for (int tile : flags.castOff(mooring, fast)) departures.putIfAbsent(tile, mooring.id());
				byId.put(mooring.id(), mooring);
			}
			for (int target : targets)
			{
				int[] over = over(fast, target);
				if (over.length == 0) continue;
				SeaFlood flood = SeaFlood.from(map, flags, fast, over, departures, NEAREST_MOORINGS, MARGIN);
				for (int id : flood.reached)
				{
					SailingMooring mooring = byId.get(id);
					int launch = nearest(flood, flags.castOff(mooring, fast));
					int ticks = scaled(SeaFlood.ticks(flood.at(launch)), fast, vessel);
					Transport transport = SailingTransports.withRecovery(new Transport.TransportBuilder()
						.origin(mooring.landTile()).destination(target).type(TransportType.SAILING)
						.duration(SailingMooring.BOARD_TICKS + ticks)
						.displayInfo("Board " + SailingTransports.name(vessel) + " at " + mooring.name()).build(),
						boardings.get(mooring));
					add(transport, boardings.get(mooring));
					seaTargets.add(target);
					boardingBounds.merge(mooring.landTile(), transport.getDuration(), Math::min);
					drawings.put(transport, () -> SeaLines.straighten(flags, fast, flood.descend(launch)));
				}
			}
		}

		// Off the boat aboard: docked at the nearest moorings, or sailed straight to a target
		void fromAboard(SailingFleet.Aboard aboard)
		{
			SailingVessel vessel = aboard.vessel(), fast = fastest(vessel);
			int boat = start;
			if (!flags.water(fast, boat))
			{
				fromMoored(vessel, boat);
				return;
			}
			Map<Integer, Integer> stops = new HashMap<>();
			Map<Integer, SailingMooring> byId = new HashMap<>();
			for (SailingMooring mooring : moorings)
			{
				if (!mooring.fits(vessel)) continue;
				byId.put(mooring.id(), mooring);
				for (int tile : mooring.dockingTiles()) stops.putIfAbsent(tile, mooring.id());
			}
			SeaFlood flood = SeaFlood.from(map, flags, fast, new int[] {boat}, stops, NEAREST_MOORINGS, MARGIN);
			for (int id : flood.reached)
			{
				SailingMooring mooring = byId.get(id);
				int dockAt = nearest(flood, mooring.dockingTiles());
				if (dockAt < 0) continue;
				int ticks = scaled(SeaFlood.ticks(flood.at(dockAt)), fast, vessel);
				Transport transport = new Transport.TransportBuilder().origin(boat).destination(mooring.landTile())
					.type(TransportType.SAILING).duration(ticks + SailingMooring.DISEMBARK_TICKS)
					.displayInfo("Dock at " + mooring.name()).build();
				add(transport, 0);
				drawings.put(transport, () -> reversed(SeaLines.straighten(flags, fast, flood.descend(dockAt))));
			}
			for (int target : targets)
			{
				int[] over = over(fast, target);
				if (over.length == 0) continue;
				SeaFlood toTarget = SeaFlood.toward(map, flags, fast, over, boat, Map.of(boat, -1), 1, MARGIN_TO_BOAT, () -> false);
				if (toTarget.at(boat) == SeaFlood.UNREACHED) continue;
				Transport transport = new Transport.TransportBuilder().origin(boat).destination(target)
					.type(TransportType.SAILING).duration(scaled(SeaFlood.ticks(toTarget.at(boat)), fast, vessel)).build();
				add(transport, 0);
				seaTargets.add(target);
				drawings.put(transport, () -> SeaLines.straighten(flags, fast, toTarget.descend(boat)));
			}
		}

		// Aboard a boat still at its mooring, as if just boarded there: docking again, or a stored leg on
		private void fromMoored(SailingVessel vessel, int boat)
		{
			SailingMooring here = null;
			for (SailingMooring mooring : moorings)
			{
				if (!mooring.inDockingRange(boat) || !mooring.fits(vessel) || stored.launch(vessel, mooring) < 0) continue;
				if (here == null || Tiles.distance(boat, mooring.berthTile()) < Tiles.distance(boat, here.berthTile())) here = mooring;
			}
			if (here == null) return;
			SailingMooring from = here;
			add(new Transport.TransportBuilder().origin(boat).destination(here.landTile()).type(TransportType.SAILING)
				.duration(SailingMooring.DISEMBARK_TICKS).displayInfo("Dock at " + here.name()).build(), 0);
			for (SailingMooring to : moorings)
			{
				if (to == here || !to.fits(vessel)) continue;
				SailingLegs.Leg leg = stored.leg(vessel, here, to);
				if (leg == null) continue;
				Transport transport = new Transport.TransportBuilder().origin(boat).destination(to.landTile())
					.type(TransportType.SAILING).duration(SailingLegs.ticks(leg, vessel) + SailingMooring.DISEMBARK_TICKS)
					.displayInfo("Sail to " + to.name()).build();
				add(transport, 0);
				drawings.put(transport, () -> SailingLegs.tiles(leg));
			}
			SailingVessel fast = fastest(vessel);
			int[] castOff = flags.castOff(from, fast);
			if (castOff.length == 0) return;
			Map<Integer, Integer> stops = new HashMap<>();
			for (int tile : castOff) stops.putIfAbsent(tile, -1);
			for (int target : targets)
			{
				int[] over = over(fast, target);
				if (over.length == 0) continue;
				SeaFlood flood = SeaFlood.toward(map, flags, fast, over, here.berthTile(), stops, 1, MARGIN_TO_BOAT, () -> false);
				int launch = nearest(flood, castOff);
				if (launch < 0) continue;
				Transport transport = new Transport.TransportBuilder().origin(boat).destination(target)
					.type(TransportType.SAILING).duration(scaled(SeaFlood.ticks(flood.at(launch)), fast, vessel)).build();
				add(transport, 0);
				seaTargets.add(target);
				drawings.put(transport, () -> SeaLines.straighten(flags, fast, flood.descend(launch)));
			}
		}

		// A transport needing coins only in the layer that has them: carried, or after a bank visit
		private void add(Transport transport, int coins)
		{
			if (coins <= fleet.carriedCoins()) transports.add(BankVisitState.CARRIED, transport);
			transports.add(BankVisitState.BANKED, transport);
		}

		// The water near target the boat can be on with its hull over it
		private int[] over(SailingVessel vessel, int target)
		{
			return Arrays.stream(Tiles.within(target, vessel.kind().reach())).filter(tile -> flags.water(vessel, tile)).toArray();
		}
	}

	// The boat's kind and parts at the fastest speed, which the floods and stored legs are for
	private static SailingVessel fastest(SailingVessel vessel)
	{
		return SailingVessel.of(vessel.kind(), BoatSpeed.FASTEST).withAreas(vessel.areas());
	}

	// Ticks at the fastest speed, for a boat at its own speed
	private static int scaled(int ticks, SailingVessel fast, SailingVessel vessel)
	{
		return (int) Math.ceil(ticks * fast.moves().topSpeed() / vessel.moves().topSpeed());
	}

	private static int nearest(SeaFlood flood, int[] tiles)
	{
		int best = -1;
		for (int tile : tiles) if (flood.at(tile) != SeaFlood.UNREACHED && (best < 0 || flood.at(tile) < flood.at(best))) best = tile;
		return best;
	}

	private static int[] reversed(int[] tiles)
	{
		if (tiles == null) return null;
		int[] out = new int[tiles.length];
		for (int i = 0; i < tiles.length; i++) out[i] = tiles[tiles.length - 1 - i];
		return out;
	}
}
