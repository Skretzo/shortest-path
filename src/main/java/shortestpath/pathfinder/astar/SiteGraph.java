package shortestpath.pathfinder.astar;

import shortestpath.PrimitiveIntList;
import shortestpath.pathfinder.BankVisitState;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Immutable two-layer account-specific site graph with reverse CSR edges. The node after the sites is the banked
 * global hub: a bank visit leads there as well as to the bank, and it casts every global teleport.
 */
public final class SiteGraph
{
	@Getter @Accessors(fluent = true) private final RoutingStatic routingStatic;
	@Getter @Accessors(fluent = true) private final PreparedRoutingAccount preparedAccount;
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
			PreparedRoutingAccount.View view = account.localView(banked);
			for (int i = 0; i < view.destinations.length; i++)
				add(edges, stateId(stat.siteIndex(view.origins[i]), banked),
					stateId(stat.siteIndex(view.destinations[i]), banked), view.costs[i]);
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
			PreparedRoutingAccount.View view = account.globalView(BankVisitState.BANKED);
			for (int i = 0; i < view.destinations.length; i++)
				add(edges, hub, stateId(stat.siteIndex(view.destinations[i]), BankVisitState.BANKED), view.costs[i]);
		}
		reverse = new ReverseEdges(edges, nodeCount() * 2);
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
