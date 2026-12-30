package shortestpath.pathfinder;

import java.util.List;
import lombok.Value;

/** A route's steps as shown to the player, and what is known about them. */
@Value
public class DrawnRoute
{
	List<PathStep> path;
	/** As {@link ActiveSearch#getClickPoints()}. */
	List<Integer> clickPoints;
	/** As {@link AStarPathfinder#getKeptStepIndices()}. */
	List<Integer> keptStepIndices;
	/** The target at sea it ends aboard at, or {@link shortestpath.WorldPointUtil#UNDEFINED}. */
	int seaTarget;
}
