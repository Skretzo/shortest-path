package shortestpath.pathfinder.astar;

import java.io.*;
import java.util.*;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.transport.Transport;

/**
 * Builds the A* backend's {@link RoutingStatic} from a {@link ComponentLayer} (the routing
 * components of every walkable tile, derived offline from the collision map and the separator
 * cuts), the {@link CollisionMap}, the raw (account-independent) transports and global teleports,
 * and the bank list.
 *
 * <ol>
 *   <li>Natural components: the layer's routing components joined through its crossings.</li>
 *   <li>Structural reachability: natural components reachable from Lumbridge through any
 *       transport or global teleport of any type, seasonal included, regardless of requirements.</li>
 *   <li>Search tiles: every tile of a reachable natural component, with its walking mask, routing
 *       component and north/south neighbour indexes.</li>
 *   <li>Sites (transport endpoints, crossing endpoints and reachable banks), their component
 *       attachments in both directions, and separator crossings.</li>
 *   <li>The sparse walking network over the sites ({@link SparseWalkingNetworkBuilder}).</li>
 * </ol>
 *
 * <p>Routing components are numbered by rank among the candidates: the components attached to a
 * transport endpoint, the seed tile or a crossing endpoint, which is how the numbers of a
 * derivation that only ever saw that land come out. Endpoints of cuts that were dropped when the
 * layer was generated (no longer walking edges, or no longer separating) are not candidates, so on
 * unreachable land the component count and the ids numbered after them can differ from a derivation
 * that treated every cut endpoint as an attachment; routes never do.
 */
public final class RoutingStaticLoader
{
	/** Structural-reachability seed tile (Lumbridge). */
	static final int SEED_TILE = WorldPointUtil.packWorldPoint(3221, 3218, 0);
	/**
	 * Upper bound on the search tiles of one layer. The world has well under ten million walkable
	 * tiles; the bound only keeps a damaged layer from sizing arrays that cannot be allocated.
	 */
	private static final long MAX_SEARCH_TILES = Integer.MAX_VALUE / 16;

	private RoutingStaticLoader()
	{
	}

	/** Opens the packaged layer, {@code routing-components.bin}; {@code null} when it is missing. */
	public static InputStream bundledLayer()
	{
		return ComponentLayer.class.getResourceAsStream(ComponentLayer.RESOURCE);
	}

	/**
	 * Builds the derived {@link RoutingStatic} from the component layer in {@code stream}, which is not closed; a {@code null}
	 * stream is a missing resource.
	 *
	 * @param collision     authoritative walking-neighbour source.
	 * @param rawTransports the plugin's raw, unfiltered, account-independent transports, keyed by
	 *                      packed origin tile or {@link WorldPointUtil#UNDEFINED} for origin-less
	 *                      (global) transports/teleports. Must include every transport type,
	 *                      seasonal included.
	 * @param joinedTiles   tiles a route may get between by something other than walking and transports, as the
	 *                      moorings are joined by the sea. Each is a site, and each joins every other, as every known
	 *                      transport does, whatever an account can take.
	 * @param bankTiles     the whole bank destination set, with no account filtering.
	 * @throws IOException when the layer is missing, malformed, or does not fit the collision map.
	 */
	public static RoutingStatic build(CollisionMap collision, Map<Integer, Set<Transport>> rawTransports,
		Set<Integer> joinedTiles, Set<Integer> bankTiles, InputStream layer) throws IOException
	{
		return build(collision, rawTransports, joinedTiles, bankTiles, ComponentLayer.read(layer), SEED_TILE);
	}

