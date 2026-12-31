package shortestpath.overlay;

import java.util.List;
import javax.inject.Inject;
import net.runelite.client.ui.overlay.*;

/**
 * The plugin's overlay set as one composite, so registration and removal each have a single
 * owner. Register order is render order.
 *
 * <p>This package is a leaf: nothing here may reference the plugin type.
 */
public final class PluginOverlays
{
	private final List<Overlay> overlays;

	@Inject
	PluginOverlays(PathTileOverlay tiles, PathMinimapOverlay minimap, PathMapOverlay map,
		PathMapTooltipOverlay mapTooltip, HighlightOverlay highlights)
	{
		overlays = List.of(tiles, minimap, map, mapTooltip, highlights);
	}

	public void register(OverlayManager overlayManager)
	{
		overlays.forEach(overlayManager::add);
	}

	public void unregister(OverlayManager overlayManager)
	{
		overlays.forEach(overlayManager::remove);
	}
}
