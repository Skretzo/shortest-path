package shortestpath.overlay;

import shortestpath.settings.ConfigKey;
import com.google.inject.Inject;
import java.awt.*;
import java.util.*;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;
import shortestpath.presentation.PathAnnotator;
import shortestpath.presentation.RoutePlan;
import shortestpath.presentation.RoutePlanner;
import shortestpath.scheduler.PathScheduler;
import shortestpath.transport.*;
import shortestpath.requirement.model.*;
import shortestpath.settings.Settings;

public class InventoryHighlightOverlay extends AbstractHighlightOverlay
{
	private static final int[] EQUIPMENT_SLOT_WIDGET_IDS = {
		InterfaceID.Wornitems.SLOT0,
		InterfaceID.Wornitems.SLOT1,
		InterfaceID.Wornitems.SLOT2,
		InterfaceID.Wornitems.SLOT3,
		InterfaceID.Wornitems.SLOT4,
		InterfaceID.Wornitems.SLOT5,
		InterfaceID.Wornitems.SLOT7,
		InterfaceID.Wornitems.SLOT9,
		InterfaceID.Wornitems.SLOT10,
		InterfaceID.Wornitems.SLOT12,
		InterfaceID.Wornitems.SLOT13,
	};

	private final ItemManager itemManager;
	@Inject
	public InventoryHighlightOverlay(Client client, ItemManager itemManager, Settings settings,
		PathScheduler scheduler, PathAnnotator annotator, RoutePlanner planner)
	{
		super(client, scheduler, annotator, planner, settings);
		this.itemManager = itemManager;
	}

	@Override
	protected boolean enabled()
	{
		return settings.bool(ConfigKey.HIGHLIGHT_INVENTORY_ITEMS);
	}

	@Override
	protected Dimension drawHighlights(Graphics2D graphics, RoutePlan plan)
	{
		int progress = OverlayDrawing.progress(client, settings, plan);
		RoutePlan.Hint next = plan.nextHint(progress);
		Set<Transport> transports = next == null ? Set.of() : next.transports;
		Set<Integer> itemsToHighlight = new HashSet<>();

		for (Transport transport : transports)
		{
			TransportType type = transport.getType();
			if (!(type != null && type.isItemTeleport())
				&& !TransportType.TELEPORTATION_BOX.equals(type)
				&& !TransportType.FAIRY_RING.equals(type)
				&& !TransportType.QUETZAL_WHISTLE.equals(type))
			{
				continue;
			}
			RoutePlanner.addRequirementIds(transport.getItemRequirements(), itemsToHighlight);
		}

		// A carried staff satisfies the ring wherever it is, so surface it
		// while a staff-requiring ring remains ahead — not only while
		// standing on the ring edge. The ids ride the ring's own injected
		// requirement; nothing is derived here.
		if (progress >= 0 && plan.lastFairyRingIndex >= progress)
		{
			itemsToHighlight.addAll(plan.fairyRingItemIds);
		}

		if (itemsToHighlight.isEmpty())
		{
			return null;
		}

		Color highlight = settings.get(ConfigKey.COLOUR_BANK_PICKUP_HIGHLIGHT);

		// Highlight matching items in the inventory
		Widget inventoryContainer = client.getWidget(InterfaceID.Inventory.ITEMS);
		if (inventoryContainer != null && !inventoryContainer.isHidden())
		{
			drawItemOutlines(graphics, itemManager, inventoryContainer.getChildren(),
				itemsToHighlight, highlight);
		}

		// Highlight matching items in the equipment tab. Equipped items are
		// rendered by child item widgets of the static slot components; the slot
		// widgets themselves never carry an item id. The fairy-staff ids are
		// the skip set — wearing one already satisfies the ring, so it needs
		// no outline — and equipment outlines pin quantity 1 because worn
		// items are not stacks.
		for (int slotWidgetId : EQUIPMENT_SLOT_WIDGET_IDS)
		{
			Widget slot = client.getWidget(slotWidgetId);
			if (slot == null || slot.isHidden())
			{
				continue;
			}
			drawItemOutlines(graphics, itemManager, slot.getChildren(), itemsToHighlight,
				plan.fairyRingItemIds, 1, highlight);
		}

		return null;
	}
}
