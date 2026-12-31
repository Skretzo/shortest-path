package shortestpath.overlay;

import shortestpath.settings.*;
import java.awt.*;
import java.util.List;
import javax.inject.Inject;
import lombok.RequiredArgsConstructor;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.ui.overlay.*;
import shortestpath.*;
import shortestpath.pathfinder.*;
import shortestpath.scheduler.*;
import shortestpath.settings.Settings;
import shortestpath.widgets.WidgetGeometry;

@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PathMapOverlay extends Overlay
{
	/** Dashes a teleport or transport jump. */
	private static final Stroke JUMP_STROKE = new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 0, new float[]{9}, 0);

	private final Client client;
	private final WorldMapCanvas canvas;
	private final Settings settings;
	private final PathRenderState renderState;
	private final PathScheduler scheduler;
	private final WidgetGeometry geometry;

	{
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_LOW);
		setLayer(OverlayLayer.MANUAL);
		drawAfterLayer(InterfaceID.Worldmap.MAP_CONTAINER);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		Rectangle bounds = canvas.bounds();
		ActiveSearch search = scheduler.getActiveSearch();
		if (!settings.bool(ConfigKey.DRAW_MAP) || bounds == null || search == null)
		{
			return null;
		}
		graphics.setClip(geometry.getWorldMapClipArea(bounds));

		Color colour = renderState.getPathColor();
		List<PathStep> path = search.getPath();
		// A route's sailing legs are a line along each heading the boat holds, with a small square at the end of each
		// move; the walking style skips them
		Color sailingColour = renderState.getSailingPathColor();
		for (int i = 1; i < path.size(); i++)
		{
			if (PathStep.sailedInto(path, i))
			{
				graphics.setColor(sailingColour);
				drawLine(graphics, path.get(i - 1), path.get(i), new BasicStroke(2), false);
				drawSmallSquareOnMap(graphics, path.get(i).getPackedPosition());
			}
		}
		if (settings.get(ConfigKey.PATH_STYLE) == TileStyle.ARROW_LINE)
		{
			graphics.setColor(colour);
			// Each walking run between sailing legs on its own, so no arrow crosses a leg
			int runStart = 0;
			for (int i = 1; i <= path.size(); i++)
			{
				if (i == path.size() || PathStep.sailedInto(path, i))
				{
					drawArrowPath(graphics, path.subList(runStart, i));
					runStart = i;
				}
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
				if (i > 0 && distance(path, i) > 1)
				{
					drawLine(graphics, path.get(i - 1), path.get(i), JUMP_STROKE, false);
				}
				drawOnMap(graphics, path.get(i).getPackedPosition());
			}
		}
		OverlayDrawing.forEachUnreachedTarget(search, path, target ->
		{
			graphics.setColor(settings.get(ConfigKey.COLOUR_PATH_CALCULATING));
			drawOnMap(graphics, target);
		});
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
		Stroke walkStroke = new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
		for (int from = 0, to; from < path.size() - 1; from = to)
		{
			to = from + 1;
			boolean jump = distance(path, to) > 1;
			// Extend the straight walking run while the direction stays the same.
			while (!jump && to < path.size() - 1 && distance(path, to + 1) <= 1 && !OverlayDrawing.isTurn(path, to))
			{
				to++;
			}
			drawLine(graphics, path.get(from), path.get(to), jump ? JUMP_STROKE : walkStroke, true);
		}
	}

	/** How far the path moves into step {@code index}. */
	private static int distance(List<PathStep> path, int index)
	{
		return WorldPointUtil.distanceBetween(path.get(index).getPackedPosition(), path.get(index - 1).getPackedPosition());
	}

	private void drawLine(Graphics2D graphics, PathStep from, PathStep to, Stroke stroke, boolean arrow)
	{
		Point p1 = canvas.point(from.getPackedPosition());
		Point p2 = canvas.point(to.getPackedPosition());
		if (p1 == null || p2 == null)
		{
			return;
		}
		graphics.setStroke(stroke);
		graphics.drawLine(p1.getX(), p1.getY(), p2.getX(), p2.getY());
		// Skip the head on segments too short to fit it (e.g. zoomed far out).
		if (arrow && Math.hypot(p2.getX() - p1.getX(), p2.getY() - p1.getY()) >= 10)
		{
			ArrowHead.draw(graphics, p1.getX(), p1.getY(), p2.getX(), p2.getY(), 7);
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

	private void drawOnMap(Graphics2D graphics, int point)
	{
		Rectangle tile = canvas.tileRect(point);
		if (tile == null)
		{
			return;
		}
		if (canvas.isHovered(point, client.getMouseCanvasPosition()))
		{
			graphics.setColor(graphics.getColor().darker());
		}
		graphics.fillRect(tile.x, tile.y, tile.width, tile.height);
	}
}
