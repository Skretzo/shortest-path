package shortestpath.debug;

import com.google.inject.Injector;
import com.google.inject.Provides;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import shortestpath.ShortestPathPlugin;
import shortestpath.overlay.DebugClickPointsOverlay;
import shortestpath.overlay.DebugMapOverlay;
import shortestpath.overlay.DebugOverlayPanel;
import shortestpath.overlay.DebugSceneOverlay;
import shortestpath.settings.Settings;
import shortestpath.widgets.WidgetGeometry;

@PluginDescriptor(
	name = "Shortest Path Debug",
	description = "Debug views for local Shortest Path development",
	enabledByDefault = false
)
public class ShortestPathDebugPlugin extends Plugin
{
	@Inject private DebugConfig config;
	@Inject private OverlayManager overlayManager;
	@Inject private PluginManager pluginManager;

	private List<Overlay> overlays = List.of();
	private DebugOverlayPanel panel;

	@Provides
	DebugConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(DebugConfig.class);
	}

	@Override
	protected void startUp()
	{
		pluginManager.getPlugins().stream()
			.filter(plugin -> plugin instanceof ShortestPathPlugin && pluginManager.isPluginActive(plugin))
			.map(ShortestPathPlugin.class::cast)
			.findFirst()
			.ifPresent(this::attach);
	}

	private void attach(ShortestPathPlugin plugin)
	{
		Injector injector = plugin.getInjector();
		Client client = injector.getInstance(Client.class);
		Settings settings = injector.getInstance(Settings.class);
		overlays = List.of(
			new DebugSceneOverlay(client, plugin.getPathAnnotator(), settings),
			injector.getInstance(DebugClickPointsOverlay.class),
			new DebugMapOverlay(client, settings, injector.getInstance(WidgetGeometry.class), plugin.getPathAnnotator()));
		panel = injector.getInstance(DebugOverlayPanel.class);
		overlays.forEach(overlayManager::add);
		syncPanel();
	}

	@Override
	protected void shutDown()
	{
		overlays.forEach(overlayManager::remove);
		overlays = List.of();
		if (panel != null)
		{
			overlayManager.remove(panel);
			panel = null;
		}
	}

	@Subscribe
	public void onPluginChanged(PluginChanged event)
	{
		if (event.getPlugin() instanceof ShortestPathPlugin)
		{
			if (event.isLoaded())
			{
				attach((ShortestPathPlugin) event.getPlugin());
			}
			else
			{
				shutDown();
			}
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (Settings.CONFIG_GROUP.equals(event.getGroup()) && "drawDebugPanel".equals(event.getKey()))
		{
			syncPanel();
		}
	}

	@Subscribe
	public void onProfileChanged(ProfileChanged event)
	{
		syncPanel();
	}

	private void syncPanel()
	{
		if (panel == null)
		{
			return;
		}

		if (config.drawDebugPanel())
		{
			overlayManager.add(panel);
		}
		else
		{
			overlayManager.remove(panel);
		}
	}
}
