package shortestpath.overlay;

import shortestpath.settings.*;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;
import javax.inject.Inject;
import lombok.RequiredArgsConstructor;

import net.runelite.api.*;
import net.runelite.api.Point;
import net.runelite.api.coords.*;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.*;
import net.runelite.client.util.ColorUtil;
import shortestpath.*;
import shortestpath.pathfinder.*;
import shortestpath.poh.PohService;
import shortestpath.presentation.*;
import shortestpath.scheduler.*;

@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PathTileOverlay extends Overlay
{
	private static final int TRANSPORT_LABEL_GAP = 3;
	private static final long TRACER_STEP_MS = 200L;
	private static final int TRACER_WINDOW_TILES = 60;
	private static final int SPRITE_STRIDE = 10;
	private static final int SPRITE_ITEM_ID = ItemID.GAUNTLET_ESCAPE_CRYSTAL;
	private final Client client;
	private final ItemManager itemManager;
	private final Settings settings;
	private final PathRenderState renderState;
	private final PathScheduler scheduler;
	private final PathAnnotator annotator;
	private final RoutePlanner planner;
	private int playerTileLabelOffset = 0;

	{
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_LOW);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		// One volatile read per render pass: the search can be swapped mid-frame,
		// so every decision below keys off this single publication.
		ActiveSearch search = scheduler.getActiveSearch();
		playerTileLabelOffset = 0;

		if (settings.bool(ConfigKey.DRAW_TILES) && search != null && search.getPath() != null)
		{
			TileStyle style = settings.get(ConfigKey.PATH_STYLE);
			Color pathColor = renderState.getPathColor();
			Color color = halfAlpha(pathColor);

			List<PathStep> path = search.getPath();
			int end = path.size() - 1;
			// A route's sailing legs are lines along each heading the boat holds, drawn through the spot within each tile
			// where the boat sits; the walking style below skips them
			Color sailingColor = renderState.getSailingPathColor();
			for (int i = 1; i <= end; i++)
			{
				if (PathStep.sailedInto(path, i))
				{
					drawLine(graphics, path.get(i - 1), path.get(i), scheduler.getSailingPivotX(), scheduler.getSailingPivotY(),
						sailingColor, -1, false, search);
				}
			}
			if (style == TileStyle.LINES || style == TileStyle.ARROW_LINE || style == TileStyle.TRACER)
			{
				// The tracer's line is faint under the moving marker, so the full route stays readable
				// without looking identical to LINES.
				Color lineColor = style == TileStyle.TRACER ? halfAlpha(color) : color;
				int counter = 0;
				for (int i = 1; i <= end; i++)
				{
					if (!PathStep.sailedInto(path, i))
					{
						// Arrowheads only where they carry information: at direction changes and the end.
						drawLine(graphics, path.get(i - 1), path.get(i), 0, 0, lineColor, ++counter,
							style == TileStyle.ARROW_LINE && OverlayDrawing.isTurn(path, i), search);
					}
				}
				if (style == TileStyle.TRACER && end >= 0)
				{
					// One marker walks the path on a wall-clock phase — the overlay repaints
					// every frame, so no tick subscription is needed (the drawTeleportPulse idiom).
					// The window caps the walk to the slice near the player: over a full-length
					// path the marker sits off-screen most of the time on long routes.
					int index = (int) ((System.currentTimeMillis() / TRACER_STEP_MS) % Math.min(path.size(), TRACER_WINDOW_TILES));
					int tile = path.get(index).getPackedPosition();
					Point current = PohService.isInsidePoh(tile) ? null : ProjectedTiles.tileCenter(client, tile);
					if (current != null)
					{
						Color previousColour = graphics.getColor();
						graphics.setColor(pathColor);
						graphics.fillOval(current.getX() - 6, current.getY() - 6, 12, 12);
						drawArrowToNext(graphics, current, path, index, 10);
						graphics.setColor(previousColour);
					}
				}
			}
			else
			{
				// Markers are skipped inside the POH (no collision data, tiles render at wrong
				// positions); the index doubles as the tile counter.
				for (int i = 0; i <= end; i++)
				{
					int tile = path.get(i).getPackedPosition();
					if (path.get(i).isSailing() || PohService.isInsidePoh(tile))
					{
						continue;
					}
					if (style == TileStyle.TURN_MARKERS)
					{
						// Markers only where the route changes direction, plus both endpoints.
						if (i == 0 || OverlayDrawing.isTurn(path, i))
						{
							drawTile(graphics, tile, color, i, search);
							drawTurnMarkerGlyph(graphics, path, i);
						}
					}
					else if (style == TileStyle.SPRITE_MARKERS)
					{
						// Bounded stride — a sprite every SPRITE_STRIDE tiles plus the destination,
						// never one sprite per tile (per-tile sprite density is too heavy).
						if (i % SPRITE_STRIDE == 0 || i == end)
						{
							drawSprite(graphics, tile, i, i == end, search);
						}
					}
					else
					{
						drawTile(graphics, tile, color, i, search);
					}
				}
			}
			if (style != TileStyle.LINES && style != TileStyle.ARROW_LINE)
			{
				Color calculating = halfAlpha(settings.get(ConfigKey.COLOUR_PATH_CALCULATING));
				OverlayDrawing.forEachUnreachedTarget(search, path, target -> drawTile(graphics, target, calculating, -1, search));
			}

			drawRouteInfo(graphics, planner.planFor(search), search);

			if (renderState.isPathUnreachable() && settings.bool(ConfigKey.SHOW_UNREACHABLE_TEXT))
			{
				playerTileLabelOffset += drawLabelOnPlayerTile(graphics, settings.get(ConfigKey.UNREACHABLE_TEXT), playerTileLabelOffset);
			}
			String missingItems = annotator.getMissingTargetItemsText(search);
			if (missingItems != null)
			{
				playerTileLabelOffset += drawLabelOnPlayerTile(graphics, missingItems, playerTileLabelOffset);
			}
		}

		return null;
	}

	private static Color halfAlpha(Color color)
	{
		return ColorUtil.colorWithAlpha(color, color.getAlpha() / 2);
	}

	private void drawTile(Graphics2D graphics, int location, Color color, int counter, ActiveSearch search)
	{
		ProjectedTiles.eachProjectedTile(client, location, null,
			lp -> Perspective.getCanvasTilePoly(client, lp), poly ->
			{
				graphics.setColor(color);
				graphics.fill(poly);
				drawCounter(graphics, poly.getBounds().getCenterX(), poly.getBounds().getCenterY(), counter, search);
				return false;
			});
	}

	private void drawSprite(Graphics2D graphics, int tile, int counter, boolean destination, ActiveSearch search)
	{
		Point p = ProjectedTiles.tileCenter(client, tile);
		if (p == null)
		{
			return;
		}
		BufferedImage sprite = itemManager.getImage(SPRITE_ITEM_ID);
		if (destination)
		{
			// The destination reads as the endpoint: larger sprite plus a ring.
			int width = sprite.getWidth() * 3 / 2;
			int height = sprite.getHeight() * 3 / 2;
			graphics.drawImage(sprite, p.getX() - width / 2, p.getY() - height / 2, width, height, null);
			Color previousColour = graphics.getColor();
			graphics.setColor(settings.get(ConfigKey.COLOUR_TEXT));
			drawRing(graphics, p, Math.max(width, height) / 2 + 3);
			graphics.setColor(previousColour);
		}
		else
		{
			graphics.drawImage(sprite, p.getX() - sprite.getWidth() / 2, p.getY() - sprite.getHeight() / 2, null);
		}
		drawCounter(graphics, p.getX(), p.getY(), counter, search);
	}

	private static void drawRing(Graphics2D graphics, Point centre, int radius)
	{
		graphics.drawOval(centre.getX() - radius, centre.getY() - radius, radius * 2, radius * 2);
	}

	/** An arrowhead at the step after {@code index}, pointing there from {@code from}, unless the path ends. */
	private void drawArrowToNext(Graphics2D graphics, Point from, List<PathStep> path, int index, int size)
	{
		Point next = index + 1 < path.size() ? ProjectedTiles.tileCenter(client, path.get(index + 1).getPackedPosition()) : null;
		if (next != null)
		{
			ArrowHead.draw(graphics, from.getX(), from.getY(), next.getX(), next.getY(), size);
		}
	}

	// Turn markers get a glyph inside the fill: an arrowhead along the outgoing
	// segment so the marker reads as "turn this way", a ring for the destination
	// which has no outgoing segment.
	private void drawTurnMarkerGlyph(Graphics2D graphics, List<PathStep> path, int index)
	{
		Point here = ProjectedTiles.tileCenter(client, path.get(index).getPackedPosition());
		if (here == null)
		{
			return;
		}
		Color previousColour = graphics.getColor();
		graphics.setColor(settings.get(ConfigKey.COLOUR_TEXT));
		if (index + 1 < path.size())
		{
			drawArrowToNext(graphics, here, path, index, 8);
		}
		else
		{
			drawRing(graphics, here, 5);
		}
		graphics.setColor(previousColour);
	}

	/** A line between two steps' tiles, shifted from the tile centres by (offsetX, offsetY) local units. */
	private void drawLine(Graphics2D graphics, PathStep from, PathStep to, int offsetX, int offsetY, Color color,
		int counter, boolean arrowHead, ActiveSearch search)
	{
		Point p1 = lineEnd(from, offsetX, offsetY);
		Point p2 = lineEnd(to, offsetX, offsetY);
		if (p1 == null || p2 == null)
		{
			return;
		}

		graphics.setColor(color);
		graphics.setStroke(new BasicStroke(4));
		graphics.draw(new Line2D.Double(p1.getX(), p1.getY(), p2.getX(), p2.getY()));
		if (arrowHead)
		{
			ArrowHead.draw(graphics, p1.getX(), p1.getY(), p2.getX(), p2.getY(), 12);
		}

		if (counter == 1)
		{
			drawCounter(graphics, p1.getX(), p1.getY(), 0, search);
		}
		drawCounter(graphics, p2.getX(), p2.getY(), counter, search);
	}

	// In an instance the path is in template coordinates; a line runs between the first copies
	private Point lineEnd(PathStep step, int offsetX, int offsetY)
	{
		PrimitiveIntList tiles = WorldPointUtil.toLocalInstance(client, step.getPackedPosition());
		LocalPoint local = tiles.isEmpty() ? null : WorldPointUtil.toLocalPoint(client, tiles.get(0));
		return local == null ? null
			: Perspective.localToCanvas(client, local.plus(offsetX, offsetY), client.getTopLevelWorldView().getPlane());
	}

	private void drawCounter(Graphics2D graphics, double x, double y, int counter, ActiveSearch search)
	{
		if (counter >= 0 && !TileCounter.DISABLED.equals(settings.get(ConfigKey.SHOW_TILE_COUNTER)))
		{
			int n = Math.max(1, settings.num(ConfigKey.TILE_COUNTER_STEP));
			int s = search.getPath().size();
			if ((counter % n != 0) && (s != (counter + 1)))
			{
				return;
			}
			if (TileCounter.REMAINING.equals(settings.get(ConfigKey.SHOW_TILE_COUNTER)))
			{
				counter = s - counter - 1;
			}
			if (n > 1 && counter == 0)
			{
				return;
			}
			String counterText = Integer.toString(counter);
			graphics.setColor(settings.get(ConfigKey.COLOUR_TEXT));
			graphics.drawString(
				counterText,
				(int) (x - graphics.getFontMetrics().getStringBounds(counterText, graphics).getWidth() / 2), (int) y);
		}
	}

	private int drawLabelAtPackedLocation(Graphics2D graphics, int location, String text, int verticalOffset)
	{
		final int[] offset = {verticalOffset};
		ProjectedTiles.eachProjectedTile(client, location, null,
			lp -> Perspective.localToCanvas(client, lp, client.getTopLevelWorldView().getPlane()), p ->
			{
				offset[0] += drawLabel(graphics, p, text, offset[0]);
				return false;
			});
		return offset[0];
	}

	/**
	 * A pulsing "teleport from here" highlight: diamond rings expanding out from the tile and fading,
	 * looping. Drawn every frame (scene overlays repaint continuously) off wall-clock time, so the motion
	 * stays smooth regardless of game ticks. Anchored to the tile the player casts from — for a
	 * cast-from-anywhere teleport that sits under the player, drawing the eye to "teleport now".
	 */
	private void drawTeleportPulse(Graphics2D graphics, int location)
	{
		ProjectedTiles.eachProjectedTile(client, location, null,
			lp -> Perspective.getCanvasTilePoly(client, lp), poly ->
			{
				final double cx = poly.getBounds().getCenterX();
				final double cy = poly.getBounds().getCenterY();

				final Color base = settings.get(ConfigKey.COLOUR_TELEPORT_PULSE);
				final Color previousColour = graphics.getColor();
				final Stroke previousStroke = graphics.getStroke();
				graphics.setStroke(new BasicStroke(2.2f));
				for (int r = 0; r < 2; r++)
				{
					// Stagger the two rings by half a period so one is always small/bright while the other
					// is large/faint — a continuous outward pulse.
					double phase = (System.currentTimeMillis() + r * 700) % 1400 / 1400.0;
					double scale = 1.0 + phase * 2.6;
					int alpha = (int) Math.round(170 * (1.0 - phase));
					if (alpha <= 0)
					{
						continue;
					}
					Path2D ring = new Path2D.Double();
					for (int v = 0; v < poly.npoints; v++)
					{
						double x = cx + (poly.xpoints[v] - cx) * scale;
						double y = cy + (poly.ypoints[v] - cy) * scale;
						if (v == 0)
						{
							ring.moveTo(x, y);
						}
						else
						{
							ring.lineTo(x, y);
						}
					}
					ring.closePath();
					graphics.setColor(ColorUtil.colorWithAlpha(base, alpha));
					graphics.draw(ring);
				}
				graphics.setColor(previousColour);
				graphics.setStroke(previousStroke);
				return false;
			});
	}

	/** Draws {@code text} above {@code point}, {@code verticalOffset} pixels up, and returns the height it took. */
	private int drawLabel(Graphics2D graphics, Point point, String text, int verticalOffset)
	{
		if (point == null || text == null || text.isEmpty())
		{
			return 0;
		}
		Rectangle2D textBounds = graphics.getFontMetrics().getStringBounds(text, graphics);
		double height = textBounds.getHeight();
		int x = (int) (point.getX() - textBounds.getWidth() / 2);
		int y = (int) (point.getY() - height) - verticalOffset;
		graphics.setColor(Color.BLACK);
		graphics.drawString(text, x + 1, y + 1);
		graphics.setColor(settings.get(ConfigKey.COLOUR_TEXT));
		graphics.drawString(text, x, y);
		return (int) height + TRANSPORT_LABEL_GAP;
	}

	private int drawLabelOnPlayerTile(Graphics2D graphics, String text, int verticalOffset)
	{
		Player player = client.getLocalPlayer();
		return player == null ? 0 : drawLabel(graphics, Perspective.localToCanvas(client, player.getLocalLocation(),
			client.getTopLevelWorldView().getPlane()), text, verticalOffset);
	}

	/**
	 * The route's hints, drawn from its plan: the teleport pulse on the next teleport, the bank
	 * stop's pick-up label, the house exit while inside the house, and each transport's label.
	 */
	private void drawRouteInfo(Graphics2D graphics, RoutePlan plan, ActiveSearch search)
	{
		boolean showInfo = settings.bool(ConfigKey.SHOW_TRANSPORT_INFO);
		// Sailing: teleports are suppressed while aboard a boat, which can leave no route
		if (showInfo && renderState.isOnSailingBoat() && search.isDone() && renderState.isPathUnreachable())
		{
			playerTileLabelOffset = drawLabelOnPlayerTile(graphics,
				"Disembark the boat to resume pathfinding", playerTileLabelOffset);
			return;
		}
		if (plan.path.isEmpty() || renderState.isPathUnreachable() || !search.isDone())
		{
			return;
		}

		List<PathStep> path = plan.path;
		int progress = Math.max(OverlayDrawing.progress(client, settings, plan), 0);
		for (RoutePlan.Hint hint : plan.hints)
		{
			if (settings.bool(ConfigKey.SHOW_TELEPORT_PULSE) && hint.index >= progress
				&& onViewedPlane(path.get(hint.index).getPackedPosition())
				&& hint.transports.stream().anyMatch(t -> t.getType() != null && t.getType().isTeleport()))
			{
				drawTeleportPulse(graphics, hint.labelTile);
				break;
			}
		}

		Player player = client.getLocalPlayer();
		if (!showInfo || player == null)
		{
			return;
		}

		// Inside the house the route's tiles don't match the instance, so its exit is named at the player
		boolean playerInPoh = PohService.isInsidePoh(WorldPointUtil.packWorldPoint(client.getTopLevelWorldView().isInstance()
			? WorldPoint.fromLocalInstance(client, player.getLocalLocation()) : player.getWorldLocation()));
		String pohExit = playerInPoh ? pohExit(path, progress) : null;
		if (pohExit != null)
		{
			playerTileLabelOffset += drawLabelOnPlayerTile(graphics, "Exit: " + pohExit, playerTileLabelOffset);
		}

		Map<Integer, Integer> offsets = new HashMap<>();
		RoutePlan.BankStop stop = plan.bankStop;
		boolean pickupLabel = stop != null && !stop.pickups.isEmpty();
		if (pickupLabel && onViewedPlane(stop.tile))
		{
			offsets.put(stop.tile, drawLabelAtPackedLocation(graphics, stop.tile,
				"Pick up: " + String.join(", ", stop.pickups), 0));
		}

		for (RoutePlan.Hint hint : plan.hints)
		{
			int origin = path.get(hint.index).getPackedPosition();
			// The bank visit is two steps on the bank tile, the one before the switch and the first banked one.
			// By default the pick-up label replaces their transport labels; the option shows both.
			boolean atBankVisit = pickupLabel && origin == stop.tile
				&& (hint.index == stop.index || hint.index == stop.index + 1);
			boolean replacedByPickup = atBankVisit && !settings.bool(ConfigKey.SHOW_BANK_PICKUP_INFO);
			if (!onViewedPlane(origin) || (playerInPoh && PohService.isInsidePoh(origin)) || replacedByPickup)
			{
				continue;
			}
			for (String label : hint.labels)
			{
				offsets.put(hint.labelTile, drawLabelAtPackedLocation(graphics, hint.labelTile, label,
					offsets.getOrDefault(hint.labelTile, 0)));
			}
		}
		// What render draws on the player's tile next goes above the labels already there
		playerTileLabelOffset += offsets.getOrDefault(WorldPointUtil.fromLocalInstance(client, player.getLocalLocation()), 0);
	}

	/** How the route leaves the house it is in or heading to from {@code progress}, or {@code null}. */
	private String pohExit(List<PathStep> path, int progress)
	{
		for (int i = progress; i < path.size(); i++)
		{
			int location = path.get(i).getPackedPosition();
			if (PohService.isInsidePoh(location))
			{
				String exit = annotator.getPohExitInfo(location, path, i - 1);
				if (exit != null)
				{
					return exit;
				}
			}
		}
		return null;
	}

	// Inside an instance the stored template plane can differ from the viewed instance plane without
	// being on a different floor (a POH with a basement shifts its ground floor up a plane), so house
	// tiles skip the plane check; every draw re-maps the tile through toLocalInstance anyway.
	private boolean onViewedPlane(int location)
	{
		return WorldPointUtil.unpackWorldPlane(location) == client.getTopLevelWorldView().getPlane() || PohService.isInsidePoh(location);
	}
}
