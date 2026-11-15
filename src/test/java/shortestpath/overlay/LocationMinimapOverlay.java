package shortestpath.overlay;

import com.google.inject.Inject;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.client.ui.overlay.*;
import shortestpath.WorldPointUtil;
import shortestpath.debug.DebugConfig;
import shortestpath.debug.DebugLayer;
import shortestpath.widgets.WidgetGeometry;

public class LocationMinimapOverlay extends Overlay
{
	private final Client client;
	private final DebugConfig config;
	private final WidgetGeometry geometry;

	private volatile int[] points = new int[0];

	@Inject
	LocationMinimapOverlay(Client client, DebugConfig config, WidgetGeometry geometry)
	{
		this.client = client;
		this.config = config;
		this.geometry = geometry;
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_DEFAULT);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	public void setPoints(int[] points)
	{
		this.points = points;
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.debugLayers().contains(DebugLayer.LOCATIONS))
		{
			return null;
		}

		Shape clip = geometry.getMinimapClipArea();
		if (clip == null)
		{
			return null;
		}
		graphics.setClip(clip);
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
		int plane = client.getTopLevelWorldView().getPlane();
		for (int point : points)
		{
			ProjectedTiles.eachProjectedTile(client, point, mapped -> WorldPointUtil.unpackWorldPlane(mapped) == plane,
				local -> Perspective.localToMinimap(client, local), center ->
				{
					PathMinimapOverlay.renderMinimapRect(client, graphics, center, Color.CYAN, 1.5);
					return false;
				});
		}
		return null;
	}
}
