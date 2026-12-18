package shortestpath.pathfinder.sailing;

import java.util.*;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import lombok.Value;
import lombok.experimental.Accessors;
import shortestpath.pathfinder.*;
import shortestpath.pathfinder.astar.*;
import shortestpath.transport.*;

/**
 * What sailing adds to one route query. Between moorings a boat sails its stored legs, which are the account's own
 * transports ({@link SailingTransports}). The rest is planned here, each trip one {@link SeaSearch}, whose way is both
 * what the trip costs and what {@link #fill} draws:
 * <ul>
 * <li>To a target at sea, from each mooring a boat can be boarded at and get there from: offered to the search at the
 * least the trip could take, which the sea's cells bound ({@link SeaCells}), and sailed only once the route search
 * reaches that mooring, within what could still make a quicker route. The search's estimate is told that least.</li>
 * <li>From the boat a route starts aboard: sailing straight to a target at sea, or docking at any mooring. Docking is
 * offered to the search at the least each trip could take, and sailed only if the search gets that far
 * ({@link QueryTransports#offer}), so the search, not distance, picks where to dock.</li>
 * </ul>
 */
public final class SailingQuery
{
	/** The heuristic's accepted layers for a boarding: reached with or without a bank visit. */
	private static final int ANY_BANK_STATE = 3;
	/** The heuristic's targets: tiles, the bank states each accepts, and the cost left from each. */
	@Value
	@Accessors(fluent = true)
	public static class HeuristicTargets
	{
		int[] tiles, layers, seedCosts;
	}

	// The account's boats and moorings; NONE if the query doesn't sail
	private final PreparedSailingCapability sailing;
	// The map's sea and stored legs; null if the query doesn't sail
	private final SeaFlags flags;
	private final SailingLegs stored;
	private final int start;
	private final Set<Integer> landTargets;
	// The targets at sea, and those a transport sails to
	private final int[] atSea;
	private final Set<Integer> seaTargets = new HashSet<>();
	private final QueryTransports transports;
	private long nanos;

	/**
	 * The sailing for a query from {@code start} to {@code targets} with {@code capability}. {@code walkedTo} is true for
	 * the targets a walk can end on or beside; a blocked target it is false for is sailed to when water is near it.
	 */
	public SailingQuery(CollisionMap map, PreparedSailingCapability capability, int start, Set<Integer> targets,
		IntPredicate walkedTo)
	{
		long started = System.nanoTime();
		boolean sails = capability.active() && SeaFlags.of(map).present() && SeaFlags.of(map).legs().present();
		this.sailing = sails ? capability : PreparedSailingCapability.NONE;
		this.flags = sails ? SeaFlags.of(map) : null;
		this.stored = sails ? flags.legs() : null;
		this.start = start;
		this.landTargets = new HashSet<>(targets);
		// Sailed to: targets at sea, and blocked ones no walk can end beside, such as a rock or a wreck offshore. The
		// boat stops with its hull beside them (over); one with no water there either is left a land target
		this.atSea = sails ? targets.stream()
			.filter(target -> flags.contains(target) || map.isBlocked(target) && !walkedTo.test(target))
			.mapToInt(Integer::intValue).toArray() : new int[0];
		this.transports = new QueryTransports(sailing.fleet().aboard() != null);
		if (sails)
		{
			sailing.transports().boardings().forEach(this::toTargets);
			SailingFleet.Aboard aboard = sailing.fleet().aboard();
			if (aboard != null) fromAboard(aboard);
			landTargets.removeAll(seaTargets);
		}
		nanos = System.nanoTime() - started;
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

	/** Whether some target at sea is sailed to: a route can end there. */
	public boolean sailsToTarget()
	{
		return !seaTargets.isEmpty();
	}

	/**
	 * The heuristic's targets: the land goals {@code tiles} with their {@code layers}, each target at sea, and where each
	 * trip to one starts, seeded with the least the trip could take.
	 */
	public HeuristicTargets heuristicTargets(int[] tiles, int[] layers)
	{
		Map<Integer, Integer> atSeas = transports.leastOnto(seaTargets::contains);
		// The boat a route starts aboard is left by its own trips and never walked to
		if (transports.startsAboard()) atSeas.remove(start);
		for (int target : seaTargets) atSeas.put(target, 0);
		int i = tiles.length, total = i + atSeas.size();
		int[] allTiles = Arrays.copyOf(tiles, total), allLayers = Arrays.copyOf(layers, total), seeds = new int[total];
		for (Map.Entry<Integer, Integer> seeded : atSeas.entrySet())
		{
			allTiles[i] = seeded.getKey();
			allLayers[i] = ANY_BANK_STATE;
			seeds[i++] = seeded.getValue();
		}
		return new HeuristicTargets(allTiles, allLayers, seeds);
	}

	/** Time spent planning at sea and drawing routes' stretches at sea, in nanoseconds. */
	public long nanos()
	{
		return nanos;
	}

	/** A route with its stretches at sea drawn, and where each step of the route it was made from went. */
	@lombok.AllArgsConstructor
	public static final class Filled
	{
		public final List<PathStep> path;
		public final int[] indices;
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
			Transport.Sailing sailed = transport == null ? null : transport.getSailing();
			int[] tiles = sailed == null || sailed.getTiles() == null ? null : sailed.getTiles().get();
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
			for (int k = 0; k < tiles.length; k++)
			{
				out.add(PathStep.sailing(tiles[k], banked, k == 0 && !ashore && !fromBoat ? transport : null));
			}
			if (ashore) out.add(step);
			indices[i] = out.size() - 1;
		}
		nanos += System.nanoTime() - started;
		return new Filled(out, indices);
	}

