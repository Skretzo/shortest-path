package shortestpath.debug;

import com.google.inject.Guice;
import com.google.inject.Injector;
import java.awt.Graphics2D;
import java.lang.reflect.Field;
import java.util.List;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.ShortestPathPlugin;
import shortestpath.overlay.DebugClickPointsOverlay;
import shortestpath.overlay.DebugMapOverlay;
import shortestpath.overlay.DebugOverlayPanel;
import shortestpath.overlay.DebugSceneOverlay;
import shortestpath.presentation.PathAnnotator;
import shortestpath.settings.ConfigKey;
import shortestpath.settings.Settings;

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
		Settings settings = mock(Settings.class);
		DebugClickPointsOverlay clicks = mock(DebugClickPointsOverlay.class);
		DebugOverlayPanel panel = mock(DebugOverlayPanel.class);

		when(plugins.getPlugins()).thenReturn(List.of(routing));
		Field injector = Plugin.class.getDeclaredField("injector");
		injector.setAccessible(true);
		injector.set(routing, routingInjector);
		Field annotatorField = ShortestPathPlugin.class.getDeclaredField("annotator");
		annotatorField.setAccessible(true);
		annotatorField.set(routing, annotator);
		when(routingInjector.getInstance(Settings.class)).thenReturn(settings);
		when(settings.bool(ConfigKey.DRAW_TRANSPORTS)).thenReturn(true);
		when(annotator.getAllDisplayTransports()).thenReturn(new PrimitiveIntHashMap<>(1));
		when(routingInjector.getInstance(DebugClickPointsOverlay.class)).thenReturn(clicks);
		when(routingInjector.getInstance(DebugOverlayPanel.class)).thenReturn(panel);

		DebugConfig config = new DebugConfig()
		{
			@Override
			public boolean drawDebugPanel()
			{
				return true;
			}
		};
		ShortestPathDebugPlugin debug = Guice.createInjector(binder ->
		{
			binder.bind(PluginManager.class).toInstance(plugins);
			binder.bind(OverlayManager.class).toInstance(overlays);
			binder.bind(DebugConfig.class).toInstance(config);
		}).getInstance(ShortestPathDebugPlugin.class);

		debug.startUp();
		verifyNoInteractions(overlays);

		debug.onPluginChanged(new PluginChanged(routing, true));
		verify(overlays).add(clicks);
		verify(overlays).add(isA(DebugMapOverlay.class));
		verify(overlays).add(panel);

		ArgumentCaptor<Overlay> added = ArgumentCaptor.forClass(Overlay.class);
		verify(overlays, times(4)).add(added.capture());
		DebugSceneOverlay scene = added.getAllValues().stream()
			.filter(DebugSceneOverlay.class::isInstance).map(DebugSceneOverlay.class::cast).findFirst().orElseThrow();
		scene.render(mock(Graphics2D.class));
		verify(annotator).getAllDisplayTransports();

		debug.onPluginChanged(new PluginChanged(routing, false));
		verify(overlays).remove(scene);
		verify(overlays).remove(clicks);
		verify(overlays).remove(isA(DebugMapOverlay.class));
		verify(overlays).remove(panel);
	}
}
