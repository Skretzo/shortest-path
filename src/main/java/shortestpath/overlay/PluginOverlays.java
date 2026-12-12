package shortestpath.overlay;

import net.runelite.client.ui.overlay.OverlayManager;

/**
 * The plugin's overlay set as one composite: the shell keeps the nine
 * overlay references injected but delegates every lifecycle call here, so
 * registration and removal each have a single owner. Register
 * order is render order, so the field order below mirrors the order the
 * plugin used to add them in.
 *
 * <p>This package is a leaf: nothing here may reference the plugin type.
 */
public final class PluginOverlays
{
	private final PathTileOverlay pathOverlay;
	private final PathMinimapOverlay pathMinimapOverlay;
	private final PathMapOverlay pathMapOverlay;
	private final PathMapTooltipOverlay pathMapTooltipOverlay;
	private final BankItemHighlightOverlay bankItemHighlightOverlay;
	private final SpellbookHighlightOverlay spellbookHighlightOverlay;
	private final InventoryHighlightOverlay inventoryHighlightOverlay;
	private final ScrollBookHighlightOverlay scrollBookHighlightOverlay;
	private final MinigameTeleportHighlightOverlay minigameTeleportHighlightOverlay;

	public PluginOverlays(
		PathTileOverlay pathOverlay,
		PathMinimapOverlay pathMinimapOverlay,
		PathMapOverlay pathMapOverlay,
		PathMapTooltipOverlay pathMapTooltipOverlay,
		BankItemHighlightOverlay bankItemHighlightOverlay,
		SpellbookHighlightOverlay spellbookHighlightOverlay,
		InventoryHighlightOverlay inventoryHighlightOverlay,
		ScrollBookHighlightOverlay scrollBookHighlightOverlay,
		MinigameTeleportHighlightOverlay minigameTeleportHighlightOverlay)
	{
		this.pathOverlay = pathOverlay;
		this.pathMinimapOverlay = pathMinimapOverlay;
		this.pathMapOverlay = pathMapOverlay;
		this.pathMapTooltipOverlay = pathMapTooltipOverlay;
		this.bankItemHighlightOverlay = bankItemHighlightOverlay;
		this.spellbookHighlightOverlay = spellbookHighlightOverlay;
		this.inventoryHighlightOverlay = inventoryHighlightOverlay;
		this.scrollBookHighlightOverlay = scrollBookHighlightOverlay;
		this.minigameTeleportHighlightOverlay = minigameTeleportHighlightOverlay;
	}

	public void register(OverlayManager overlayManager)
	{
		overlayManager.add(pathOverlay);
		overlayManager.add(pathMinimapOverlay);
		overlayManager.add(pathMapOverlay);
		overlayManager.add(pathMapTooltipOverlay);
		overlayManager.add(bankItemHighlightOverlay);
		overlayManager.add(spellbookHighlightOverlay);
		overlayManager.add(inventoryHighlightOverlay);
		overlayManager.add(scrollBookHighlightOverlay);
		overlayManager.add(minigameTeleportHighlightOverlay);
	}

	public void unregister(OverlayManager overlayManager)
	{
		overlayManager.remove(pathOverlay);
		overlayManager.remove(pathMinimapOverlay);
		overlayManager.remove(pathMapOverlay);
		overlayManager.remove(pathMapTooltipOverlay);
		overlayManager.remove(bankItemHighlightOverlay);
		overlayManager.remove(spellbookHighlightOverlay);
		overlayManager.remove(inventoryHighlightOverlay);
		overlayManager.remove(scrollBookHighlightOverlay);
		overlayManager.remove(minigameTeleportHighlightOverlay);
	}
}
