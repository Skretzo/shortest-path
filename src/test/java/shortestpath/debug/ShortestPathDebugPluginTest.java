package shortestpath.debug;

import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Module;
import java.awt.Graphics2D;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import shortestpath.ShortestPathPlugin;
import shortestpath.ShortestPathConfig;
import shortestpath.overlay.DebugMapOverlay;
import shortestpath.overlay.DebugOverlayPanel;
import shortestpath.overlay.DebugSceneOverlay;
import shortestpath.overlay.PathMapTooltipOverlay;
import shortestpath.scheduler.PathScheduler;
import shortestpath.pathfinder.PathfinderConfig;
import shortestpath.presentation.PathAnnotator;
import shortestpath.settings.Settings;
import shortestpath.settings.TestSettings;

import static org.mockito.Mockito.*;

public class ShortestPathDebugPluginTest
{
	@Test
	public void followsTheRunningRoutingPlugin() throws ReflectiveOperationException
	{
		PluginManager plugins = mock(PluginManager.class);
		OverlayManager overlays = mock(OverlayManager.class);
		ShortestPathPlugin routing = new ShortestPathPlugin();
		Injector routingInjector = mock(Injector.class);
		PathAnnotator annotator = mock(PathAnnotator.class);
		DebugOverlayPanel panel = mock(DebugOverlayPanel.class);

		when(plugins.getPlugins()).thenReturn(List.of(routing));
		Field injector = Plugin.class.getDeclaredField("injector");
		injector.setAccessible(true);
		injector.set(routing, routingInjector);
		PathfinderConfig pathfinderConfig = mock(PathfinderConfig.class);
		when(annotator.getPathfinderConfig()).thenReturn(pathfinderConfig);
		when(routingInjector.getInstance(PathAnnotator.class)).thenReturn(annotator);
		when(routingInjector.createChildInjector(any(Module.class))).thenReturn(routingInjector);
		when(routingInjector.getInstance(PathMapTooltipOverlay.class)).thenReturn(mock(PathMapTooltipOverlay.class));
		when(routingInjector.getInstance(PathScheduler.class)).thenReturn(mock(PathScheduler.class));
		when(routingInjector.getInstance(Settings.class)).thenReturn(TestSettings.wrap(new ShortestPathConfig()
		{
		}));
		when(routingInjector.getInstance(DebugOverlayPanel.class)).thenReturn(panel);

		DebugConfig config = new DebugConfig()
		{
			@Override
			public Set<DebugLayer> debugLayers()
			{
				return Set.of(DebugLayer.PANEL, DebugLayer.TRANSPORTS);
			}
		};
		ShortestPathDebugPlugin debug = Guice.createInjector(binder ->
		{
			binder.bind(PluginManager.class).toInstance(plugins);
			binder.bind(OverlayManager.class).toInstance(overlays);
			binder.bind(DebugConfig.class).toInstance(config);
			binder.bind(Client.class).toInstance(mock(Client.class));
		}).getInstance(ShortestPathDebugPlugin.class);

		debug.startUp();
		verifyNoInteractions(overlays);

		debug.onPluginChanged(new PluginChanged(routing, true));
		verify(overlays).add(isA(DebugMapOverlay.class));
		verify(overlays).add(panel);

		ArgumentCaptor<Overlay> added = ArgumentCaptor.forClass(Overlay.class);
		verify(overlays, times(3)).add(added.capture());
		DebugSceneOverlay sceneOverlay = added.getAllValues().stream()
			.filter(DebugSceneOverlay.class::isInstance).map(DebugSceneOverlay.class::cast).findFirst().orElseThrow();
		sceneOverlay.render(mock(Graphics2D.class));
		verify(pathfinderConfig).getAllDisplayTransports();

		debug.onPluginChanged(new PluginChanged(routing, false));
		verify(overlays).remove(sceneOverlay);
		verify(overlays).remove(isA(DebugMapOverlay.class));
		verify(overlays).remove(panel);
	}
}
