package shortestpath.overlay;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.*;
import javax.inject.Inject;
import lombok.RequiredArgsConstructor;
import net.runelite.api.Client;
import net.runelite.api.gameval.*;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.*;
import shortestpath.Util;
import shortestpath.presentation.*;
import shortestpath.scheduler.PathScheduler;
import shortestpath.settings.*;
import shortestpath.transport.*;

/**
 * Highlights what the displayed route needs next on the open interfaces: the spell or master
 * scroll book page to click, the items to use from the inventory or equipment, and the items to
 * take out of the bank.
 */
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class HighlightOverlay extends Overlay
{
	// The bank's own tabs are 0 to 9. BANK_CURRENTTAB holds a larger value while potion storage
	// (RuneLite's PotionStorage.BANKTAB_POTIONSTORE, 15) covers the item area.
	private static final int MAX_BANK_TAB = 9;

	/**
	 * The name of the Lunar spell, and the display-info prefix of the rows
	 * {@code scripts/generate_spellbook_swap_spells.py} derives from it.
	 */
	private static final String SPELLBOOK_SWAP = "Spellbook Swap";

	/** Transport display info to the widget the player clicks for it: a spell, or a page of the master scroll book. */
	private static final Map<String, Integer> WIDGET_IDS = new HashMap<>();

	static
	{
		try
		{
			Util.each("/spell-widget-ids.tsv", (line, c) -> WIDGET_IDS.put(c[0], Integer.valueOf(c[1])));
		}
		catch (Exception e)
		{
			throw new IllegalStateException("failed to load spell-widget-ids.tsv", e);
		}
	}

	private final Client client;
	private final ItemManager itemManager;
	private final Settings settings;
	private final PathScheduler scheduler;
	private final PathAnnotator annotator;
	private final RoutePlanner planner;

	{
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_LOW);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		boolean items = settings.bool(ConfigKey.HIGHLIGHT_INVENTORY_ITEMS);
		boolean spells = settings.bool(ConfigKey.HIGHLIGHT_SPELLBOOK_SPELLS);
		boolean bank = settings.bool(ConfigKey.HIGHLIGHT_BANK_PICKUP_ITEMS);
		if (!items && !spells && !bank)
		{
			return null;
		}
		RoutePlan plan = planner.planFor(scheduler.getActiveSearch());
		if ((items || spells) && !plan.path.isEmpty())
		{
			highlightNext(graphics, plan, items, spells);
		}
		// Last, as it narrows the clip. RuneLite resets it after each overlay.
		if (bank && plan.bankStop != null)
		{
			highlightBankItems(graphics, plan.bankStop.bankItemIds);
		}
		return null;
	}

	/** The next transport's spell, scroll and items, and a staff the fairy rings ahead need. */
	private void highlightNext(Graphics2D graphics, RoutePlan plan, boolean items, boolean spells)
	{
		int progress = OverlayDrawing.progress(client, settings, plan);
		Set<Integer> itemIds = new HashSet<>();
		for (Transport transport : plan.nextTransports(progress))
		{
			TransportType type = transport.getType();
			String displayInfo = transport.getDisplayInfo();
			if (spells && (type == TransportType.TELEPORTATION_SPELL || type == TransportType.TELEPORTATION_SPELL_HOME))
			{
				// A swapped spell is cast after Spellbook Swap, so the swap is
				// the spell to click; the route recalculates onto the swapped-to
				// spell once the spellbook changes.
				boxWidget(graphics, InterfaceID.MagicSpellbook.SPELLLAYER,
					displayInfo != null && displayInfo.startsWith(SPELLBOOK_SWAP + " (") ? SPELLBOOK_SWAP : displayInfo, 0);
			}
			if (items && type == TransportType.TELEPORTATION_ITEM)
			{
				boxWidget(graphics, InterfaceID.Bookofscrolls.CONTENTS, displayInfo, 2);
			}
			if (type != null && type.isItemTeleport() || type == TransportType.TELEPORTATION_BOX
				|| type == TransportType.FAIRY_RING || type == TransportType.QUETZAL_WHISTLE)
			{
				RoutePlanner.addRequirementIds(transport.getItemRequirements(), itemIds);
			}
		}

		// A carried staff satisfies the ring wherever it is, so surface it
		// while a staff-requiring ring remains ahead — not only while
		// standing on the ring edge. The ids ride the ring's own injected
		// requirement; nothing is derived here.
		if (progress >= 0 && plan.lastFairyRingIndex >= progress)
		{
			itemIds.addAll(plan.fairyRingItemIds);
		}
		if (!items || itemIds.isEmpty())
		{
			return;
		}

		outlineItems(graphics, visible(InterfaceID.Inventory.ITEMS), itemIds, Set.of(), 0);
		// Equipped items are rendered by child item widgets of the static slot
		// components; the slot widgets themselves never carry an item id. The
		// fairy-staff ids are the skip set — wearing one already satisfies the
		// ring, so it needs no outline — and equipment outlines pin quantity 1
		// because worn items are not stacks. The slots' ids are consecutive.
		for (int slot = InterfaceID.Wornitems.SLOT0; slot <= InterfaceID.Wornitems.SLOT13; slot++)
		{
			outlineItems(graphics, visible(slot), itemIds, plan.fairyRingItemIds, 1);
		}
	}

	/** The route has one bank stop, so whichever bank is open, take out what that stop needs. */
	private void highlightBankItems(Graphics2D graphics, Set<Integer> itemIds)
	{
		Widget bank = visible(InterfaceID.Bankmain.ITEMS);
		// Outlines drawn on another panel's list would be misplaced
		if (bank != null && annotator.isBankOpen() && client.getVarbitValue(VarbitID.BANK_CURRENTTAB) <= MAX_BANK_TAB
			&& !itemIds.isEmpty())
		{
			// Items scrolled out of view keep their positions above or below the visible item area,
			// so only that area is drawn on.
			graphics.clip(bank.getBounds());
			outlineItems(graphics, bank, itemIds, Set.of(), 0);
		}
	}

	private Widget visible(int widgetId)
	{
		Widget widget = client.getWidget(widgetId);
		return widget == null || widget.isHidden() ? null : widget;
	}

	/** Boxes the widget named {@code displayInfo}, {@code margin} pixels outside its bounds, while {@code panelId} shows. */
	private void boxWidget(Graphics2D graphics, int panelId, String displayInfo, int margin)
	{
		Integer widgetId = WIDGET_IDS.get(displayInfo);
		Widget widget = widgetId == null || visible(panelId) == null ? null : visible(widgetId);
		if (widget == null)
		{
			return;
		}
		Rectangle bounds = widget.getBounds();
		bounds.grow(margin, margin);
		Stroke oldStroke = graphics.getStroke();
		graphics.setStroke(new BasicStroke(2));
		graphics.setColor(settings.get(ConfigKey.COLOUR_BANK_PICKUP_HIGHLIGHT));
		graphics.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1);
		graphics.setStroke(oldStroke);
	}

	/**
	 * Outlines every showing child of {@code container} whose item id is in {@code ids} but not in
	 * {@code skipIds}, at {@code quantity}, or at its own stack size when that is 0.
	 */
	private void outlineItems(Graphics2D graphics, Widget container, Set<Integer> ids, Set<Integer> skipIds, int quantity)
	{
		Widget[] items = container == null ? null : container.getChildren();
		if (items == null)
		{
			return;
		}
		for (Widget item : items)
		{
			if (item == null || item.isHidden() || !ids.contains(item.getItemId()) || skipIds.contains(item.getItemId()))
			{
				continue;
			}
			BufferedImage outline = itemManager.getItemOutline(item.getItemId(),
				quantity > 0 ? quantity : item.getItemQuantity(), settings.get(ConfigKey.COLOUR_BANK_PICKUP_HIGHLIGHT));
			if (outline != null)
			{
				graphics.drawImage(outline, item.getBounds().x, item.getBounds().y, null);
			}
		}
	}
}
