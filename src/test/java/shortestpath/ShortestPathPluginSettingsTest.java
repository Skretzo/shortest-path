package shortestpath;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.inject.Inject;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ConfigProfile;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.util.AsyncBufferedImage;
import org.junit.Before;
import org.junit.Test;
import shortestpath.pathfinder.PathfinderConfig;
import shortestpath.scheduler.RefreshCoordinator;
import shortestpath.settings.ConfigKey;
import shortestpath.settings.Settings;
import shortestpath.settings.SettingsTest;
import shortestpath.settings.TeleportItemFilter;

/** The plugin moves a stored old teleport item mode when it starts and when the config profile changes. */
public class ShortestPathPluginSettingsTest
{
	private final Map<String, Object> profile = new HashMap<>();
	private final ConfigManager configManager = SettingsTest.profileConfigManager(profile);
	private final Settings settings = new Settings(configManager, new ShortestPathConfig()
	{
	});
	private final ShortestPathPlugin plugin = new ShortestPathPlugin();

	@Before
	public void injectCollaborators() throws ReflectiveOperationException
	{
		for (Field field : ShortestPathPlugin.class.getDeclaredFields())
		{
			if (field.isAnnotationPresent(Inject.class))
			{
				inject(field.getName(), mock(field.getType()));
			}
		}
		// The sidebar panel built in startUp attaches a callback to every item icon
		ItemManager itemManager = mock(ItemManager.class);
		when(itemManager.getImage(anyInt())).thenReturn(mock(AsyncBufferedImage.class));
		inject("itemManager", itemManager);
		inject("configManager", configManager);
		inject("settings", settings);
		ConfigProfile configProfile = mock(ConfigProfile.class);
		when(configProfile.getId()).thenReturn(1L);
		when(configManager.getProfile()).thenReturn(configProfile);
		profile.put("useTeleportationItems", "NONE");
	}

	private void inject(String name, Object value) throws ReflectiveOperationException
	{
		Field field = ShortestPathPlugin.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(plugin, value);
	}

	@Test
	public void startingUpMovesTheStoredOldMode()
	{
		plugin.startUp();
		try
		{
			assertEquals(TeleportItemFilter.NONE, settings.get(ConfigKey.INVENTORY_TELEPORT_ITEMS));
		}
		finally
		{
			plugin.shutDown();
		}
	}

	@Test
	public void switchingConfigProfileMovesTheNewProfilesOldMode()
	{
		plugin.onProfileChanged(new ProfileChanged());

		assertEquals(TeleportItemFilter.NONE, settings.get(ConfigKey.INVENTORY_TELEPORT_ITEMS));
	}

	@Test
	public void switchingConfigProfileRestartsRoutingOnceAndNotForEachMovedSetting() throws ReflectiveOperationException
	{
		RefreshCoordinator coordinator = mock(RefreshCoordinator.class);
		inject("coordinator", coordinator);
		inject("pathfinderConfig", mock(PathfinderConfig.class));
		profile.put("costBankVisit", "0");
		postConfigChangesToThePlugin();

		plugin.onProfileChanged(new ProfileChanged());

		verify(coordinator, never()).configChanged(any());
		verify(coordinator).profileChanged();

		configManager.setConfiguration(Settings.CONFIG_GROUP, "costBankVisit", (Object) 5);
		verify(coordinator).configChanged(any());
	}

	/** RuneLite posts a change event on the calling thread for every stored or removed value. */
	private void postConfigChangesToThePlugin()
	{
		doAnswer(i -> postConfigChange(i.getArgument(1), profile.put(i.getArgument(1), i.getArgument(2))))
			.when(configManager).setConfiguration(anyString(), anyString(), (Object) any());
		doAnswer(i -> postConfigChange(i.getArgument(1), profile.remove(i.<String>getArgument(1))))
			.when(configManager).unsetConfiguration(anyString(), anyString());
	}

	private Object postConfigChange(String key, Object oldValue)
	{
		ConfigChanged event = new ConfigChanged();
		event.setGroup(Settings.CONFIG_GROUP);
		event.setKey(key);
		plugin.onConfigChanged(event);
		return oldValue;
	}
}
