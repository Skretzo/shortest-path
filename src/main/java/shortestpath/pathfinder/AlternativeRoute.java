package shortestpath.pathfinder;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Getter;
import shortestpath.transport.Transport;

/** A route through a transport the player asked about ("why not this?"), ready to show like the main route. */
@AllArgsConstructor
@Getter
public final class AlternativeRoute
{
	private final PathfinderResult result;
	/** Indices into the route's steps of the tiles the player clicks, as {@link ActiveSearch#getClickPoints()}. */
	private final List<Integer> clickPoints;
	/** How much more it costs than the search's own route; negative when the settings made it lose. */
	private final int extraCost;
	private final long searchNanos;
	/** The transport the player asked about. */
	private final Transport via;

	public List<PathStep> getPathSteps()
	{
		return result.getPathSteps();
	}

	/** The route's cost, in the same terms as {@link PathfinderResult#getPathCost()}. */
	public int getPathCost()
	{
		return result.getPathCost();
	}

	public int getNodesChecked()
	{
		return result.getNodesChecked();
	}
}