	/** As above, from a given layer and structural reachability seed tile. */
	static RoutingStatic build(CollisionMap collision, Map<Integer, Set<Transport>> rawTransports,
		Set<Integer> joinedTiles, Set<Integer> bankTiles, ComponentLayer layer, int seedTile) throws IOException
	{
		// The one check that ties the layer to the exact collision data it was generated from. The
		// per-crossing and per-tile checks below only catch some of the ways a layer goes stale.
		long expected = collision.fingerprint();
		if (layer.fingerprint != expected)
			throw new IOException("routing component layer is stale: it was generated for collision data "
				+ String.format("%016x", layer.fingerprint) + " but the loaded collision map is "
				+ String.format("%016x", expected));
		for (int i = 0; i < layer.crossings.length; i += 2)
		{
			int from = layer.crossings[i];
			int to = layer.crossings[i + 1];
			if (layer.component(from) == 0 || layer.component(to) == 0)
				throw new IOException("routing component layer is stale: crossing tile "
					+ (layer.component(from) == 0 ? from : to) + " is not covered");
			int[] neighbors = collision.ordinaryWalkingNeighbors(from);
			if (!IntArrays.contains(neighbors, to))
				throw new IOException("routing component layer is stale: crossing " + from + " -> " + to
					+ " is not a walking edge");
		}
		int[] natural = naturalComponents(layer);
		boolean[] candidate = new boolean[natural.length];
		boolean[] reachable = structuralReachability(collision, layer, natural, candidate, rawTransports, joinedTiles,
			seedTile);
		for (int tile : layer.crossings) candidate[natural[layer.component(tile)]] = true;

		// Routing components are ranked among the candidates; ranking by reachability would renumber tiles.
		int[] renumbered = new int[natural.length];
		int routingComponentCount = 1;
		for (int id = 1; id < natural.length; id++)
			if (candidate[natural[id]]) renumbered[id] = routingComponentCount++;

		// The reader validates each run alone, so the total is bounded here, before anything is sized from it.
		long total = 0;
		for (int run = 0; run < layer.starts.length; run++)
			if (reachable[natural[layer.ids[run]]]) total += layer.lengths[run];
		if (total > MAX_SEARCH_TILES || routingComponentCount > Character.MAX_VALUE)
			throw new IOException("routing component layer is stale: " + total + " search tiles in "
				+ routingComponentCount + " components");
		int count = (int) total;
		int[] tiles = new int[count];
		byte[] masks = new byte[count];
		char[] components = new char[count];
		int next = 0;
		for (int run = 0; run < layer.starts.length; run++)
		{
			for (int offset = 0; reachable[natural[layer.ids[run]]] && offset < layer.lengths[run]; offset++)
			{
				tiles[next] = layer.starts[run] + offset;
				masks[next] = collision.ordinaryWalkingMask(tiles[next]);
				if (masks[next] == 0)
					throw new IOException("routing component layer is stale: tile " + tiles[next] + " is not walkable");
				components[next++] = (char) renumbered[layer.ids[run]];
			}
		}

		// An east step goes to the next tile in the array, so it is only a step if that is the tile to the east:
		// the map can leave an edge open into a region it has no data for.
		for (int i = 0; i < count; i++)
			if (i + 1 == count || tiles[i + 1] != tiles[i] + 1) masks[i] &= ~(1 << 2);

		IntFunction<int[]> attachments = point -> RoutingStatic.attachments(point, collision, tile ->
		{
			int index = IntArrays.binarySearch(tiles, tile);
			return index < 0 ? -1 : components[index];
		});
		int[] banks = IntArrays.sortedUnsigned(bankTiles.stream().mapToInt(Integer::intValue)
			.filter(bank -> attachments.apply(bank).length > 0).toArray());
		int[] sites = IntArrays.sortedUnsigned(IntStream.concat(endpoints(rawTransports, joinedTiles),
			IntStream.concat(Arrays.stream(layer.crossings), Arrays.stream(banks))).toArray());
		RoutingStatic result = new RoutingStatic(tiles, components, masks, routingComponentCount, sites,
			Arrays.stream(sites).mapToObj(attachments).toArray(int[][]::new), banks,
			Arrays.stream(layer.crossings).map(tile -> IntArrays.binarySearch(sites, tile)).toArray());
		result.sparse = SparseWalkingNetworkBuilder.build(sites, result.componentSites,
			ExactWalks.build(result, ExactWalks.MAX_SITES));
		return result;
	}

