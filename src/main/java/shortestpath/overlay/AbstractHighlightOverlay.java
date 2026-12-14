package shortestpath.overlay;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.*;
import shortestpath.presentation.PathAnnotator;
import shortestpath.presentation.RoutePlan;
import shortestpath.presentation.RoutePlanner;
import shortestpath.scheduler.PathScheduler;
import shortestpath.settings.Settings;

abstract class AbstractHighlightOverlay extends Overlay
{
	protected final Client client;
	protected final PathScheduler scheduler;
	protected final PathAnnotator annotator;
	protected final RoutePlanner planner;
	protected final Settings settings;

	protected AbstractHighlightOverlay(Client client, PathScheduler scheduler, PathAnnotator annotator,
		RoutePlanner planner, Settings settings)
	{
		this.client = client;
		this.scheduler = scheduler;
		this.annotator = annotator;
		this.planner = planner;
		this.settings = settings;
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_LOW);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	/** Draws the subclass's highlights for the displayed route's plan, once its widgets are open. */
	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!enabled())
		{
			return null;
		}
		RoutePlan plan = planner.planFor(scheduler.getActiveSearch());
		if (plan.path.isEmpty() || !extraGatesPass())
		{
			return null;
		}
		return drawHighlights(graphics, plan);
	}

	/** Whether this overlay's highlight setting is on. */
	protected abstract boolean enabled();

	/** Whether the widgets this overlay draws on are showing. */
	protected boolean extraGatesPass()
	{
		return true;
	}

	protected abstract Dimension drawHighlights(Graphics2D graphics, RoutePlan plan);

	/**
	 * The shared per-widget outline loop: draw the {@code colour} outline on every
	 * non-hidden widget carrying an item id in {@code ids}, minus any id in
	 * {@code skipIds} — the equipped-staff exclusion, where wearing the item already
	 * satisfies the requirement so it is never highlighted. A {@code quantity} of 0
	 * reads the widget's own stack size; a positive value forces it — the equipment
	 * arm pins 1 because worn items are not stacks.
	 */
	static void drawItemOutlines(Graphics2D graphics, ItemManager itemManager, Widget[] widgets,
		Set<Integer> ids, Color colour)
	{
		drawItemOutlines(graphics, itemManager, widgets, ids, null, 0, colour);
	}

	static void drawItemOutlines(Graphics2D graphics, ItemManager itemManager, Widget[] widgets,
		Set<Integer> ids, Set<Integer> skipIds, int quantity, Color colour)
	{
		if (widgets == null)
		{
			return;
		}
		for (Widget item : widgets)
		{
			if (item == null || item.isHidden() || item.getItemId() < 0
				|| !ids.contains(item.getItemId())
				|| (skipIds != null && skipIds.contains(item.getItemId())))
			{
				continue;
			}
			BufferedImage outline = itemManager.getItemOutline(item.getItemId(),
				quantity > 0 ? quantity : item.getItemQuantity(), colour);
			if (outline != null)
			{
				graphics.drawImage(outline, item.getBounds().x, item.getBounds().y, null);
			}
		}
	}
}
