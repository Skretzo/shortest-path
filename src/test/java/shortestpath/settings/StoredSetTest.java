package shortestpath.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Field;
import java.util.Set;
import net.runelite.client.config.ConfigManager;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;
import shortestpath.poh.PohMountedItem;

/** Sets that players already have saved in their profile, read through RuneLite's own parser. */
public class StoredSetTest
{
	private static final ConfigKey KEY = ConfigKey.POH_MOUNTED_ITEMS;

	@Test
	public void savedSetKeepsItsElements() throws Exception
	{
		assertEquals(Set.of(PohMountedItem.DIGSITE_PENDANT, PohMountedItem.XERICS_TALISMAN),
			stored("[\"DIGSITE_PENDANT\",\"XERICS_TALISMAN\"]"));
	}

	@Test
	public void savedEmptySetStaysEmpty() throws Exception
	{
		assertEquals(Set.of(), stored("[]"));
	}

	@Test
	public void unreadableSetFallsBackToTheDefault() throws Exception
	{
		assertNull("no longer an element", stored("[\"DIGSITE_PENDANT\",\"REMOVED_ITEM\"]"));
		assertNull("not a set", stored("DIGSITE_PENDANT"));
		assertNull("cut short", stored("[\"DIGSITE_PENDANT\""));
		assertNull("never written", stored(null));
	}

	private static Object stored(String text) throws Exception
	{
		ConfigManager configManager = mock(ConfigManager.class, CALLS_REAL_METHODS);
		Field gson = ConfigManager.class.getDeclaredField("gson");
		gson.setAccessible(true);
		gson.set(configManager, RuneLiteAPI.GSON);
		doReturn(text).when(configManager).getConfiguration(Settings.CONFIG_GROUP, (String) null, KEY.getKey());
		return KEY.read(configManager);
	}
}
