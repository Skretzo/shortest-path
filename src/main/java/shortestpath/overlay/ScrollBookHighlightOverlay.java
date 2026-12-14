package shortestpath.overlay;

import shortestpath.settings.ConfigKey;
import com.google.inject.Inject;
import java.awt.*;
import java.util.*;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import shortestpath.presentation.PathAnnotator;
import shortestpath.presentation.RoutePlan;
import shortestpath.presentation.RoutePlanner;
import shortestpath.scheduler.PathScheduler;
import shortestpath.settings.Settings;
import shortestpath.transport.*;

public class ScrollBookHighlightOverlay extends AbstractHighlightOverlay
{
	// Public for tests
	public static final Map<String, Integer> SCROLL_WIDGET_IDS = new HashMap<>();

	static
	{
		SCROLL_WIDGET_IDS.put("Master scroll book: Nardah teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_NARDAH);
		SCROLL_WIDGET_IDS.put("Master scroll book: Digsite teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_DIGSITE);
		SCROLL_WIDGET_IDS.put("Master scroll book: Feldip hills teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_FELDIP);
		SCROLL_WIDGET_IDS.put("Master scroll book: Lunar isle teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_LUNARISLE);
		SCROLL_WIDGET_IDS.put("Master scroll book: Mort'ton teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_MORTTON);
		SCROLL_WIDGET_IDS.put("Master scroll book: Pest control teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_PESTCONTROL);
		SCROLL_WIDGET_IDS.put("Master scroll book: Piscatoris teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_PISCATORIS);
		SCROLL_WIDGET_IDS.put("Master scroll book: Tai bwo wannai teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_TAIBWO);
		SCROLL_WIDGET_IDS.put("Master scroll book: Iorwerth camp teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_ELF);
		SCROLL_WIDGET_IDS.put("Master scroll book: Mos le'harmless teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_MOSLES);
		SCROLL_WIDGET_IDS.put("Master scroll book: Lumberyard teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_LUMBERYARD);
		SCROLL_WIDGET_IDS.put("Master scroll book: Zul-andra teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_ZULANDRA);
		SCROLL_WIDGET_IDS.put("Master scroll book: Key master teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_CERBERUS);
		SCROLL_WIDGET_IDS.put("Master scroll book: Revenant cave teleport (level 17 entrance)", InterfaceID.Bookofscrolls.TELEPORTSCROLL_REVENANTS);
		SCROLL_WIDGET_IDS.put("Master scroll book: Revenant cave teleport (level 26 entrance)", InterfaceID.Bookofscrolls.TELEPORTSCROLL_REVENANTS);
		SCROLL_WIDGET_IDS.put("Master scroll book: Revenant cave teleport (level 40 entrance)", InterfaceID.Bookofscrolls.TELEPORTSCROLL_REVENANTS);
		SCROLL_WIDGET_IDS.put("Master scroll book: Watson teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_WATSON);
		SCROLL_WIDGET_IDS.put("Master scroll book: Guthixian temple teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_GUTHIXIAN_TEMPLE);
		SCROLL_WIDGET_IDS.put("Master scroll book: Spider cave teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_SPIDERCAVE);
		SCROLL_WIDGET_IDS.put("Master scroll book: Colossal wyrm teleport scroll", InterfaceID.Bookofscrolls.TELEPORTSCROLL_COLOSSAL_WYRM);
		SCROLL_WIDGET_IDS.put("Master scroll book: Chasm teleport scroll", InterfaceID.Bookofscrolls.TELEPORTSCROLL_CHASMOFFIRE);
		SCROLL_WIDGET_IDS.put("Master scroll book: Ardeaglais teleport", InterfaceID.Bookofscrolls.TELEPORTSCROLL_ARDEAGLAIS);
	}

	@Inject
	public ScrollBookHighlightOverlay(Client client, Settings settings, PathScheduler scheduler, PathAnnotator annotator, RoutePlanner planner)
	{
		super(client, scheduler, annotator, planner, settings);
	}

	@Override
	protected boolean enabled()
	{
		return settings.bool(ConfigKey.HIGHLIGHT_INVENTORY_ITEMS);
	}

	@Override
	protected boolean extraGatesPass()
	{
		Widget scrollBook = client.getWidget(InterfaceID.Bookofscrolls.CONTENTS);
		return scrollBook != null && !scrollBook.isHidden();
	}

	@Override
	protected Dimension drawHighlights(Graphics2D graphics, RoutePlan plan)
	{
		int progress = OverlayDrawing.progress(client, settings, plan);
		RoutePlan.Hint next = plan.nextHint(progress);
		Set<Transport> transports = next == null ? Set.of() : next.transports;
		Color highlight = settings.get(ConfigKey.COLOUR_BANK_PICKUP_HIGHLIGHT);

		for (Transport transport : transports)
		{
			if (!TransportType.TELEPORTATION_ITEM.equals(transport.getType()))
			{
				continue;
			}
			String displayInfo = transport.getDisplayInfo();
			if (displayInfo == null)
			{
				continue;
			}
			Integer widgetId = SCROLL_WIDGET_IDS.get(displayInfo);
			if (widgetId == null)
			{
				continue;
			}
			Widget scrollWidget = client.getWidget(widgetId);
			if (scrollWidget == null || scrollWidget.isHidden())
			{
				continue;
			}
			Rectangle bounds = scrollWidget.getBounds();
			bounds.grow(2, 2);
			Stroke oldStroke = graphics.getStroke();
			graphics.setStroke(new BasicStroke(2));
			graphics.setColor(highlight);
			graphics.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1);
			graphics.setStroke(oldStroke);
		}

		return null;
	}
}
