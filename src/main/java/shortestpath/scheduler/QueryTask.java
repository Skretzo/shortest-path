package shortestpath.scheduler;

/**
 * A query that has been submitted to the executor: the caller's {@code id}, and whether its search
 * has started, which decides who answers when the displayed path or plugin shutdown takes
 * precedence.
 */
class QueryTask
{
	final Object id;
	boolean running;

	QueryTask(Object id)
	{
		this.id = id;
	}
}
