package shortestpath.overlay;

import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.List;
import javax.inject.Inject;
import lombok.RequiredArgsConstructor;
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
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class WorldMapCanvas
{
	private static final int TOOLTIP_OFFSET_HEIGHT = 25;
	private static final int TOOLTIP_OFFSET_WIDTH = 15;

	private final Client client;
	private final WidgetGeometry geometry;

	/** The map's bounds on the canvas, or null when the world map is closed. */
	public Rectangle bounds()
	{
		Widget map = client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER);
		return map == null ? null : map.getBounds();
	}

	/** The canvas x of a tile's centre, or {@link Integer#MIN_VALUE} when the map is closed. */
	public int x(int point)
	{
		return geometry.mapWorldPointToGraphicsPointX(geometry.drawnMapPoint(point));
	}

	/** The canvas y of a tile's centre, or {@link Integer#MIN_VALUE} when the map is closed. */
	public int y(int point)
	{
		return geometry.mapWorldPointToGraphicsPointY(geometry.drawnMapPoint(point));
	}

	/** Where the map draws a tile's centre, or null when the map is closed. */
	public Point point(int point)
	{
		return geometry.mapWorldPointToGraphicsPoint(geometry.drawnMapPoint(point));
	}

	/** The square a tile covers on the map, or null when the map is closed. */
	public Rectangle tileRect(int point)
	{
		// Offset where the map draws the tile, so the square never spans two drawn areas
		point = geometry.drawnMapPoint(point);
		int offsetPoint = WorldPointUtil.dxdy(point, 1, -1);
		Point start = geometry.mapWorldPointToGraphicsPoint(point);
		Point end = geometry.mapWorldPointToGraphicsPoint(offsetPoint);
		if (start == null || end == null)
		{
			return null;
		}
		int width = end.getX() - start.getX();
		int height = end.getY() - start.getY();
		return new Rectangle(start.getX() - width / 2, start.getY() - height / 2, width, height);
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
		int rowHeight = fm.getHeight();
		int rowWidth = 0;
		for (String row : rows)
		{
			rowWidth = Math.max(rowWidth, fm.stringWidth(row));
		}
		int height = rowHeight * rows.size() + 2;
		int width = rowWidth + 4;
		x = Math.min(x + TOOLTIP_OFFSET_WIDTH, bounds.x + bounds.width - width);
		if (y + height > bounds.y + bounds.height)
		{
			y -= height;
		}
		y += TOOLTIP_OFFSET_HEIGHT;

		graphics.setColor(JagexColors.TOOLTIP_BACKGROUND);
		graphics.fillRect(x - 2, y - 1, width, height);
		graphics.setColor(JagexColors.TOOLTIP_BORDER);
		graphics.drawRect(x - 2, y - 1, width, height);
		graphics.setColor(JagexColors.TOOLTIP_TEXT);
		for (String row : rows)
		{
			y += rowHeight;
			graphics.drawString(row, x, y - 2);
		}
	}
}
