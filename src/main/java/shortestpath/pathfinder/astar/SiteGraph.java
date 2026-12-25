package shortestpath.pathfinder.astar;

import shortestpath.PrimitiveIntList;
import shortestpath.pathfinder.BankVisitState;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Immutable two-layer account-specific site graph with reverse CSR edges. The node after the sites is the banked
 * global hub: a bank visit leads there as well as to the bank, and it casts every global teleport.
 */
@Accessors(fluent = true)
public final class SiteGraph
{
	@Getter private final RoutingStatic routingStatic;
	@Getter private final PreparedRoutingAccount preparedAccount;
	/** By state. */
	final ReverseEdges reverse;

	public SiteGraph(RoutingStatic stat, PreparedRoutingAccount account)
	{
		routingStatic = stat;
		preparedAccount = account;
		int hub = stateId(stat.siteCount(), BankVisitState.BANKED);
		PrimitiveIntList edges = new PrimitiveIntList(256);
		for (BankVisitState banked : BankVisitState.values())
		{
			for (PreparedRoutingAccount.Row row : account.localView(banked).rows)
				add(edges, state(row.origin, banked), state(row.destination, banked), row.cost);
			for (int i = 0; i < stat.crossings.length; i++)
				add(edges, stateId(stat.crossings[i], banked), stateId(stat.crossings[i ^ 1], banked), 1);
		}
		if (account.bankPathEnabled())
		{
			for (int bank : stat.bankTiles)
			{
				if (!account.bankAccessible(bank)) continue;
				int state = stateId(stat.siteIndex(bank), BankVisitState.CARRIED);
				add(edges, state, state + 1, account.bankVisitCost(bank));
				add(edges, state, hub, account.bankVisitCost(bank));
			}
		}
		for (BankVisitState banked : BankVisitState.values())
		{
			for (PreparedRoutingAccount.Row row : account.globalView(TeleportCapability.ALL, banked).rows)
			{
				// The carried ones are no edges, but the search takes each to land on a site too
				int to = state(row.destination, banked);
				if (account.bankPathEnabled() && banked == BankVisitState.BANKED) add(edges, hub, to, row.cost);
			}
		}
		reverse = new ReverseEdges(edges, nodeCount() * 2);
	}

	/** The state of the site at a transport's end. */
	private int state(int tile, BankVisitState banked)
	{
		int site = routingStatic.siteIndex(tile);
		if (site < 0) throw new IllegalArgumentException("transport endpoint is not a static site: " + tile);
		return stateId(site, banked);
	}

	private static void add(PrimitiveIntList edges, int from, int to, int cost)
	{
		if (cost != CostArithmetic.INF) ReverseEdges.add(edges, from, to, cost);
	}

	public int nodeCount()
	{
		return routingStatic.siteCount() + 1;
	}

	public static int stateId(int node, BankVisitState banked)
	{
		if (node < 0)
			throw new IllegalArgumentException("negative site node");
		return node * 2 + (banked == BankVisitState.BANKED ? 1 : 0);
	}
}
