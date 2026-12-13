package shortestpath.overlay;

import shortestpath.settings.*;
import com.google.inject.Inject;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;

import net.runelite.api.*;
import net.runelite.api.Point;
import net.runelite.api.coords.*;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.*;
import shortestpath.*;
import shortestpath.pathfinder.*;
import shortestpath.pathfinder.sailing.*;
import shortestpath.poh.PohService;
import shortestpath.presentation.*;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;
import shortestpath.requirement.TransportEligibility;
import shortestpath.scheduler.*;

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
	private int playerTileLabelOffset = 0;
	private boolean teleportPulseDrawn = false;
	// Mid-action the items the action uses up are already gone, so a teleport tab just broken
	// would read as one to fetch from the bank: while the player is busy, each step keeps the
	// pickup label it had when they were last idle on this path
	private boolean playerBusy = false;
	private List<PathStep> pickupPath = null;
	private final Map<Integer, BankPickupRequirements.BankPickupResult> idlePickups = new HashMap<>();

	@Inject
	public PathTileOverlay(Client client, ItemManager itemManager, Settings settings,
		PathRenderState renderState, PathScheduler scheduler, PathAnnotator annotator)
	{
		this.client = client;
		this.itemManager = itemManager;
		this.settings = settings;
		this.renderState = renderState;
		this.scheduler = scheduler;
		this.annotator = annotator;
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
		teleportPulseDrawn = false;
		Player localPlayer = client.getLocalPlayer();
		playerBusy = localPlayer != null
			&& (localPlayer.getAnimation() != -1 || client.getVarbitValue(VarbitID.BUSY) != 0);

		if (settings.bool(ConfigKey.DRAW_TILES) && search != null && search.getPath() != null)
		{
			Color calculating = settings.get(ConfigKey.COLOUR_PATH_CALCULATING);
			Color colorCalculating = new Color(calculating.getRed(), calculating.getGreen(),
				calculating.getBlue(), calculating.getAlpha() / 2);
			Color pathColor = renderState.getPathColor();
			Color color = new Color(
				pathColor.getRed(),
				pathColor.getGreen(),
				pathColor.getBlue(),
				pathColor.getAlpha() / 2);

			List<PathStep> path = search.getPath();
			int counter = 0;
			// A route's sailing legs are lines along each heading the boat holds, drawn through the spot within each tile
			// where the boat sits; the walking style below skips them
			Color sailingColor = renderState.getSailingPathColor();
			for (int i = 1; i < path.size(); i++)
			{
				if (PathStep.sailedInto(path, i))
				{
					drawOffsetLine(graphics, path.get(i - 1).getPackedPosition(), path.get(i).getPackedPosition(),
						renderState.getSailingPivotX(), renderState.getSailingPivotY(), sailingColor);
				}
			}
			if (TileStyle.LINES.equals(settings.get(ConfigKey.PATH_STYLE)) || TileStyle.ARROW_LINE.equals(settings.get(ConfigKey.PATH_STYLE)))
			{
				boolean arrows = TileStyle.ARROW_LINE.equals(settings.get(ConfigKey.PATH_STYLE));
				for (int i = 1; i < path.size(); i++)
				{
					if (PathStep.sailedInto(path, i))
					{
						continue;
					}
					PathStep currentStep = path.get(i - 1);
					PathStep nextStep = path.get(i);
					// Arrowheads only where they carry information: at direction changes and the end.
					boolean head = arrows && (i == path.size() - 1
						|| directionChanges(currentStep.getPackedPosition(), nextStep.getPackedPosition(),
							path.get(i + 1).getPackedPosition()));
					drawLine(graphics, currentStep.getPackedPosition(), nextStep.getPackedPosition(), color,
						1 + counter++, head, search);
					drawTransportInfo(graphics, currentStep, path, i - 1, search);
				}
			}
			else if (TileStyle.TURN_MARKERS.equals(settings.get(ConfigKey.PATH_STYLE)))
			{
				// Markers only where the route changes direction, plus both endpoints.
				// The walker skips marker draws inside POH (no collision data, tiles
				// render at wrong positions); the index doubles as the tile counter.
				ProjectedTiles.forEachVisibleStep(this, graphics, path, annotator, colorCalculating, search,
					(steps, i) -> !steps.get(i).isSailing() && (i == 0 || i == steps.size() - 1
						|| directionChanges(steps.get(i - 1).getPackedPosition(),
							steps.get(i).getPackedPosition(), steps.get(i + 1).getPackedPosition())),
					(step, i) ->
					{
						drawTile(graphics, step.getPackedPosition(), color, i, true, search);
						drawTurnMarkerGlyph(graphics, path, i);
					},
					true);
			}
			else if (TileStyle.TRACER.equals(settings.get(ConfigKey.PATH_STYLE)))
			{
				// Faint polyline under the moving marker so the full route stays readable
				// without looking identical to LINES.
				Color tracerLineColour = new Color(color.getRed(), color.getGreen(), color.getBlue(),
					color.getAlpha() / 2);
				for (int i = 1; i < path.size(); i++)
				{
					if (PathStep.sailedInto(path, i))
					{
						continue;
					}
					PathStep currentStep = path.get(i - 1);
					PathStep nextStep = path.get(i);
					drawLine(graphics, currentStep.getPackedPosition(), nextStep.getPackedPosition(), tracerLineColour,
						1 + counter++, false, search);
					drawTransportInfo(graphics, currentStep, path, i - 1, search);
				}
				if (!path.isEmpty())
				{
					// One marker walks the path on a wall-clock phase — the overlay repaints
					// every frame, so no tick subscription is needed (the drawTeleportPulse idiom).
					// The window caps the walk to the slice near the player: over a full-length
					// path the marker sits off-screen most of the time on long routes.
					int tracerWindow = Math.min(path.size(), TRACER_WINDOW_TILES);
					int tracerIndex = (int) ((System.currentTimeMillis() / TRACER_STEP_MS) % tracerWindow);
					int tracerPoint = path.get(tracerIndex).getPackedPosition();
					int tracerX = WorldPointUtil.unpackWorldX(tracerPoint);
					int tracerY = WorldPointUtil.unpackWorldY(tracerPoint);
					if (!PohService.isInsidePoh(tracerX, tracerY))
					{
						Point current = ProjectedTiles.tileCenter(client, tracerPoint);
						if (current != null)
						{
							Color previousColour = graphics.getColor();
							graphics.setColor(pathColor);
							int radius = 6;
							graphics.fillOval(current.getX() - radius, current.getY() - radius, radius * 2, radius * 2);
							if (tracerIndex + 1 < path.size())
							{
								Point next = ProjectedTiles.tileCenter(client, path.get(tracerIndex + 1).getPackedPosition());
								if (next != null)
								{
									ArrowHead.draw(graphics, current.getX(), current.getY(), next.getX(), next.getY(), 10);
								}
							}
							graphics.setColor(previousColour);
						}
					}
				}
				drawUnreachedTargets(graphics, path, colorCalculating, true, search);
			}
			else if (TileStyle.SPRITE_MARKERS.equals(settings.get(ConfigKey.PATH_STYLE)))
			{
				// Bounded stride — a sprite every SPRITE_STRIDE tiles plus the destination,
				// never one sprite per tile (per-tile sprite density is too heavy).
				// The walker skips sprite draws inside POH, same as the other markers.
				ProjectedTiles.forEachVisibleStep(this, graphics, path, annotator, colorCalculating, search,
					(steps, i) -> !steps.get(i).isSailing() && (i % SPRITE_STRIDE == 0 || i == steps.size() - 1),
					(step, i) ->
					{
						Point p = ProjectedTiles.tileCenter(client, step.getPackedPosition());
						if (p != null)
						{
							BufferedImage sprite = itemManager.getImage(SPRITE_ITEM_ID);
							if (sprite != null)
							{
								if (i == path.size() - 1)
								{
									// The destination reads as the endpoint: larger sprite plus a ring.
									int dw = sprite.getWidth() * 3 / 2;
									int dh = sprite.getHeight() * 3 / 2;
									graphics.drawImage(sprite, p.getX() - dw / 2, p.getY() - dh / 2, dw, dh, null);
									int radius = Math.max(dw, dh) / 2 + 3;
									Color previousColour = graphics.getColor();
									graphics.setColor(settings.get(ConfigKey.COLOUR_TEXT));
									graphics.drawOval(p.getX() - radius, p.getY() - radius, radius * 2, radius * 2);
									graphics.setColor(previousColour);
								}
								else
								{
									graphics.drawImage(sprite, p.getX() - sprite.getWidth() / 2,
										p.getY() - sprite.getHeight() / 2, null);
								}
							}
							drawCounter(graphics, p.getX(), p.getY(), i, search);
						}
					},
					true);
			}
			else
			{
				// The walker skips tile draws inside POH (no collision data, tiles
				// render at wrong positions); the index doubles as the tile counter.
				boolean showTiles = TileStyle.TILES.equals(settings.get(ConfigKey.PATH_STYLE));
				ProjectedTiles.forEachVisibleStep(this, graphics, path, annotator, colorCalculating, search,
					(steps, i) -> !steps.get(i).isSailing(),
					(step, i) -> drawTile(graphics, step.getPackedPosition(), color, i, showTiles, search),
					showTiles);
			}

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

	private void drawTile(Graphics2D graphics, int location, Color color, int counter, boolean draw,
		ActiveSearch search)
	{
		if (client == null)
		{
			return;
		}

		ProjectedTiles.eachProjectedTile(client, location, null,
			lp -> Perspective.getCanvasTilePoly(client, lp), poly ->
			{
				if (draw)
				{
					graphics.setColor(color);
					graphics.fill(poly);
				}

				drawCounter(graphics, poly.getBounds().getCenterX(), poly.getBounds().getCenterY(), counter, search);
				return false;
			});
	}

	void drawUnreachedTargets(Graphics2D graphics, List<PathStep> path, Color colorCalculating, boolean draw,
		ActiveSearch search)
	{
		OverlayDrawing.forEachUnreachedTarget(search, path,
			target -> drawTile(graphics, target, colorCalculating, -1, draw, search));
	}

	private static boolean directionChanges(int previous, int current, int next)
	{
		int dx1 = WorldPointUtil.unpackWorldX(current) - WorldPointUtil.unpackWorldX(previous);
		int dy1 = WorldPointUtil.unpackWorldY(current) - WorldPointUtil.unpackWorldY(previous);
		int dx2 = WorldPointUtil.unpackWorldX(next) - WorldPointUtil.unpackWorldX(current);
		int dy2 = WorldPointUtil.unpackWorldY(next) - WorldPointUtil.unpackWorldY(current);
		return dx1 != dx2 || dy1 != dy2;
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
			Point next = ProjectedTiles.tileCenter(client, path.get(index + 1).getPackedPosition());
			if (next != null)
			{
				ArrowHead.draw(graphics, here.getX(), here.getY(), next.getX(), next.getY(), 8);
			}
		}
		else
		{
			int radius = 5;
			graphics.drawOval(here.getX() - radius, here.getY() - radius, radius * 2, radius * 2);
		}
		graphics.setColor(previousColour);
	}

	private void drawLine(Graphics2D graphics, int startLoc, int endLoc, Color color, int counter, boolean arrowHead,
		ActiveSearch search)
	{
		PrimitiveIntList starts = WorldPointUtil.toLocalInstance(client, startLoc);
		PrimitiveIntList ends = WorldPointUtil.toLocalInstance(client, endLoc);

		if (starts.isEmpty() || ends.isEmpty())
		{
			return;
		}

		int start = starts.get(0);
		int end = ends.get(0);

		final int z = client.getTopLevelWorldView().getPlane();
		if (WorldPointUtil.unpackWorldPlane(start) != z)
		{
			return;
		}

		LocalPoint lpStart = WorldPointUtil.toLocalPoint(client, start);
		LocalPoint lpEnd = WorldPointUtil.toLocalPoint(client, end);

		if (lpStart == null || lpEnd == null)
		{
			return;
		}

		final int startHeight = Perspective.getTileHeight(client, lpStart, z);
		final int endHeight = Perspective.getTileHeight(client, lpEnd, z);

		Point p1 = Perspective.localToCanvas(client, lpStart.getX(), lpStart.getY(), startHeight);
		Point p2 = Perspective.localToCanvas(client, lpEnd.getX(), lpEnd.getY(), endHeight);

		if (p1 == null || p2 == null)
		{
			return;
		}

		Line2D.Double line = new Line2D.Double(p1.getX(), p1.getY(), p2.getX(), p2.getY());

		graphics.setColor(color);
		graphics.setStroke(new BasicStroke(4));
		graphics.draw(line);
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

	// A line between two tiles, shifted from the tile centres by (offsetX, offsetY) local units
	private void drawOffsetLine(Graphics2D graphics, int startLoc, int endLoc, int offsetX, int offsetY, Color color)
	{
		// In an instance the path is in template coordinates, as for the walking path's lines
		PrimitiveIntList starts = WorldPointUtil.toLocalInstance(client, startLoc);
		PrimitiveIntList ends = WorldPointUtil.toLocalInstance(client, endLoc);
		if (starts.isEmpty() || ends.isEmpty())
		{
			return;
		}

		final int z = client.getTopLevelWorldView().getPlane();
		if (WorldPointUtil.unpackWorldPlane(starts.get(0)) != z)
		{
			return;
		}

		LocalPoint start = WorldPointUtil.toLocalPoint(client, starts.get(0));
		LocalPoint end = WorldPointUtil.toLocalPoint(client, ends.get(0));
		if (start == null || end == null)
		{
			return;
		}
		start = new LocalPoint(start.getX() + offsetX, start.getY() + offsetY, start.getWorldView());
		end = new LocalPoint(end.getX() + offsetX, end.getY() + offsetY, end.getWorldView());

		Point p1 = Perspective.localToCanvas(client, start.getX(), start.getY(), Perspective.getTileHeight(client, start, z));
		Point p2 = Perspective.localToCanvas(client, end.getX(), end.getY(), Perspective.getTileHeight(client, end, z));
		if (p1 == null || p2 == null)
		{
			return;
		}

		graphics.setColor(color);
		graphics.setStroke(new BasicStroke(4));
		graphics.draw(new Line2D.Double(p1.getX(), p1.getY(), p2.getX(), p2.getY()));
	}

	private void drawCounter(Graphics2D graphics, double x, double y, int counter, ActiveSearch search)
	{
		if (counter >= 0 && !TileCounter.DISABLED.equals(settings.get(ConfigKey.SHOW_TILE_COUNTER)))
		{
			int n = settings.num(ConfigKey.TILE_COUNTER_STEP) > 0 ? settings.num(ConfigKey.TILE_COUNTER_STEP) : 1;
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

	private int drawLabelAtCanvasPoint(Graphics2D graphics, Point point, String text, int verticalOffset)
	{
		if (point == null || text == null || text.isEmpty())
		{
			return 0;
		}

		double height = drawLabel(graphics, point, text, verticalOffset);

		return (int) height + TRANSPORT_LABEL_GAP;
	}

	private int drawLabelAtPackedLocation(Graphics2D graphics, int location, String text, int verticalOffset)
	{
		final int[] offset = {verticalOffset};
		ProjectedTiles.eachProjectedTile(client, location, null,
			lp -> Perspective.localToCanvas(client, lp, client.getTopLevelWorldView().getPlane()), p ->
			{
				offset[0] += drawLabelAtCanvasPoint(graphics, p, text, offset[0]);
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
				if (poly.npoints == 0)
				{
					return false;
				}
				final double cx = poly.getBounds().getCenterX();
				final double cy = poly.getBounds().getCenterY();

				final long period = 1400L;
				final int rings = 2;
				final Color base = settings.get(ConfigKey.COLOUR_TELEPORT_PULSE);
				final Color previousColour = graphics.getColor();
				final Stroke previousStroke = graphics.getStroke();
				graphics.setStroke(new BasicStroke(2.2f));
				for (int r = 0; r < rings; r++)
				{
					// Stagger the two rings by half a period so one is always small/bright while the other
					// is large/faint — a continuous outward pulse.
					double phase = ((System.currentTimeMillis() + (long) (r * period / (double) rings)) % period)
						/ (double) period;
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
					graphics.setColor(new Color(base.getRed(), base.getGreen(), base.getBlue(), alpha));
					graphics.draw(ring);
				}
				graphics.setColor(previousColour);
				graphics.setStroke(previousStroke);
				return false;
			});
	}

	private double drawLabel(Graphics2D graphics, Point point, String text, int verticalOffset)
	{
		Rectangle2D textBounds = graphics.getFontMetrics().getStringBounds(text, graphics);
		double height = textBounds.getHeight();
		int x = (int) (point.getX() - textBounds.getWidth() / 2);
		int y = (int) (point.getY() - height) - verticalOffset;
		graphics.setColor(Color.BLACK);
		graphics.drawString(text, x + 1, y + 1);
		graphics.setColor(settings.get(ConfigKey.COLOUR_TEXT));
		graphics.drawString(text, x, y);
		return height;
	}

	private int drawLabelOnPlayerTile(Graphics2D graphics, String text, int verticalOffset)
	{
		if (client.getLocalPlayer() == null)
		{
			return 0;
		}

		Point playerPoint = Perspective.localToCanvas(client, client.getLocalPlayer().getLocalLocation(), client.getTopLevelWorldView().getPlane());
		return drawLabelAtCanvasPoint(graphics, playerPoint, text, verticalOffset);
	}

	void drawTransportInfo(Graphics2D graphics, PathStep currentStep, List<PathStep> path, int pathIndex,
		ActiveSearch search)
	{
		PathStep nextStep = annotator.nextPathStep(path, pathIndex);
		int location = currentStep.getPackedPosition();
		int lx = WorldPointUtil.unpackWorldX(location);
		int ly = WorldPointUtil.unpackWorldY(location);
		// Inside an instance the stored template plane can differ from the
		// viewed instance plane without being on a different floor (a POH with
		// a basement shifts its ground floor up a plane), so POH steps skip the
		// plane check here; every draw below re-maps the step through
		// toLocalInstance and plane-checks the mapped point instead.
		if (nextStep == null ||
			(WorldPointUtil.unpackWorldPlane(location) != client.getTopLevelWorldView().getPlane() &&
				!PohService.isInsidePoh(lx, ly)
			))
		{
			return;
		}

		if (drawSailingDisembarkHint(graphics, pathIndex, search))
		{
			return;
		}

		// Within a stretch at sea no transport is taken, so there is none to look up
		if (renderState.isPathUnreachable() || !search.isDone() || PathStep.sailedInto(path, pathIndex + 1))
		{
			return;
		}
		int locationEnd = nextStep.getPackedPosition();
		Set<Transport> candidateTransports = annotator.transportsForEdge(currentStep, nextStep);
		// Boarding a boat: label the boat at its berth, not the land tile it is boarded from nor the first tile at sea,
		// which can be several tiles out
		if (!currentStep.isSailing() && pathIndex + 1 < path.size() && path.get(pathIndex + 1).isSailing()
			&& candidateTransports.stream().anyMatch(transport -> transport.getType() == TransportType.SAILING))
		{
			SailingMooring mooring = SailingMoorings.atLand(location);
			location = mooring != null ? mooring.berthTile() : path.get(pathIndex + 1).getPackedPosition();
		}

		drawTeleportPulseOnce(graphics, location, candidateTransports);

		if (!settings.bool(ConfigKey.SHOW_TRANSPORT_INFO))
		{
			return;
		}

		// Workaround for weird pathing inside PoH to instead show info on the player
		// tile
		Player player = client.getLocalPlayer();
		if (player == null)
		{
			return;
		}
		LocalPoint playerLocalPoint = player.getLocalLocation();

		// When inside POH, only show the POH exit info once (not per-transport)
		if (playerAndStepInsidePoh(player, playerLocalPoint, location))
		{
			drawPohExitLabel(graphics, location, path, pathIndex, playerLocalPoint);
			return;
		}

		// Check if this is a bank step and items need to be picked up
		if (drawBankPickupLabel(graphics, location, path, pathIndex, search))
		{
			return;
		}

		drawTransportLabels(graphics, location, locationEnd, path, pathIndex, candidateTransports);
	}

	// Sailing: teleports are suppressed while aboard a boat. When the path is
	// unreachable as a result, show a one-time hint on the player tile.
	private boolean drawSailingDisembarkHint(Graphics2D graphics, int pathIndex, ActiveSearch search)
	{
		if (settings.bool(ConfigKey.SHOW_TRANSPORT_INFO) && pathIndex == 0 && renderState.isOnSailingBoat()
			&& search.isDone() && renderState.isPathUnreachable())
		{
			playerTileLabelOffset = drawLabelOnPlayerTile(graphics,
				"Disembark the boat to resume pathfinding", playerTileLabelOffset);
			return true;
		}
		return false;
	}

	// Teleports ("use this item/spell") get a pulsing highlight on the tile you cast
	// from. Only the first teleport edge of the path pulses — the next "teleport
	// now" moment — and the pulse is independent of the transport info labels.
	private void drawTeleportPulseOnce(Graphics2D graphics, int location, Set<Transport> candidateTransports)
	{
		if (!settings.bool(ConfigKey.SHOW_TELEPORT_PULSE) || teleportPulseDrawn)
		{
			return;
		}
		for (Transport transport : candidateTransports)
		{
			if (transport.getType() != null && transport.getType().isTeleport())
			{
				drawTeleportPulse(graphics, location);
				teleportPulseDrawn = true;
				break;
			}
		}
	}

	private boolean playerAndStepInsidePoh(Player player, LocalPoint playerLocalPoint, int location)
	{
		WorldPoint playerWorldPoint = player.getWorldLocation();
		if (client.getTopLevelWorldView().isInstance())
		{
			playerWorldPoint = WorldPoint.fromLocalInstance(client, playerLocalPoint);
		}
		int playerPackedPoint = WorldPointUtil.packWorldPoint(playerWorldPoint);
		return PohService.isInsidePoh(WorldPointUtil.unpackWorldX(location), WorldPointUtil.unpackWorldY(location))
			&& PohService.isInsidePoh(WorldPointUtil.unpackWorldX(playerPackedPoint),
				WorldPointUtil.unpackWorldY(playerPackedPoint));
	}

	private void drawPohExitLabel(Graphics2D graphics, int location, List<PathStep> path,
		int pathIndex, LocalPoint playerLocalPoint)
	{
		// No floor check here: path steps carry planes from the generic POH
		// template (the landing is modelled at plane 0), while the player maps
		// back at whatever template plane their actual house chunks occupy
		// (e.g. plane 2 for a ground floor) — the two don't correspond, so any
		// plane comparison would suppress the hint in real houses.
		String pohExitInfo = annotator.getPohExitInfo(location, path, pathIndex - 1);

		if (pohExitInfo == null)
		{
			return;
		}
		String text = "Exit: " + pohExitInfo;

		Point p = Perspective.localToCanvas(client, playerLocalPoint, client.getTopLevelWorldView().getPlane());
		if (p == null)
		{
			return;
		}

		drawLabel(graphics, p, text, 0);
	}

	// Returns true when the pickup label suppressed the default transport hints.
	private boolean drawBankPickupLabel(Graphics2D graphics, int location, List<PathStep> path,
		int pathIndex, ActiveSearch search)
	{
		BankPickupRequirements.BankPickupResult bankPickup = bankPickup(path, pathIndex, search);
		if (bankPickup == null || bankPickup.phrases.isEmpty())
		{
			return false;
		}

		// The step before banking draws the label, including when the route ends at the bank.
		PathStep current = path.get(pathIndex);
		boolean justBanked = pathIndex > 0 && current.getBankVisitState() == BankVisitState.BANKED
			&& path.get(pathIndex - 1).getBankVisitState() == BankVisitState.CARRIED
			&& path.get(pathIndex - 1).getPackedPosition() == current.getPackedPosition();
		if (!justBanked)
		{
			String pickupText = "Pick up: " + String.join(", ", bankPickup.phrases);
			playerTileLabelOffset = drawLabelAtPackedLocation(graphics, location, pickupText, playerTileLabelOffset);
		}

		// By default, bank pickup info replaces the default transport hint text;
		// enable the option to show both
		return !settings.bool(ConfigKey.SHOW_BANK_PICKUP_INFO);
	}

	private BankPickupRequirements.BankPickupResult bankPickup(List<PathStep> path, int pathIndex, ActiveSearch search)
	{
		if (path != pickupPath)
		{
			pickupPath = path;
			idlePickups.clear();
		}
		if (playerBusy && idlePickups.containsKey(pathIndex))
		{
			return idlePickups.get(pathIndex);
		}
		BankPickupRequirements.BankPickupResult bankPickup = annotator.getBankPickup(path, pathIndex, search);
		if (!playerBusy)
		{
			idlePickups.put(pathIndex, bankPickup);
		}
		return bankPickup;
	}

	// Only show transports the player can currently use; fall back to all if none are usable.
	// A missing snapshot (pre-login or off the client thread) means no filtering —
	// the same "show all" the empty-usable fallback produces anyway.
	private static Collection<Transport> usableTransportsFor(Set<Transport> candidateTransports,
		TransportEligibility eligibility)
	{
		List<Transport> usableTransports = new ArrayList<>();
		if (eligibility != null)
		{
			for (Transport t : candidateTransports)
			{
				if (eligibility.satisfiedByPlayer(t))
				{
					usableTransports.add(t);
				}
			}
		}
		return usableTransports.isEmpty() ? candidateTransports : usableTransports;
	}

	private void drawTransportLabels(Graphics2D graphics, int location, int locationEnd,
		List<PathStep> path, int pathIndex, Set<Transport> candidateTransports)
	{
		for (Transport transport : usableTransportsFor(candidateTransports, annotator.getEligibility()))
		{
			String text = annotator.formatTransportDisplay(transport);
			if (text == null || text.isEmpty())
			{
				continue;
			}

			// Check if this transport goes to POH - if so, look ahead to find the exit
			// transport
			String pohExitSuffix = OverlayDrawing.pohExitSuffix(annotator, locationEnd, path, pathIndex);
			if (pohExitSuffix != null)
			{
				text = text + pohExitSuffix;
			}

			playerTileLabelOffset = drawLabelAtPackedLocation(graphics, location, text, playerTileLabelOffset);
		}
	}
}
