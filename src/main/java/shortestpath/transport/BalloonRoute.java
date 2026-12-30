package shortestpath.transport;

import shortestpath.WorldPointUtil;
import lombok.Getter;

/**
 * The six hot-air-balloon destination routes — one constant per destination
 * row of {@code hot_air_balloons.tsv} (the {@code Use Basket} departure rows
 * carry no destination and are not routes). The player's log-basket state is
 * declared per route through the {@code balloonLogBasketRoutes} config set:
 * selecting a route means its basket is stocked, which satisfies the
 * {@code UNLOCK_BALLOON_LOG_BASKET} OR-branch on that row and waives the
 * route's log item — unselected routes still demand their specific log.
 */
public enum BalloonRoute
{
	ENTRANA("Entrana", 2808, 3354, "logs"),
	TAVERLEY("Taverley", 2941, 3420, "logs"),
	CRAFTING_GUILD("Crafting Guild", 2923, 3302, "oak logs"),
	VARROCK("Varrock", 3299, 3482, "willow logs"),
	CASTLE_WARS("Castle Wars", 2459, 3110, "yew logs"),
	GRAND_TREE("Grand Tree", 2478, 3456, "magic logs"),
	;

	private final String label;
	/** The destination tile this route lands on, packed as the TSV row's Destination column is. */
	@Getter private final int packedDestination;

	BalloonRoute(String destination, int x, int y, String log)
	{
		this.label = destination + " (" + log + ")";
		this.packedDestination = WorldPointUtil.packWorldPoint(x, y, 0);
	}

	/** The per-route checkbox text, e.g. {@code "Grand Tree (magic logs)"}. */
	@Override
	public String toString()
	{
		return label;
	}
}
