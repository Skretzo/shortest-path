package shortestpath.poh;


/**
 * Builds {@link PohService} instances detached from Guice for tests and
 * harnesses. The production instance is the injected singleton.
 */
public final class PohTestServices
{
	private PohTestServices()
	{
	}

	/**
	 * A detached service: no persistence, so every profile read and write
	 * takes its detached arm instead of touching storage.
	 */
	public static PohService forTesting()
	{
		return new PohService(null, null);
	}
}
