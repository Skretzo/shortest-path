package shortestpath.pathfinder.astar;

import java.util.*;
import java.util.function.IntUnaryOperator;
import shortestpath.PrimitiveIntList;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import lombok.Getter;
import lombok.experimental.Accessors;

/** Immutable primitive-array representation of the A* backend's static routing data. */
public final class RoutingStatic
{
	/** One full {@code y} unit in the packed encoding (bit 15). */
	private static final int Y_UNIT = 1 << 15;

	private final int[] searchTiles;
	private final char[] searchComponents;
	private final byte[] walkingMasks;
	// Zero means absent; other values are distances within the sorted tile array.
	private final char[] northOffsets, southOffsets;
	@Getter @Accessors(fluent = true) private final int routingComponentCount;
	final int[] siteTiles;
	private final int[][] siteComponents;
	final int[][] componentSites;
	/** The banks some route may reach, whatever the account; each is a site. */
	final int[] bankTiles;
	private final BitSet bankNodes = new BitSet();
	/** The separator crossings, as (site, site) pairs one walking step apart. */
	final int[] crossings;
	/** The sites' walking network, its weights doubled; set once, before the data is published. */
	ReverseEdges sparse;

	/** Takes exclusive ownership of the arrays. Tiles are in unsigned order, and components in ascending order. */
	RoutingStatic(int[] searchTiles, char[] searchComponents, byte[] walkingMasks, int routingComponentCount,
		int[] siteTiles, int[][] siteComponents, int[] bankTiles, int[] crossings)
	{
		this.searchTiles = searchTiles;
		this.searchComponents = searchComponents;
		this.walkingMasks = walkingMasks;
		this.routingComponentCount = routingComponentCount;
		this.siteTiles = siteTiles;
		this.siteComponents = siteComponents;
		this.bankTiles = bankTiles;
		this.crossings = crossings;
		northOffsets = new char[searchTiles.length];
		southOffsets = new char[searchTiles.length];
		for (int i = 0, north = 0; i < searchTiles.length; i++)
		{
			int above = searchTiles[i] + Y_UNIT;
			if (WorldPointUtil.unpackWorldY(above) == 0) continue;
			while (north < searchTiles.length && Integer.compareUnsigned(searchTiles[north], above) < 0) north++;
			if (north < searchTiles.length && searchTiles[north] == above)
				northOffsets[i] = southOffsets[north] = (char) (north - i);
		}
		for (int tile : bankTiles)
			if (searchIndex(tile) >= 0) bankNodes.set(searchIndex(tile));
		PrimitiveIntList[] sites = new PrimitiveIntList[routingComponentCount];
		Arrays.setAll(sites, component -> new PrimitiveIntList(10));
		for (int site = 0; site < siteTiles.length; site++)
			for (int component : siteComponents[site]) sites[component].add(site);
		componentSites = Arrays.stream(sites).map(list -> list.column(1, 0)).toArray(int[][]::new);
	}

	public int searchTileCount()
	{
		return searchTiles.length;
	}
	public int siteCount()
	{
		return siteTiles.length;
	}
	/**
	 * Whether the search tile is a bank in the world. This is account-independent: whether an
	 * account may bank there is {@link PreparedRoutingAccount#bankAccessible(int)}.
	 */
	public boolean isBankNode(int node)
	{
		return bankNodes.get(node);
	}
	public int searchTile(int index)
	{
		return searchTiles[index];
	}
	public int walkingMask(int index)
	{
		return Byte.toUnsignedInt(walkingMasks[index]);
	}
	public int northNode(int index)
	{
		return northOffsets[index] == 0 ? -1 : index + northOffsets[index];
	}
	public int southNode(int index)
	{
		return southOffsets[index] == 0 ? -1 : index - southOffsets[index];
	}
	public int routingComponent(int index)
	{
		return searchComponents[index];
	}
	public int siteTile(int index)
	{
		return siteTiles[index];
	}
	public int searchIndex(int packed)
	{
		return IntArrays.binarySearch(searchTiles, packed);
	}
	public int siteIndex(int packed)
	{
		return IntArrays.binarySearch(siteTiles, packed);
	}
	/** The components the site attaches to, ascending; not to be changed. */
	public int[] siteComponents(int site)
	{
		return siteComponents[site];
	}
	/** The sites that attach to the component, ascending; not to be changed. */
	public int[] componentSites(int component)
	{
		return componentSites[component];
	}

	/** The search tile one walking step from {@code node} along mask bit {@code bit}, or a negative value. */
	int walkSuccessor(int node, int bit)
	{
		int row = bit % 4 == 2 ? node : bit > 2 && bit < 6 ? southNode(node) : northNode(node);
		return row < 0 ? -1 : bit % 4 == 0 ? row : bit < 4 ? row + 1 : row - 1;
	}

	/** The components a point attaches to, ascending: its own if it has one, otherwise those of its walking neighbours. */
	public int[] attachments(int packedPoint, CollisionMap collision)
	{
		return attachments(packedPoint, collision, tile ->
		{
			int index = searchIndex(tile);
			return index < 0 ? -1 : searchComponents[index];
		});
	}

	/** @param componentOf a tile's component, or a negative value for none */
	static int[] attachments(int point, CollisionMap collision, IntUnaryOperator componentOf)
	{
		int own = componentOf.applyAsInt(point);
		return own >= 0 ? new int[] {own} : Arrays.stream(collision.ordinaryWalkingNeighbors(point)).map(componentOf)
			.filter(component -> component >= 0).sorted().distinct().toArray();
	}
}
