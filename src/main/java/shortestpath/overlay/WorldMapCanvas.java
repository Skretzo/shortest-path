package shortestpath.overlay;

import com.google.inject.Inject;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.geom.Area;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.JagexColors;
import shortestpath.widgets.WidgetGeometry;
import shortestpath.WorldPointUtil;

/**
 * Where world tiles land on the open world map, shared by the map overlays: tile squares, hover
 * tests, the visible extent, and the tooltip box drawn over the map.
 */
public class WorldMapCanvas
{
	private static final int TOOLTIP_OFFSET_HEIGHT = 25;
	private static final int TOOLTIP_OFFSET_WIDTH = 15;
	private static final int TOOLTIP_PADDING_HEIGHT = 1;
	private static final int TOOLTIP_PADDING_WIDTH = 2;
	private static final int TOOLTIP_TEXT_OFFSET_HEIGHT = -2;

	private final Client client;
	private final WidgetGeometry geometry;

	@Inject
	WorldMapCanvas(Client client, WidgetGeometry geometry)
	{
		this.client = client;
		this.geometry = geometry;
	}

	/** The map's bounds on the canvas, or null when the world map is closed. */
	public Rectangle bounds()
	{
		Widget map = client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER);
		return map == null ? null : map.getBounds();
	}

	/** The map's bounds less the overview and surface selector drawn over it. */
	public Area clipArea(Rectangle bounds)
	{
		final Widget overview = client.getWidget(InterfaceID.Worldmap.OVERVIEW_CONTAINER);
		final Widget surfaceSelector = client.getWidget(InterfaceID.Worldmap.MAPLIST_BOX_GRAPHIC0);

		Area clipArea = new Area(bounds);

		if (overview != null && !overview.isHidden())
		{
			clipArea.subtract(new Area(overview.getBounds()));
		}

		if (surfaceSelector != null && !surfaceSelector.isHidden())
		{
			clipArea.subtract(new Area(surfaceSelector.getBounds()));
		}

		return clipArea;
	}

	/** The canvas x of a tile's centre, or {@link Integer#MIN_VALUE} when the map is closed. */
	public int x(int point)
	{
		return geometry.mapWorldPointToGraphicsPointX(point);
	}

	/** The canvas y of a tile's centre, or {@link Integer#MIN_VALUE} when the map is closed. */
	public int y(int point)
	{
		return geometry.mapWorldPointToGraphicsPointY(point);
	}

	public float pixelsPerTile()
	{
		return client.getWorldMap().getWorldMapZoom();
	}

	/** The square a tile covers on the map, or null when the map is closed. */
	public Rectangle tileRect(int point)
	{
		int offsetPoint = WorldPointUtil.dxdy(point, 1, -1);
		int startX = geometry.mapWorldPointToGraphicsPointX(point);
		int startY = geometry.mapWorldPointToGraphicsPointY(point);
		int endX = geometry.mapWorldPointToGraphicsPointX(offsetPoint);
		int endY = geometry.mapWorldPointToGraphicsPointY(offsetPoint);
		if (startX == Integer.MIN_VALUE || startY == Integer.MIN_VALUE
			|| endX == Integer.MIN_VALUE || endY == Integer.MIN_VALUE)
		{
			return null;
		}
		int width = endX - startX;
		int height = endY - startY;
		return new Rectangle(startX - width / 2, startY - height / 2, width, height);
	}

	/** Whether the cursor is over the tile's square, edges included. */
	public boolean isHovered(int point, Point cursor)
	{
		Rectangle rect = tileRect(point);
		return rect != null && cursor != null
			&& cursor.getX() >= rect.x && cursor.getX() <= rect.x + rect.width
			&& cursor.getY() >= rect.y && cursor.getY() <= rect.y + rect.height;
	}

	/** Draws a game-style tooltip next to (x, y), kept inside the map's bounds. */
	public void drawTooltip(Graphics2D graphics, Rectangle bounds, int x, int y, List<String> rows)
	{
		graphics.setFont(FontManager.getRunescapeFont());
		FontMetrics fm = graphics.getFontMetrics();
		int tooltipHeight = fm.getHeight();
		int tooltipWidth = 0;
		for (String row : rows)
		{
			tooltipWidth = Math.max(tooltipWidth, fm.stringWidth(row));
		}
		int clippedHeight = tooltipHeight * rows.size() + TOOLTIP_PADDING_HEIGHT * 2;
		int clippedWidth = tooltipWidth + TOOLTIP_PADDING_WIDTH * 2;

		int rightBoundary = bounds.width + bounds.x;
		int bottomBoundary = bounds.height + bounds.y;

		int drawPointX = x + TOOLTIP_OFFSET_WIDTH;
		int drawPointY = y;
		if (drawPointX + clippedWidth > rightBoundary)
		{
			drawPointX = rightBoundary - clippedWidth;
		}
		if (drawPointY + clippedHeight > bottomBoundary)
		{
			drawPointY = y - clippedHeight;
		}
		drawPointY += TOOLTIP_OFFSET_HEIGHT;

		int tooltipRectX = drawPointX - TOOLTIP_PADDING_WIDTH;
		int tooltipRectY = drawPointY - TOOLTIP_PADDING_HEIGHT;

		graphics.setColor(JagexColors.TOOLTIP_BACKGROUND);
		graphics.fillRect(tooltipRectX, tooltipRectY, clippedWidth, clippedHeight);

		graphics.setColor(JagexColors.TOOLTIP_BORDER);
		graphics.drawRect(tooltipRectX, tooltipRectY, clippedWidth, clippedHeight);

		graphics.setColor(JagexColors.TOOLTIP_TEXT);
		for (int i = 0; i < rows.size(); i++)
		{
			graphics.drawString(rows.get(i), drawPointX, drawPointY + TOOLTIP_TEXT_OFFSET_HEIGHT + (i + 1) * tooltipHeight);
		}
	}
}
