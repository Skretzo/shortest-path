package shortestpath.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;

import com.google.gson.Gson;
import com.google.inject.Guice;
import com.google.inject.name.Names;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import net.runelite.api.Client;
import net.runelite.client.account.SessionManager;
import net.runelite.client.config.ConfigClient;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ProfileManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;
import shortestpath.poh.PohMountedItem;

/** Sets that players already have saved in their profile, read through RuneLite's own parser. */
public class StoredSetTest
{
	private static final ConfigKey KEY = ConfigKey.POH_MOUNTED_ITEMS;

	@Test
	public void savedSetKeepsItsElements()
	{
		assertEquals(Set.of(PohMountedItem.DIGSITE_PENDANT, PohMountedItem.XERICS_TALISMAN),
			stored("[\"DIGSITE_PENDANT\",\"XERICS_TALISMAN\"]"));
	}

	@Test
	public void savedEmptySetStaysEmpty()
	{
		assertEquals(Set.of(), stored("[]"));
	}

	@Test
	public void unreadableSetFallsBackToTheDefault()
	{
		assertNull("no longer an element", stored("[\"DIGSITE_PENDANT\",\"REMOVED_ITEM\"]"));
		assertNull("not a set", stored("DIGSITE_PENDANT"));
		assertNull("cut short", stored("[\"DIGSITE_PENDANT\""));
		assertNull("never written", stored(null));
	}

	private static Object stored(String text)
	{
		ConfigManager configManager = spy(Guice.createInjector(binder ->
		{
			binder.bindConstant().annotatedWith(Names.named("profile")).to("test");
			binder.bind(ScheduledExecutorService.class).toInstance(mock(ScheduledExecutorService.class));
			binder.bind(EventBus.class).toInstance(mock(EventBus.class));
			binder.bind(Client.class).toInstance(mock(Client.class));
			binder.bind(Gson.class).toInstance(RuneLiteAPI.GSON);
			binder.bind(ConfigClient.class).toInstance(mock(ConfigClient.class));
			binder.bind(ProfileManager.class).toInstance(mock(ProfileManager.class));
			binder.bind(SessionManager.class).toInstance(mock(SessionManager.class));
		}).getInstance(ConfigManager.class));
		doReturn(text).when(configManager).getConfiguration(Settings.CONFIG_GROUP, (String) null, KEY.getKey());
		return KEY.read(configManager);
	}
}
