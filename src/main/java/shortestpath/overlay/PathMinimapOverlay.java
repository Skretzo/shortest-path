package shortestpath.overlay;

import shortestpath.settings.*;
import com.google.inject.Inject;

import java.awt.*;

import net.runelite.api.*;
import net.runelite.api.Point;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.*;
import shortestpath.scheduler.*;
import shortestpath.widgets.WidgetGeometry;

public class PathMinimapOverlay extends Overlay
{
	// Tiles from the player beyond which nothing shows on the minimap, however far it is zoomed out
	private static final int OFF_MINIMAP = 64;

	private final Client client;
	private final Settings settings;
	private final PathRenderState renderState;
	private final PathScheduler scheduler;
	private final WidgetGeometry geometry;

	@Inject
	private PathMinimapOverlay(Client client, Settings settings, PathRenderState renderState,
		PathScheduler scheduler, WidgetGeometry geometry)
	{
		this.client = client;
		this.settings = settings;
		this.renderState = renderState;
		this.scheduler = scheduler;
		this.geometry = geometry;
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_LOW);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	public static void renderMinimapRect(Client client, Graphics2D graphics, Point center, Color color)
	{
		double angle = client.getCameraYawTarget() * Perspective.UNIT14;
		double tileSize = client.getMinimapZoom();
		int x = (int) Math.round(center.getX() - tileSize / 2);
		int y = (int) Math.round(center.getY() - tileSize / 2);
		int width = (int) Math.round(tileSize);
		int height = (int) Math.round(tileSize);
		graphics.setColor(color);
		graphics.rotate(angle, center.getX(), center.getY());
		graphics.fillRect(x, y, width, height);
		graphics.rotate(-angle, center.getX(), center.getY());
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		ActiveSearch search = scheduler.getActiveSearch();
		if (!settings.bool(ConfigKey.DRAW_MINIMAP) || search == null)
		{
			return null;
		}

		Shape minimapClipArea = geometry.getMinimapClipArea();
		if (minimapClipArea == null)
		{
			return null;
		}
		else
		{
			graphics.setClip(minimapClipArea);
		}
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);

		java.util.List<PathStep> pathPoints = search.getPath();
		Color walkingColor = renderState.getPathColor();
		Color sailingColor = renderState.getSailingPathColor();
		int plane = client.getTopLevelWorldView().getPlane();
		Player player = client.getLocalPlayer();
		WorldPoint here = player == null ? null : player.getWorldLocation();
		for (int i = 0; i < pathPoints.size(); i++)
		{
			int pathPoint = pathPoints.get(i).getPackedPosition();
			if (WorldPointUtil.unpackWorldPlane(pathPoint) != plane)
			{
				continue;
			}
			if (!PathStep.sailedInto(pathPoints, i))
			{
				drawOnMinimap(graphics, pathPoint, pathPoints.get(i).isSailing() ? sailingColor : walkingColor);
				continue;
			}
			// A sailing leg has a point a few tiles apart at the end of each move: every tile between, as a walk is drawn
			int from = pathPoints.get(i - 1).getPackedPosition();
			int fx = WorldPointUtil.unpackWorldX(from), fy = WorldPointUtil.unpackWorldY(from);
			int dx = WorldPointUtil.unpackWorldX(pathPoint) - fx, dy = WorldPointUtil.unpackWorldY(pathPoint) - fy;
			// Far off the minimap, a move's tiles would only be projected to be thrown away
			if (here != null && (here.getX() < Math.min(fx, fx + dx) - OFF_MINIMAP || here.getX() > Math.max(fx, fx + dx) + OFF_MINIMAP
				|| here.getY() < Math.min(fy, fy + dy) - OFF_MINIMAP || here.getY() > Math.max(fy, fy + dy) + OFF_MINIMAP))
			{
				continue;
			}
			int steps = Math.max(Math.abs(dx), Math.abs(dy));
			for (int s = 1; s <= steps; s++)
			{
				drawOnMinimap(graphics, WorldPointUtil.packWorldPoint(fx + Math.round(dx * s / (float) steps),
					fy + Math.round(dy * s / (float) steps), plane), sailingColor);
			}
		}
		OverlayDrawing.forEachUnreachedTarget(search, pathPoints,
			target -> drawOnMinimap(graphics, target, settings.get(ConfigKey.COLOUR_PATH_CALCULATING)));

		return null;
	}

	private void drawOnMinimap(Graphics2D graphics, int location, Color color)
	{
		ProjectedTiles.eachProjectedTile(client, location, null,
			lp -> Perspective.localToMinimap(client, lp), posOnMinimap ->
			{
				renderMinimapRect(client, graphics, posOnMinimap, color);
				return false;
			});
	}
}
