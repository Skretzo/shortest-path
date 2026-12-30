package shortestpath.pathfinder;

import java.util.List;
import lombok.Value;
import shortestpath.transport.Transport;

/** One way to make a search's trip, with what it takes to show it. */
@Value
public class Route
{
	PathfinderResult result;
	/** As {@link ActiveSearch#getClickPoints()}. */
	List<Integer> clickPoints;
	/** The target at sea it ends aboard at, or {@link shortestpath.WorldPointUtil#UNDEFINED}. */
	int seaTarget;
	/** The teleports and longer transports it takes, in order: what sets it apart from the other routes. */
	List<Transport> journeys;
}
