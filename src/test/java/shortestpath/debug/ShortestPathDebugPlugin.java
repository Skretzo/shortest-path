package shortestpath.debug;

import com.google.inject.Injector;
import com.google.inject.Provides;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import net.runelite.client.util.ImageUtil;
import shortestpath.ShortestPathPlugin;
import shortestpath.WorldPointUtil;
import shortestpath.overlay.DebugMapOverlay;
import shortestpath.overlay.DebugOverlayPanel;
import shortestpath.overlay.DebugSceneOverlay;
import shortestpath.overlay.LocationMinimapOverlay;
import shortestpath.overlay.PathMapTooltipOverlay;
import shortestpath.overlay.WorldMapCanvas;
import shortestpath.presentation.PathAnnotator;
import shortestpath.scheduler.PathScheduler;
import shortestpath.ui.LocationListPanel;
import shortestpath.settings.Settings;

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
	@Inject private Client client;
	@Inject private ClientThread clientThread;
	@Inject private ClientToolbar clientToolbar;

	private List<Overlay> overlays = List.of();
	private DebugOverlayPanel panel;
	private NavigationButton locationNavigation;
	private PathMapTooltipOverlay mapTooltip;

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
		Injector injector = plugin.getInjector().createChildInjector(
			binder -> binder.bind(DebugConfig.class).toInstance(config));
		// Use the annotator that received the running plugin's routing data at startup.
		PathAnnotator annotator = plugin.getPathAnnotator();
		PathScheduler scheduler = injector.getInstance(PathScheduler.class);
		Settings settings = injector.getInstance(Settings.class);
		DebugMapOverlay map = new DebugMapOverlay(client, annotator, scheduler, settings, config,
			injector.getInstance(WorldMapCanvas.class));
		DebugSceneOverlay scene = new DebugSceneOverlay(client, annotator, scheduler, settings, config,
			injector.getInstance(TooltipManager.class));
		LocationMinimapOverlay minimap = injector.getInstance(LocationMinimapOverlay.class);
		overlays = List.of(scene, map, minimap);
		panel = injector.getInstance(DebugOverlayPanel.class);
		mapTooltip = injector.getInstance(PathMapTooltipOverlay.class);
		mapTooltip.setExtraMapTooltip(rows ->
		{
			rows.addAll(map.getHoverRows());
			return map.getHoverPoint();
		});
		overlays.forEach(overlayManager::add);

		LocationListPanel locations = new LocationListPanel(point -> clientThread.invokeLater(() ->
		{
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				scheduler.setTarget(point);
				client.getWorldMap().setWorldMapPositionTarget(WorldPointUtil.unpackWorldPoint(point));
			}
		}), minimap::setPoints);
		locationNavigation = NavigationButton.builder()
			.tooltip("Shortest Path locations")
			.icon(ImageUtil.loadImageResource(ShortestPathPlugin.class, "/shortestpath/panel_icon.png"))
			.panel(locations)
			.priority(100)
			.build();
		clientToolbar.addNavigation(locationNavigation);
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
			mapTooltip.setExtraMapTooltip(rows -> WorldPointUtil.UNDEFINED);
			mapTooltip = null;
			clientToolbar.removeNavigation(locationNavigation);
			locationNavigation = null;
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
		if (Settings.CONFIG_GROUP.equals(event.getGroup())
			&& ("debugLayers".equals(event.getKey()) || "drawDebugPanel".equals(event.getKey())))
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

		if (config.debugLayers().contains(DebugLayer.PANEL))
		{
			overlayManager.add(panel);
		}
		else
		{
			overlayManager.remove(panel);
		}
	}
}
