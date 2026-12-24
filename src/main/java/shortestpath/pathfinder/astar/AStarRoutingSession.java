package shortestpath.pathfinder.astar;

import java.util.*;
import lombok.*;
import lombok.experimental.Accessors;
import shortestpath.pathfinder.CollisionMap;

/**
 * Keeps A* routing preparation alive between queries, following the model's lifetimes:
 *
 * <pre>
 * static   RoutingStatic                 owned by the caller
 * account  SiteGraph                     reused while the routing fingerprint is unchanged
 * target   PreparedTarget                reused for the same target set while its SiteGraph and
 *                                        collision map are
 * search   AStarForwardSearch            per query
 * </pre>
 *
 * <p>The account key is the {@link PreparedRoutingAccount#fingerprint() routing fingerprint}
 * rather than object identity, because the plugin recompiles the account before every query even
 * when nothing routing-relevant changed. Changing the graph drops every prepared target.
 *
 * <p>Prepared targets keep the collision map they were built with and the forward search reads
 * it, so they are only reused with that same collision map instance.
 */
public final class AStarRoutingSession
{
	private static final int TARGET_CAPACITY = 16;

	private final Map<TargetOverlay.Key, PreparedTarget> targets = new LinkedHashMap<>(32, 0.75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<TargetOverlay.Key, PreparedTarget> eldest)
		{
			return size() > TARGET_CAPACITY;
		}
	};
	private SiteGraph graph;
	private CollisionMap targetCollision;

	/** The account-lifetime graph for {@code account}, rebuilt only when its fingerprint changes. */
	public synchronized Lookup<SiteGraph> graph(RoutingStatic stat, PreparedRoutingAccount account)
	{
		if (graph != null && graph.routingStatic() == stat
			&& graph.preparedAccount().fingerprint() == account.fingerprint())
		{
			return new Lookup<>(graph, true);
		}
		graph = new SiteGraph(stat, account);
		targets.clear();
		return new Lookup<>(graph, false);
	}

	/**
	 * The prepared target for the set {@code packedTargets} (order and duplicates do not matter), reused while
	 * {@code graph} is the session's graph. Target identity includes the terminal layers and what reaching each target
	 * already costs ({@code seedCosts}, 0 for a destination).
	 */
	public synchronized Lookup<PreparedTarget> target(SiteGraph graph, CollisionMap collision, int[] packedTargets,
		int[] terminalLayers, int[] seedCosts)
	{
		TargetOverlay.Key key = new TargetOverlay.Key(packedTargets, terminalLayers, seedCosts);
		if (graph != this.graph) return new Lookup<>(new PreparedTarget(graph, collision, key), false);
		if (collision != targetCollision)
		{
			targets.clear();
			targetCollision = collision;
		}
		PreparedTarget cached = targets.get(key);
		if (cached != null) return new Lookup<>(cached, true);
		PreparedTarget prepared = new PreparedTarget(graph, collision, key);
		targets.put(key, prepared);
		return new Lookup<>(prepared, false);
	}

	/** A cached stage together with whether it was reused rather than built by this call. */
	@Getter
	@Accessors(fluent = true)
	@AllArgsConstructor(access = AccessLevel.PACKAGE)
	public static final class Lookup<T>
	{
		private final T value;
		private final boolean reused;
	}
}
