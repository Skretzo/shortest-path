package shortestpath.overlay;

import com.google.inject.Inject;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.geom.Area;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.ui.overlay.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.presentation.PathAnnotator;
import shortestpath.settings.ConfigKey;
import shortestpath.settings.Settings;
import shortestpath.transport.Transport;
import shortestpath.widgets.WidgetGeometry;

public class DebugMapOverlay extends Overlay
{
	private static final Color COLOR_AVAILABLE = Color.WHITE;
	private static final Color COLOR_UNAVAILABLE = Color.ORANGE;

	private final Client client;
	private final Settings settings;
	private final WidgetGeometry geometry;
	private final PathAnnotator annotator;

	@Inject
	public DebugMapOverlay(Client client, Settings settings, WidgetGeometry geometry,
		PathAnnotator annotator)
	{
		this.client = client;
		this.settings = settings;
		this.geometry = geometry;
		this.annotator = annotator;
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_LOW - 0.01f);
		setLayer(OverlayLayer.MANUAL);
		drawAfterLayer(InterfaceID.Worldmap.MAP_CONTAINER);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if ((!settings.bool(ConfigKey.DRAW_COLLISION_MAP) && !settings.bool(ConfigKey.DRAW_TRANSPORTS))
			|| !settings.bool(ConfigKey.DRAW_MAP) || !geometry.worldMapOpen())
		{
			return null;
		}

		Rectangle worldMapRectangle = client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER).getBounds();
		Area worldMapClipArea = geometry.getWorldMapClipArea(worldMapRectangle);
		graphics.setClip(worldMapClipArea);

		if (settings.bool(ConfigKey.DRAW_COLLISION_MAP))
		{
			graphics.setColor(settings.get(ConfigKey.COLOUR_COLLISION_MAP));
			int mapWorldPoint = geometry.calculateMapPoint(worldMapRectangle.x, worldMapRectangle.y);
			int extentX = WorldPointUtil.unpackWorldX(mapWorldPoint);
			int extentY = WorldPointUtil.unpackWorldY(mapWorldPoint);
			int extentWidth = getWorldMapExtentWidth(worldMapRectangle);
			int extentHeight = getWorldMapExtentHeight(worldMapRectangle);
			final CollisionMap map = annotator.getMap();
			final int z = client.getTopLevelWorldView().getPlane();
			for (int x = extentX; x < (extentX + extentWidth + 1); x++)
			{
				for (int y = extentY - extentHeight; y < (extentY + 1); y++)
				{
					if (map.isBlocked(x, y, z))
					{
						fillTile(graphics, WorldPointUtil.packWorldPoint(x, y, z));
					}
				}
			}
		}

		if (settings.bool(ConfigKey.DRAW_TRANSPORTS))
		{
			DebugTransports.forEachDisplayTransport(annotator, new DebugTransports.TransportVisitor()
			{
				private Point mapA;

				@Override
				public boolean beginOrigin(int origin)
				{
					mapA = geometry.mapWorldPointToGraphicsPoint(origin);
					return mapA != null && worldMapClipArea.contains(mapA.getX(), mapA.getY());
				}

				@Override
				public void visit(int origin, Transport b, boolean isAvailable)
				{
					Point mapB = geometry.mapWorldPointToGraphicsPoint(b.getDestination());
					if (mapB == null || !worldMapClipArea.contains(mapB.getX(), mapB.getY()))
					{
						return;
					}

					graphics.setColor(isAvailable ? COLOR_AVAILABLE : COLOR_UNAVAILABLE);
					graphics.drawLine(mapA.getX(), mapA.getY(), mapB.getX(), mapB.getY());
				}
			});
		}

		return null;
	}

	private void fillTile(Graphics2D graphics, int point)
	{
		Point start = geometry.mapWorldPointToGraphicsPoint(point);
		Point end = geometry.mapWorldPointToGraphicsPoint(WorldPointUtil.dxdy(point, 1, -1));
		if (start != null && end != null)
		{
			int width = end.getX() - start.getX();
			int height = end.getY() - start.getY();
			graphics.fillRect(start.getX() - width / 2, start.getY() - height / 2, width, height);
		}
	}

	private int getWorldMapExtentWidth(Rectangle baseRectangle)
	{
		return (WorldPointUtil.unpackWorldX(
			geometry.calculateMapPoint(
				baseRectangle.x + baseRectangle.width,
				baseRectangle.y + baseRectangle.height))
			-
			WorldPointUtil.unpackWorldX(
				geometry.calculateMapPoint(
					baseRectangle.x,
					baseRectangle.y)));
	}

	private int getWorldMapExtentHeight(Rectangle baseRectangle)
	{
		return (WorldPointUtil.unpackWorldY(
			geometry.calculateMapPoint(
				baseRectangle.x,
				baseRectangle.y))
			-
			WorldPointUtil.unpackWorldY(
				geometry.calculateMapPoint(
					baseRectangle.x + baseRectangle.width,
					baseRectangle.y + baseRectangle.height)));
	}
}
