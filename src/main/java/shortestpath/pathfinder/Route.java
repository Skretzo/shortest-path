package shortestpath.pathfinder;

import java.util.List;
import lombok.Value;
import shortestpath.transport.Transport;

/** One way to make a search's trip, with what it takes to show it. */
@Value
public class Route
{
	PathfinderResult result;
	DrawnRoute drawn;
	/** The teleports and longer transports it takes, in order: what sets it apart from the other routes. */
	List<Transport> journeys;
}
