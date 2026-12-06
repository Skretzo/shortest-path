package shortestpath;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.lang.reflect.Field;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import org.junit.Before;
import org.junit.Test;
import shortestpath.presentation.PathAnnotator;
import shortestpath.scheduler.RefreshCoordinator;

/**
 * The plugin shell hands every interface open and close to the refresh coordinator, which tracks the
 * item panels. The coordinator's own tests call it directly, so this pins the forwarding itself.
 */
public class PluginWidgetEventsTest
{
	private final ShortestPathPlugin plugin = new ShortestPathPlugin();
	private RefreshCoordinator coordinator;

	@Before
	public void setUp() throws ReflectiveOperationException
	{
		coordinator = mock(RefreshCoordinator.class);
		set("coordinator", coordinator);
		set("annotator", mock(PathAnnotator.class));
	}

	private void set(String name, Object value) throws ReflectiveOperationException
	{
		Field field = ShortestPathPlugin.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(plugin, value);
	}

	@Test
	public void anOpenedInterfaceReachesTheCoordinator()
	{
		WidgetLoaded event = new WidgetLoaded();
		event.setGroupId(InterfaceID.BANKMAIN);

		plugin.onWidgetLoaded(event);

		verify(coordinator).widgetLoaded(InterfaceID.BANKMAIN);
		verifyNoMoreInteractions(coordinator);
	}

	@Test
	public void aClosedInterfaceReachesTheCoordinator()
	{
		plugin.onWidgetClosed(new WidgetClosed(InterfaceID.BANKMAIN, 0, true));

		verify(coordinator).widgetClosed(InterfaceID.BANKMAIN);
		verifyNoMoreInteractions(coordinator);
	}
}
