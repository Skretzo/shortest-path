package shortestpath.settings;

/**
 * What a change of a config key means for the shown route. {@link ConfigChange}
 * carries the set of effects of the key that changed.
 */
public enum Effect
{
	/** The running search can no longer be trusted; pathfinding must restart. */
	ROUTE_INVALIDATING,
	/** No shell side effect; a running search continues. */
	DISPLAY_ONLY
}
