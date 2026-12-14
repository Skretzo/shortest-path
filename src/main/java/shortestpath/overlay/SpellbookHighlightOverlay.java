package shortestpath.overlay;

import shortestpath.settings.ConfigKey;
import com.google.inject.Inject;
import java.awt.*;
import java.util.*;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import shortestpath.Util;
import shortestpath.presentation.PathAnnotator;
import shortestpath.presentation.RoutePlan;
import shortestpath.presentation.RoutePlanner;
import shortestpath.scheduler.PathScheduler;
import shortestpath.settings.Settings;
import shortestpath.transport.*;

public class SpellbookHighlightOverlay extends AbstractHighlightOverlay
{
	private static final Map<String, Integer> SPELL_WIDGET_IDS = new HashMap<>();
	/**
	 * The name of the Lunar spell, and the display-info prefix of the rows
	 * {@code scripts/generate_spellbook_swap_spells.py} derives from it.
	 */
	private static final String SPELLBOOK_SWAP = "Spellbook Swap";

	static
	{
		// spell display name -> InterfaceID.MagicSpellbook widget id
		try
		{
			Util.each("/spell-widget-ids.tsv", (line, c) ->
				SPELL_WIDGET_IDS.put(c[0], Integer.valueOf(c[1])));
		}
		catch (Exception e)
		{
			throw new IllegalStateException("failed to load spell-widget-ids.tsv", e);
		}
	}

	@Inject
	public SpellbookHighlightOverlay(Client client, Settings settings,
		PathScheduler scheduler, PathAnnotator annotator, RoutePlanner planner)
	{
		super(client, scheduler, annotator, planner, settings);
	}

	@Override
	protected boolean enabled()
	{
		return settings.bool(ConfigKey.HIGHLIGHT_SPELLBOOK_SPELLS);
	}

	@Override
	protected boolean extraGatesPass()
	{
		Widget spellLayer = client.getWidget(InterfaceID.MagicSpellbook.SPELLLAYER);
		return spellLayer != null && !spellLayer.isHidden();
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
			if (!TransportType.TELEPORTATION_SPELL.equals(transport.getType())
				&& !TransportType.TELEPORTATION_SPELL_HOME.equals(transport.getType()))
			{
				continue;
			}
			String displayInfo = transport.getDisplayInfo();
			if (displayInfo == null)
			{
				continue;
			}
			// A swapped spell is cast after Spellbook Swap, so the swap is
			// the spell to click; the route recalculates onto the swapped-to
			// spell once the spellbook changes.
			if (displayInfo.startsWith(SPELLBOOK_SWAP + " ("))
			{
				displayInfo = SPELLBOOK_SWAP;
			}
			Integer widgetId = SPELL_WIDGET_IDS.get(displayInfo);
			if (widgetId == null)
			{
				continue;
			}
			Widget spellWidget = client.getWidget(widgetId);
			if (spellWidget == null || spellWidget.isHidden())
			{
				continue;
			}
			Rectangle bounds = spellWidget.getBounds();
			Stroke oldStroke = graphics.getStroke();
			graphics.setStroke(new BasicStroke(2));
			graphics.setColor(highlight);
			graphics.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1);
			graphics.setStroke(oldStroke);
		}

		return null;
	}
}