	// Each target at sea from each mooring this boat can be boarded at and get there from, as the sea's cells show,
	// offered at the least its trip could take: so a route never sails to a nearer mooring only to board again there. The
	// search's estimate is hinted at each by that least
	private void toTargets(SailingVessel vessel, Map<SailingMooring, Set<Transport>> boardings)
	{
		for (int target : atSea)
		{
			int[] over = over(vessel, target);
			if (over.length == 0) continue;
			SeaSearch search = new SeaSearch(flags, vessel, over);
			for (SailingMooring mooring : boardings.keySet())
			{
				int[] castOff = flags.castOff(mooring, vessel);
				if (!mooring.fits(vessel)) continue;
				int least = search.leastTicks(castOff);
				if (least == Integer.MAX_VALUE) continue;
				for (Transport way : boardings.get(mooring))
				{
					// Not the search above: an offer lasts as long as the query, and would keep that search's distances,
					// about a megabyte, for every target
					offer(SailingMooring.BOARD_TICKS, least, most -> new SeaSearch(flags, vessel, over).sail(castOff, most),
						path -> boarding(vessel, mooring, target, path, way));
				}
				seaTargets.add(target);
			}
		}
	}

	// Boarding vessel at mooring by way, and sailing path to target at sea
	private Transport boarding(SailingVessel vessel, SailingMooring mooring, int target, SeaSearch.Path path, Transport way)
	{
		return SailingTransports.transport(mooring.landTile(), target, SailingMooring.BOARD_TICKS + path.ticks,
			"the target", vessel, () -> path.tiles, way);
	}

