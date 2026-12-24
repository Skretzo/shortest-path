package shortestpath.pathfinder.astar;

import java.util.List;
import shortestpath.pathfinder.PathStep;
import lombok.*;
import lombok.experimental.Accessors;

/**
 * A reconstructed A* route: its steps, plus what the search knew about each of them that the
 * steps alone do not say. A step reached through a global-teleport hub records which hub, since
 * the hub is not a tile and does not appear among the steps; every step records the cost the
 * search reached it at.
 */
@AllArgsConstructor
public final class AStarRoute
{
	@Getter @Accessors(fluent = true) private final List<PathStep> steps;
	/** The capability each step was teleported to with, or null where the step before leads there directly. */
	final TeleportCapability[] casts;
	/** The cost at which the search reached each step. */
	final int[] costs;
}
