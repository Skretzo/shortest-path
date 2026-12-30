package shortestpath;

import java.lang.reflect.Field;
import net.runelite.client.eventbus.EventBus;
import org.junit.Test;

/**
 * Registers the plugin's subscribers on a real {@link EventBus}. With
 * assertions on, as in the developer client, the bus rejects a subscriber
 * method not named after its event, which stops the plugin from starting.
 */
public class PluginSubscribersTest
{
	@Test
	public void subscribersRegisterOnTheEventBus() throws Exception
	{
		boolean assertions = false;
		assert assertions = true;
		org.junit.Assume.assumeTrue("needs -ea, as RuneLite's developer client runs", assertions);

		ShortestPathPlugin plugin = new ShortestPathPlugin();
		EventBus eventBus = new EventBus();
		eventBus.register(plugin);

		Field reader = ShortestPathPlugin.class.getDeclaredField("gameLineReader");
		reader.setAccessible(true);
		eventBus.register(reader.get(plugin));
	}
}
