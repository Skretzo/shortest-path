package shortestpath.overlay;

import shortestpath.settings.*;
import com.google.inject.Inject;
import java.awt.*;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.ui.overlay.*;
import shortestpath.*;
import shortestpath.pathfinder.*;
import shortestpath.scheduler.*;
import shortestpath.settings.Settings;
import shortestpath.widgets.WidgetGeometry;

public class PathMapOverlay extends Overlay
{
	private final Client client;
	private final WorldMapCanvas canvas;
	private final Settings settings;
	private final PathRenderState renderState;
	private final PathScheduler scheduler;
	private final WidgetGeometry geometry;

	@Inject
	private PathMapOverlay(Client client, Settings settings, PathRenderState renderState,
		PathScheduler scheduler, WidgetGeometry geometry, WorldMapCanvas canvas)
	{
		this.client = client;
		this.canvas = canvas;
		this.settings = settings;
		this.renderState = renderState;
		this.scheduler = scheduler;
		this.geometry = geometry;
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_LOW);
		setLayer(OverlayLayer.MANUAL);
		drawAfterLayer(InterfaceID.Worldmap.MAP_CONTAINER);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!settings.bool(ConfigKey.DRAW_MAP))
		{
			return null;
		}

		Rectangle worldMapRectangle = canvas.bounds();
		if (worldMapRectangle == null)
		{
			return null;
		}
		graphics.setClip(geometry.getWorldMapClipArea(worldMapRectangle));

		ActiveSearch search = scheduler.getActiveSearch();
		if (search != null)
		{
			Color colour = renderState.getPathColor();
			List<PathStep> path = search.getPath();
			Point cursorPos = client.getMouseCanvasPosition();
			// A route's sailing legs are a line along each heading the boat holds, with a small square at the end of each
			// move; the walking style skips them
			Color sailingColour = renderState.getSailingPathColor();
			for (int i = 1; i < path.size(); i++)
			{
				if (PathStep.sailedInto(path, i))
				{
					graphics.setColor(sailingColour);
					drawSolidLineOnMap(graphics, path.get(i - 1).getPackedPosition(), path.get(i).getPackedPosition());
					drawSmallSquareOnMap(graphics, path.get(i).getPackedPosition());
				}
			}
			if (TileStyle.ARROW_LINE.equals(settings.get(ConfigKey.PATH_STYLE)))
			{
				graphics.setColor(colour);
				// Each walking run between sailing legs on its own, so no arrow crosses a leg
				int runStart = 0;
				for (int i = 1; i <= path.size(); i++)
				{
					if (i < path.size() && !PathStep.sailedInto(path, i)) continue;
					if (i - 1 > runStart) drawArrowPath(graphics, path.subList(runStart, i));
					runStart = i;
				}
			}
			else
			{
				for (int i = 0; i < path.size(); i++)
				{
					if (path.get(i).isSailing())
					{
						continue;
					}
					graphics.setColor(colour);
					int point = path.get(i).getPackedPosition();
					int lastPoint = (i > 0) ? path.get(i - 1).getPackedPosition() : point;
					if (WorldPointUtil.distanceBetween(point, lastPoint) > 1)
					{
						drawJumpOnMap(graphics, lastPoint, point);
					}
					drawOnMap(graphics, point, true, cursorPos);
				}
			}
			OverlayDrawing.forEachUnreachedTarget(search, path, target ->
			{
				graphics.setColor(settings.get(ConfigKey.COLOUR_PATH_CALCULATING));
				drawOnMap(graphics, target, true, cursorPos);
			});
		}

		return null;
	}

	/**
	 * Draws the path as a directed polyline: consecutive same-direction walking steps are compressed
	 * into one straight segment, each segment ends in a small arrowhead showing travel direction, and
	 * teleport/transport jumps are dashed. (Arrowhead technique adapted from Quest Helper's
	 * DirectionArrow, see {@link ArrowHead}.)
	 */
	private void drawArrowPath(Graphics2D graphics, List<PathStep> path)
	{
		final Stroke walkStroke = new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
		final Stroke jumpStroke = new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 0, new float[]{9}, 0);

		int i = 0;
		while (i < path.size() - 1)
		{
			int from = path.get(i).getPackedPosition();
			int next = path.get(i + 1).getPackedPosition();

			if (WorldPointUtil.distanceBetween(from, next) > 1)
			{
				// Teleport/transport jump: dashed segment.
				drawMapSegment(graphics, from, next, jumpStroke);
				i++;
				continue;
			}

			// Extend the straight walking run while the direction stays the same.
			int dx = WorldPointUtil.unpackWorldX(next) - WorldPointUtil.unpackWorldX(from);
			int dy = WorldPointUtil.unpackWorldY(next) - WorldPointUtil.unpackWorldY(from);
			int j = i + 1;
			while (j < path.size() - 1)
			{
				int a = path.get(j).getPackedPosition();
				int b = path.get(j + 1).getPackedPosition();
				if (WorldPointUtil.distanceBetween(a, b) > 1
					|| WorldPointUtil.unpackWorldX(b) - WorldPointUtil.unpackWorldX(a) != dx
					|| WorldPointUtil.unpackWorldY(b) - WorldPointUtil.unpackWorldY(a) != dy)
				{
					break;
				}
				j++;
			}
			drawMapSegment(graphics, from, path.get(j).getPackedPosition(), walkStroke);
			i = j;
		}
	}

	private void drawMapSegment(Graphics2D graphics, int from, int to, Stroke stroke)
	{
		Point p1 = canvas.point(from);
		Point p2 = canvas.point(to);
		if (p1 == null || p2 == null)
		{
			return;
		}
		int x1 = p1.getX();
		int y1 = p1.getY();
		int x2 = p2.getX();
		int y2 = p2.getY();
		graphics.setStroke(stroke);
		graphics.drawLine(x1, y1, x2, y2);
		// Skip the head on segments too short to fit it (e.g. zoomed far out).
		if (Math.hypot(x2 - x1, y2 - y1) >= 10)
		{
			ArrowHead.draw(graphics, x1, y1, x2, y2, 7);
		}
	}

	private void drawSmallSquareOnMap(Graphics2D graphics, int point)
	{
		Rectangle tile = canvas.tileRect(point);
		if (tile == null)
		{
			return;
		}
		int size = Math.max(2, tile.width / 2);
		graphics.fillRect(tile.x + tile.width / 2 - size / 2, tile.y + tile.height / 2 - size / 2, size, size);
	}

	private void drawSolidLineOnMap(Graphics2D graphics, int from, int to)
	{
		drawLineOnMap(graphics, from, to, new BasicStroke(2));
	}

	private void drawJumpOnMap(Graphics2D graphics, int from, int to)
	{
		drawLineOnMap(graphics, from, to, new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 0, new float[]{9}, 0));
	}

	private void drawLineOnMap(Graphics2D graphics, int from, int to, Stroke stroke)
	{
		Point p1 = canvas.point(from);
		Point p2 = canvas.point(to);
		if (p1 == null || p2 == null)
		{
			return;
		}
		graphics.setStroke(stroke);
		graphics.drawLine(p1.getX(), p1.getY(), p2.getX(), p2.getY());
	}

	private void drawOnMap(Graphics2D graphics, int point, boolean checkHover, Point cursorPos)
	{
		Rectangle tile = canvas.tileRect(point);
		if (tile == null)
		{
			return;
		}
		if (checkHover && canvas.isHovered(point, cursorPos))
		{
			graphics.setColor(graphics.getColor().darker());
		}
		graphics.fillRect(tile.x, tile.y, tile.width, tile.height);
	}
}
