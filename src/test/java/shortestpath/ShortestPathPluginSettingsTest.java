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
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import javax.swing.JPanel;
import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ConfigProfile;
import net.runelite.client.config.Keybind;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.input.KeyListener;
import net.runelite.client.input.KeyManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.AsyncBufferedImage;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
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

/**
 * The plugin moves a stored old teleport item mode when it starts and when the config profile changes, and listens to the
 * hotkey that clears the path.
 */
public class ShortestPathPluginSettingsTest
{
	private final Map<String, Object> profile = new HashMap<>();
	private final ConfigManager configManager = SettingsTest.profileConfigManager(profile);
	private final Settings settings = new Settings(configManager);
	private final RefreshCoordinator coordinator = mock(RefreshCoordinator.class);
	private final PathScheduler scheduler = mock(PathScheduler.class);
	private final ShortestPathConfig config = mock(ShortestPathConfig.class);
	private final KeyManager keyManager = mock(KeyManager.class);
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
			bind(binder, PathScheduler.class, scheduler);
			bind(binder, ShortestPathConfig.class, config);
			bind(binder, KeyManager.class, keyManager);
			bind(binder, ItemManager.class, itemManager);
			Stream.of(Client.class, ClientThread.class, OverlayManager.class,
					ClientToolbar.class, SpriteManager.class, EventBus.class, PohService.class, SpiritTreeService.class,
					ItemStateService.class, SailingService.class, RespawnService.class,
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

	@Test
	public void theHotkeyClearsThePath()
	{
		when(config.clearPathHotkey()).thenReturn(Keybind.CTRL);
		plugin.startUp();
		try
		{
			ArgumentCaptor<KeyListener> listener = ArgumentCaptor.forClass(KeyListener.class);
			verify(keyManager).registerKeyListener(listener.capture());

			listener.getValue().keyPressed(modifierPressed(InputEvent.SHIFT_DOWN_MASK));
			verify(scheduler, never()).clear();

			listener.getValue().keyPressed(modifierPressed(InputEvent.CTRL_DOWN_MASK));
			verify(scheduler).clear();
		}
		finally
		{
			plugin.shutDown();
		}
	}

	/** Other keys can't be made up here: Java only sets the key code that RuneLite compares for real key presses. */
	private static KeyEvent modifierPressed(int modifier)
	{
		return new KeyEvent(new JPanel(), KeyEvent.KEY_PRESSED, 0, modifier, KeyEvent.VK_UNDEFINED, KeyEvent.CHAR_UNDEFINED);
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
