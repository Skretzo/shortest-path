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

import com.google.inject.Binder;
import com.google.inject.Guice;
import com.google.inject.Injector;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ConfigProfile;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.input.KeyManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.AsyncBufferedImage;
import org.junit.Before;
import org.junit.Test;
import shortestpath.api.MenuVerbs;
import shortestpath.api.PluginMessageHandler;
import shortestpath.items.ItemStateService;
import shortestpath.overlay.HighlightOverlay;
import shortestpath.overlay.PathMapOverlay;
import shortestpath.overlay.PathMapTooltipOverlay;
import shortestpath.overlay.PathMinimapOverlay;
import shortestpath.overlay.PathTileOverlay;
import shortestpath.poh.PohService;
import shortestpath.presentation.PathAnnotator;
import shortestpath.requirement.RespawnService;
import shortestpath.sailing.SailingService;
import shortestpath.scheduler.PathScheduler;
import shortestpath.scheduler.RefreshCoordinator;
import shortestpath.settings.ConfigKey;
import shortestpath.settings.Settings;
import shortestpath.settings.SettingsTest;
import shortestpath.settings.TeleportItemFilter;
import shortestpath.spirittree.SpiritTreeService;
import shortestpath.widgets.GameWidgets;
import shortestpath.widgets.WidgetGeometry;

/** The plugin moves a stored old teleport item mode when it starts and when the config profile changes. */
public class ShortestPathPluginSettingsTest
{
	private final Map<String, Object> profile = new HashMap<>();
	private final ConfigManager configManager = SettingsTest.profileConfigManager(profile);
	private final Settings settings = new Settings(configManager);
	private final RefreshCoordinator coordinator = mock(RefreshCoordinator.class);
	private final InjectedPlugin plugin = new InjectedPlugin();

	/** RuneLite gives a plugin its injector, which the plugin makes its sidebar panel with. */
	private static final class InjectedPlugin extends ShortestPathPlugin
	{
		private void setInjector(Injector injector)
		{
			this.injector = injector;
		}
	}

	/** The plugin is injected as RuneLite injects it, so every field needs a binding, also one no case uses. */
	@Before
	public void injectCollaborators()
	{
		// The sidebar panel built in startUp attaches a callback to every item icon
		ItemManager itemManager = mock(ItemManager.class);
		AsyncBufferedImage icon = mock(AsyncBufferedImage.class);
		when(itemManager.getImage(anyInt())).thenReturn(icon);
		ConfigProfile configProfile = mock(ConfigProfile.class);
		when(configProfile.getId()).thenReturn(1L);
		when(configManager.getProfile()).thenReturn(configProfile);
		// A route is shown, so the coordinator restarts it and the plugin does not refresh by itself
		when(coordinator.profileChanged()).thenReturn(true);
		plugin.setInjector(Guice.createInjector(binder ->
		{
			bind(binder, ShortestPathPlugin.class, plugin);
			bind(binder, ConfigManager.class, configManager);
			bind(binder, Settings.class, settings);
			bind(binder, RefreshCoordinator.class, coordinator);
			bind(binder, ItemManager.class, itemManager);
			Stream.of(Client.class, ClientThread.class, ShortestPathConfig.class, OverlayManager.class, KeyManager.class,
					ClientToolbar.class, SpriteManager.class, EventBus.class, PohService.class, SpiritTreeService.class,
					ItemStateService.class, SailingService.class, RespawnService.class, PathScheduler.class,
					WidgetGeometry.class, GameWidgets.class, PathAnnotator.class, PluginMessageHandler.class, MenuVerbs.class,
					PathTileOverlay.class, PathMinimapOverlay.class, PathMapOverlay.class, PathMapTooltipOverlay.class,
					HighlightOverlay.class)
				.forEach(type -> bindMock(binder, type));
		}));
		profile.put("useTeleportationItems", "NONE");
	}

	private static <T> void bind(Binder binder, Class<T> type, T instance)
	{
		binder.bind(type).toInstance(instance);
	}

	private static <T> void bindMock(Binder binder, Class<T> type)
	{
		bind(binder, type, mock(type));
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
	public void switchingConfigProfileRestartsRoutingOnceAndNotForEachMovedSetting()
	{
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