	/** Every transport's origin, if it has one, and destination, and the joined tiles; some more than once. */
	private static IntStream endpoints(Map<Integer, Set<Transport>> rawTransports, Set<Integer> joinedTiles)
	{
		return IntStream.concat(joinedTiles.stream().mapToInt(Integer::intValue), rawTransports.values().stream()
			.flatMap(Set::stream).flatMapToInt(transport -> IntStream.of(transport.getOrigin(), transport.getDestination()))
			.filter(tile -> tile != WorldPointUtil.UNDEFINED));
	}

	/**
	 * The natural component (the root routing component id) of every routing component id: the
	 * components the layer's crossings join. Index 0 is unused.
	 */
	static int[] naturalComponents(ComponentLayer layer)
	{
		int componentCount = 1;
		for (int id : layer.ids) componentCount = Math.max(componentCount, id + 1);
		int[] parent = new int[componentCount];
		for (int i = 0; i < componentCount; i++) parent[i] = i;
		for (int i = 0; i < layer.crossings.length; i += 2)
			parent[root(parent, layer.component(layer.crossings[i]))] = root(parent, layer.component(layer.crossings[i + 1]));
		for (int i = 0; i < componentCount; i++) parent[i] = root(parent, i);
		return parent;
	}

	private static int root(int[] parent, int id)
	{
		while (parent[id] != id)
		{
			parent[id] = parent[parent[id]];
			id = parent[id];
		}
		return id;
	}

	// ---- Structural reachability: closure over NATURAL components ----
	// Reachability must use natural, not routing, components: a cut never makes a tile unreachable.
	// The closure is an account-independent overapproximation of the geography routes can use, so it
	// deliberately follows every known transport, seasonal ones included, whatever its requirements.
	// It only prunes components nothing can reach, such as the sea. Whether an account can take a
	// transport is decided later, by PreparedRoutingAccount and the forward search.

	/**
	 * Which natural components are structurally reachable. Every component a transport endpoint or
	 * the seed attaches to is also marked in {@code candidate}, as is every component a joined tile attaches to.
	 */
	static boolean[] structuralReachability(CollisionMap collision, ComponentLayer layer, int[] natural,
		boolean[] candidate, Map<Integer, Set<Transport>> rawTransports, Set<Integer> joinedTiles, int seedTile)
	{
		// A tile leads to the components it attaches to, a component to the endpoints attached to it, blocked ones too
		Map<Integer, int[]> attachments = new HashMap<>();
		Map<Integer, List<Integer>> attached = new HashMap<>();
		IntStream.concat(endpoints(rawTransports, joinedTiles), IntStream.of(seedTile)).distinct().forEach(tile ->
		{
			attachments.put(tile, RoutingStatic.attachments(tile, collision, neighbour ->
			{
				int id = layer.component(neighbour);
				return id == 0 ? -1 : natural[id];
			}));
			for (int component : attachments.get(tile))
			{
				candidate[component] = true;
				attached.computeIfAbsent(component, key -> new ArrayList<>()).add(tile);
			}
		});
		if (attachments.get(seedTile).length == 0)
			throw new IllegalStateException("the structural reachability seed attaches to nothing");

		boolean[] reachable = new boolean[natural.length];
		Set<Integer> seen = new HashSet<>();
		ArrayDeque<Integer> queue = new ArrayDeque<>(List.of(seedTile));
		for (Transport global : rawTransports.getOrDefault(WorldPointUtil.UNDEFINED, Set.of()))
			queue.add(global.getDestination());
		while (!queue.isEmpty())
		{
			int tile = queue.poll();
			if (!seen.add(tile)) continue;
			for (Transport transport : rawTransports.getOrDefault(tile, Set.of())) queue.add(transport.getDestination());
			if (joinedTiles.contains(tile)) queue.addAll(joinedTiles);
			for (int component : attachments.get(tile))
			{
				if (!reachable[component]) queue.addAll(attached.get(component));
				reachable[component] = true;
			}
		}
		return reachable;
	}
}
