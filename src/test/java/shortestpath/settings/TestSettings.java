package shortestpath.settings;

import net.runelite.client.config.ConfigManager;
import shortestpath.ShortestPathConfig;

/**
 * Settings for tests: stored values come from the stub config when it is a
 * {@link KeyedValues}, otherwise every key reads its default. Writes go to
 * the config manager, which may be null.
 */
public final class TestSettings
{
	private TestSettings()
	{
	}

	public static Settings wrap(ConfigManager configManager, ShortestPathConfig config)
	{
		return new Settings(configManager, config instanceof KeyedValues
			? key -> ((KeyedValues) config).value(key.getKey())
			: key -> null);
	}

	public static Settings wrap(ShortestPathConfig config)
	{
		return wrap(null, config);
	}
}
