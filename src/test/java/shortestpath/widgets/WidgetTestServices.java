package shortestpath.widgets;

import static org.mockito.Mockito.mock;

import net.runelite.api.Client;
import net.runelite.client.game.SpriteManager;

/**
 * Builds {@link GameWidgets} and {@link WidgetGeometry} instances detached
 * from Guice for tests and harnesses. The production instances are the
 * injected singletons.
 */
public final class WidgetTestServices
{
	private WidgetTestServices()
	{
	}

	/**
	 * A detached {@link GameWidgets}. It answers with the
	 * empty arms (an empty list, {@code false}) and never throws.
	 */
	public static GameWidgets gameWidgets()
	{
		return mock(GameWidgets.class);
	}

	/**
	 * A {@link WidgetGeometry} for callers that exercise the widget-backed
	 * reads: the handed client and sprite manager drive the minimap and
	 * world-map lookups while the instance stays detached from Guice.
	 */
	public static WidgetGeometry geometry(Client client, SpriteManager spriteManager)
	{
		return new WidgetGeometry(client, spriteManager);
	}
}