	// Off the boat aboard: docked at any mooring, offered at the least the trip could take, or sailed straight to a target
	private void fromAboard(SailingFleet.Aboard aboard)
	{
		SailingVessel vessel = aboard.vessel();
		int[] boat = {start};
		if (!flags.water(vessel, start))
		{
			fromMoored(vessel, start);
			return;
		}
		SeaSearch back = new SeaSearch(flags, vessel, boat);
		for (SailingMooring mooring : sailing.moorings())
		{
			int[] castOff = flags.castOff(mooring, vessel);
			if (!mooring.fits(vessel)) continue;
			// Priced back to the boat, the same either way, so the cells' distances are worked out once for all
			int least = back.leastTicks(castOff);
			if (least == Integer.MAX_VALUE) continue;
			offer(SailingMooring.DISEMBARK_TICKS, least,
				most -> new SeaSearch(flags, vessel, castOff).sail(boat, most), path -> dock(vessel, mooring, path));
		}
		toTargetsFrom(vessel, start, boat);
	}

	// Docking vessel at mooring from the start, after sailing path there, or straight away with none. It has no label: the
	// player is already aboard, with nothing to do at the start as at a berth or a transport
	private Transport dock(SailingVessel vessel, SailingMooring mooring, SeaSearch.Path path)
	{
		return SailingTransports.transport(start, mooring.landTile(),
			(path == null ? 0 : path.ticks) + SailingMooring.DISEMBARK_TICKS, null, vessel,
			path == null ? null : () -> path.tiles, SailingTransports.MOORED);
	}

	// Aboard a boat still at its mooring, as if just boarded there: docking again, or a stored leg on
	private void fromMoored(SailingVessel vessel, int boat)
	{
		SailingMooring here = null;
		for (SailingMooring mooring : sailing.moorings())
		{
			if (!mooring.inDockingRange(boat) || !mooring.fits(vessel) || !stored.hasLegs(vessel, mooring)) continue;
			if (here == null || Tiles.distance(boat, mooring.berthTile()) < Tiles.distance(boat, here.berthTile())) here = mooring;
		}
		if (here == null) return;
		add(dock(vessel, here, null));
		SailingTransports.legs(vessel, here, sailing.moorings(), stored, boat, 0, SailingTransports.MOORED).forEach(this::add);
		toTargetsFrom(vessel, boat, flags.castOff(here, vessel));
	}

	// Each target at sea, sailed straight from the boat aboard at boat, from any of from
	private void toTargetsFrom(SailingVessel vessel, int boat, int[] from)
	{
		for (int target : atSea)
		{
			SeaSearch.Path path = new SeaSearch(flags, vessel, over(vessel, target)).sail(from, Integer.MAX_VALUE);
			if (path == null) continue;
			// No label, as for docking: the player is already aboard
			add(SailingTransports.transport(boat, target, path.ticks, null, vessel, () -> path.tiles, SailingTransports.MOORED));
			seaTargets.add(target);
		}
	}

	// A transport known now, in each bank layer that has its items, such as a shipwright's fee
	private void add(Transport transport)
	{
		transports.add(layers(transport), transport);
	}

	// A trip offered as add adds, at least ticks at sea plus fixed ticks around it: worked out by sailing (sail, given
	// the most ticks at sea that can matter) and made into a transport (trip)
	private void offer(int fixed, int least, IntFunction<SeaSearch.Path> sail, Function<SeaSearch.Path, Transport> trip)
	{
		IntFunction<Transport> workOut = most ->
		{
			SeaSearch.Path path = sail.apply(most == Integer.MAX_VALUE ? most : most - fixed);
			return path == null ? null : trip.apply(path);
		};
		Transport atLeast = trip.apply(new SeaSearch.Path(new int[0], least));
		transports.offer(layers(atLeast), atLeast, workOut);
	}

	// The bank layers that have transport's items
	private List<BankVisitState> layers(Transport transport)
	{
		List<BankVisitState> layers = new ArrayList<>();
		for (BankVisitState banked : BankVisitState.values())
			if (sailing.usable().test(transport, banked)) layers.add(banked);
		return layers;
	}

	// The water near target the boat can be on with its hull over it
	private int[] over(SailingVessel vessel, int target)
	{
		return Arrays.stream(Tiles.within(target, vessel.kind().reach())).filter(tile -> flags.water(vessel, tile)).toArray();
	}
}
