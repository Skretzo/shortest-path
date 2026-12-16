package shortestpath.overlay;

import shortestpath.settings.ConfigKey;
import com.google.inject.Inject;
import java.awt.*;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import shortestpath.pathfinder.*;
import shortestpath.presentation.PathAnnotator;
import shortestpath.scheduler.PathScheduler;
import shortestpath.settings.Settings;
import shortestpath.transport.*;

public class MinigameTeleportHighlightOverlay extends AbstractHighlightOverlay
{
	private static final int[] MINIGAME_WIDGET_IDS = {
		InterfaceID.Minigames.MINIGAME_1,
		InterfaceID.Minigames.MINIGAME_2,
		InterfaceID.Minigames.MINIGAME_3,
		InterfaceID.Minigames.MINIGAME_4,
		InterfaceID.Minigames.MINIGAME_5,
		InterfaceID.Minigames.MINIGAME_6,
		InterfaceID.Minigames.MINIGAME_7,
		InterfaceID.Minigames.MINIGAME_8,
		InterfaceID.Minigames.MINIGAME_9,
		InterfaceID.Minigames.MINIGAME_10,
		InterfaceID.Minigames.MINIGAME_11,
		InterfaceID.Minigames.MINIGAME_12,
		InterfaceID.Minigames.MINIGAME_13,
		InterfaceID.Minigames.MINIGAME_14,
		InterfaceID.Minigames.MINIGAME_15,
		InterfaceID.Minigames.MINIGAME_16,
		InterfaceID.Minigames.MINIGAME_17,
		InterfaceID.Minigames.MINIGAME_18,
		InterfaceID.Minigames.MINIGAME_19,
		InterfaceID.Minigames.MINIGAME_20,
		InterfaceID.Minigames.MINIGAME_21
	};
	private static final String TELEPORT_SUFFIX = " minigame teleport";

	@Inject
	public MinigameTeleportHighlightOverlay(Client client, Settings settings,
		PathScheduler scheduler, PathAnnotator annotator)
	{
		super(client, scheduler, annotator, settings);
	}

	@Override
	protected boolean enabled()
	{
		return settings.bool(ConfigKey.HIGHLIGHT_MINIGAME_TELEPORTS);
	}

	@Override
	protected boolean extraGatesPass()
	{
		Widget minigames = client.getWidget(InterfaceID.Minigames.UNIVERSE);
		Widget content = client.getWidget(InterfaceID.Minigames.CONTENT);
		return minigames != null && !minigames.isHidden()
			&& content != null && !content.isHidden();
	}

	@Override
	protected Dimension drawHighlights(Graphics2D graphics, List<PathStep> path,
		int pathIndex, ActiveSearch search)
	{
		Set<Transport> transports = annotator.transportsForEdge(path.get(pathIndex), path.get(pathIndex + 1));
		Color highlight = settings.get(ConfigKey.COLOUR_BANK_PICKUP_HIGHLIGHT);
		Widget content = client.getWidget(InterfaceID.Minigames.CONTENT);
		Rectangle contentBounds = content.getBounds();
		Shape oldClip = graphics.getClip();
		// Scrollable entry bounds can cross the viewport edge; keep outlines inside the list.
		graphics.clip(contentBounds);

		try
		{
			for (Transport transport : transports)
			{
				if (transport.getType() != TransportType.TELEPORTATION_MINIGAME)
				{
					continue;
				}
				String minigameName = minigameName(transport.getDisplayInfo());
				if (minigameName == null)
				{
					continue;
				}

				for (int widgetId : MINIGAME_WIDGET_IDS)
				{
					Widget minigameWidget = client.getWidget(widgetId);
					if (minigameWidget == null || minigameWidget.isHidden()
						|| !containsMinigameName(minigameWidget, minigameName))
					{
						continue;
					}
					Rectangle bounds = minigameWidget.getBounds();
					if (!contentBounds.intersects(bounds))
					{
						continue;
					}
					bounds.grow(2, 2);
					Stroke oldStroke = graphics.getStroke();
					graphics.setStroke(new BasicStroke(2));
					graphics.setColor(highlight);
					graphics.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1);
					graphics.setStroke(oldStroke);
				}
			}
		}
		finally
		{
			graphics.setClip(oldClip);
		}
		return null;
	}

	private static String minigameName(String displayInfo)
	{
		if (displayInfo == null)
		{
			return null;
		}
		String normalized = normalize(displayInfo);
		// Some destinations append a location after "Minigame Teleport" (e.g. Rat Pits).
		int suffixIndex = normalized.indexOf(TELEPORT_SUFFIX);
		if (suffixIndex < 0)
		{
			return null;
		}
		return normalized.substring(0, suffixIndex).trim();
	}

	private static boolean containsMinigameName(Widget widget, String minigameName)
	{
		if (widget.isHidden())
		{
			return false;
		}
		String text = widget.getText();
		if (text != null && normalize(text).contains(minigameName))
		{
			return true;
		}
		// Activity labels may be stored in static, dynamic, or nested descendants.
		Widget[][] childSets = {
			widget.getStaticChildren(), widget.getDynamicChildren(), widget.getNestedChildren()
		};
		for (Widget[] children : childSets)
		{
			if (children == null)
			{
				continue;
			}
			for (Widget child : children)
			{
				if (child != null && containsMinigameName(child, minigameName))
				{
					return true;
				}
			}
		}
		return false;
	}

	private static String normalize(String value)
	{
		return value.replaceAll("(?i)<br\\s*/?>", " ")
			.replaceAll("<[^>]*>", " ")
			.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
	}
}
