package shortestpath.overlay;

import shortestpath.settings.ConfigKey;
import com.google.inject.Inject;
import java.awt.*;
import net.runelite.api.Client;
import net.runelite.api.gameval.*;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;

import shortestpath.pathfinder.*;
import shortestpath.presentation.*;
import shortestpath.scheduler.PathScheduler;
import shortestpath.settings.Settings;

public class BankItemHighlightOverlay extends AbstractHighlightOverlay
{
	// The bank's own tabs are 0 to 9. BANK_CURRENTTAB holds a larger value while potion storage
	// (RuneLite's PotionStorage.BANKTAB_POTIONSTORE, 15) covers the item area.
	private static final int MAX_BANK_TAB = 9;

	private final ItemManager itemManager;
	// extraGatesPass() fetches the container; drawHighlights reads it in the
	// same render pass, keeping the widget lookup once per frame.
	private Widget bankContainer;

	@Inject
	public BankItemHighlightOverlay(Client client, ItemManager itemManager, Settings settings,
		PathScheduler scheduler, PathAnnotator annotator, RoutePlanner planner)
	{
		super(client, scheduler, annotator, planner, settings);
		this.itemManager = itemManager;
	}

	@Override
	protected boolean enabled()
	{
		return settings.bool(ConfigKey.HIGHLIGHT_BANK_PICKUP_ITEMS);
	}

	@Override
	protected boolean extraGatesPass()
	{
		bankContainer = client.getWidget(InterfaceID.Bankmain.ITEMS);
		if (bankContainer == null || bankContainer.isHidden())
		{
			return false;
		}

		if (!annotator.isBankOpen())
		{
			return false;
		}

		// Outlines drawn on another panel's list would be misplaced
		if (client.getVarbitValue(VarbitID.BANK_CURRENTTAB) > MAX_BANK_TAB)
		{
			return false;
		}

		return true;
	}

	@Override
	protected Dimension drawHighlights(Graphics2D graphics, RoutePlan plan)
	{
		// The route has one bank stop, so whichever bank is open, take out what that stop needs
		RoutePlan.BankStop stop = plan.bankStop;
		if (stop == null || stop.bankItemIds.isEmpty())
		{
			return null;
		}

		Color highlight = settings.get(ConfigKey.COLOUR_BANK_PICKUP_HIGHLIGHT);
		// Items scrolled out of view keep their positions above or below the visible item area,
		// so only that area is drawn on. RuneLite resets the clip after each overlay.
		graphics.clip(bankContainer.getBounds());
		drawItemOutlines(graphics, itemManager, bankContainer.getChildren(), stop.bankItemIds, highlight);
		return null;
	}
}
