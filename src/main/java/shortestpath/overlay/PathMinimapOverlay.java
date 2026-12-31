package shortestpath.overlay;

import shortestpath.settings.*;

import java.awt.*;
import java.util.List;
import javax.inject.Inject;
import lombok.RequiredArgsConstructor;

import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.*;
import shortestpath.scheduler.*;
import shortestpath.widgets.WidgetGeometry;

@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PathMinimapOverlay extends Overlay
{
	// Tiles from the player beyond which nothing shows on the minimap, however far it is zoomed out
	private static final int OFF_MINIMAP = 64;

	private final Client client;
	private final Settings settings;
	private final PathRenderState renderState;
	private final PathScheduler scheduler;
	private final WidgetGeometry geometry;

	{
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_LOW);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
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
		graphics.setClip(minimapClipArea);
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);

		List<PathStep> pathPoints = search.getPath();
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
			if (here != null && (offMinimap(here.getX(), fx, dx) || offMinimap(here.getY(), fy, dy)))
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
				double angle = client.getCameraYawTarget() * Perspective.UNIT14;
				double size = client.getMinimapZoom();
				int width = (int) Math.round(size);
				graphics.setColor(color);
				graphics.rotate(angle, posOnMinimap.getX(), posOnMinimap.getY());
				graphics.fillRect((int) Math.round(posOnMinimap.getX() - size / 2),
					(int) Math.round(posOnMinimap.getY() - size / 2), width, width);
				graphics.rotate(-angle, posOnMinimap.getX(), posOnMinimap.getY());
				return false;
			});
	}

	private static boolean offMinimap(int player, int from, int move)
	{
		return player < Math.min(from, from + move) - OFF_MINIMAP || player > Math.max(from, from + move) + OFF_MINIMAP;
	}
}
