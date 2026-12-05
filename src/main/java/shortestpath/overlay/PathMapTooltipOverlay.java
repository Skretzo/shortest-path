package shortestpath.overlay;

import com.google.inject.Inject;
import java.awt.*;
import java.util.*;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.ui.*;
import net.runelite.client.ui.overlay.*;
import shortestpath.WorldPointUtil;
import shortestpath.api.WhyNotQueries;
import shortestpath.pathfinder.*;
import shortestpath.presentation.PathAnnotator;
import shortestpath.presentation.WhyNotCandidates;
import shortestpath.scheduler.PathScheduler;
import shortestpath.settings.ConfigKey;
import shortestpath.settings.Settings;
import shortestpath.transport.Transport;
import shortestpath.widgets.WidgetGeometry;

public class PathMapTooltipOverlay extends Overlay
{
	/** How long the mouse rests on a spot before its "why not" is asked. */
	private static final long DWELL_MILLIS = 150;
	private static final Color PREVIEW = new Color(255, 152, 31, 190);
	/** Characters per line in a "why not" tooltip. */
	private static final int WRAP = 46;

	private final Client client;
	private final Settings settings;
	private final PathScheduler scheduler;
	private final WidgetGeometry geometry;
	private final PathAnnotator annotator;
	private final WorldMapCanvas canvas;
	private final WhyNotQueries whyNot;
	// The "why not" choice under the mouse and since when, so a question waits for the mouse to settle.
	private String hoveredKey;
	private long hoveredSince;

	@Inject
	private PathMapTooltipOverlay(Client client, Settings settings, PathScheduler scheduler,
		WidgetGeometry geometry, PathAnnotator annotator, WorldMapCanvas canvas, WhyNotQueries whyNot)
	{
		this.client = client;
		this.settings = settings;
		this.scheduler = scheduler;
		this.geometry = geometry;
		this.annotator = annotator;
		this.canvas = canvas;
		this.whyNot = whyNot;
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_HIGHEST);
		setLayer(OverlayLayer.MANUAL);
		drawAfterInterface(InterfaceID.WORLDMAP);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		Rectangle bounds = canvas.bounds();
		if (!settings.bool(ConfigKey.DRAW_MAP) || bounds == null)
		{
			return null;
		}

		Point cursorPos = client.getMouseCanvasPosition();
		int[] point = {WorldPointUtil.UNDEFINED};
		List<String> rows = new ArrayList<>();
		ActiveSearch search = scheduler.getActiveSearch();
		if (search != null)
		{
			List<PathStep> path = search.getPath();
			for (int i = 0; i < path.size() && point[0] == WorldPointUtil.UNDEFINED; i++)
			{
				int nextPoint = WorldPointUtil.UNDEFINED;
				if (path.size() > i + 1)
				{
					nextPoint = path.get(i + 1).getPackedPosition();
				}
				if (canvas.isHovered(path.get(i).getPackedPosition(), cursorPos))
				{
					point[0] = path.get(i).getPackedPosition();
					rows.addAll(pathRows(nextPoint, i + 1, path, i));
				}
			}
			OverlayDrawing.forEachUnreachedTarget(search, path, target ->
			{
				if (point[0] == WorldPointUtil.UNDEFINED && canvas.isHovered(target, cursorPos))
				{
					point[0] = target;
					rows.addAll(pathRows(WorldPointUtil.UNDEFINED, -1, path, -1));
				}
			});
		}

		if (!rows.isEmpty())
		{
			whyNotLeft();
			canvas.drawTooltip(graphics, bounds, canvas.x(point[0]), canvas.y(point[0]), rows);
		}
		else
		{
			drawWhyNot(graphics, bounds, cursorPos);
		}

		return null;
	}

	/**
	 * Hovering near a journey's end answers "why not this?" once the mouse settles: a tooltip with
	 * the answer, and the route through it drawn faintly. The menu's "Why not" then shows that route.
	 */
	private void drawWhyNot(Graphics2D graphics, Rectangle bounds, Point cursor)
	{
		if (client.isMenuOpen() || !bounds.contains(cursor.getX(), cursor.getY()))
		{
			whyNotLeft();
			return;
		}
		List<WhyNotCandidates.Choice> choices = whyNot.underMouse();
		if (choices.isEmpty())
		{
			whyNotLeft();
			return;
		}
		WhyNotCandidates.Choice choice = choices.get(0);
		String key = WhyNotQueries.key(choice);
		long now = System.currentTimeMillis();
		if (!key.equals(hoveredKey))
		{
			hoveredKey = key;
			hoveredSince = now;
		}
		if (now - hoveredSince < DWELL_MILLIS)
		{
			return;
		}
		whyNot.preview(choice);
		WhyNotQueries.Answer answer = whyNot.answer(choice);
		List<String> rows = new ArrayList<>();
		rows.add("Why not " + choice.getName() + "?");
		if (answer == null)
		{
			rows.add(whyNot.isPending(choice) ? "Looking..." : "");
		}
		else
		{
			rows.addAll(wrap(answer.getText()));
			if (answer.getPreview() != null)
			{
				drawPreview(graphics, bounds, answer.getPreview().getRoute().getPathSteps());
				rows.add("Right-click, Why not, to show it as a route.");
			}
		}
		if (choices.size() > 1)
		{
			rows.add("Right-click for " + (choices.size() - 1) + " more here.");
		}
		canvas.drawTooltip(graphics, bounds, cursor.getX(), cursor.getY(), rows);
	}

	private void whyNotLeft()
	{
		if (hoveredKey != null)
		{
			hoveredKey = null;
			whyNot.hoverCleared();
		}
	}

	/** The route through the hovered transport, thin: solid walking, dashed jumps. */
	private void drawPreview(Graphics2D graphics, Rectangle bounds, List<PathStep> steps)
	{
		Shape clip = graphics.getClip();
		Stroke stroke = graphics.getStroke();
		graphics.setClip(canvas.clipArea(bounds));
		graphics.setColor(PREVIEW);
		Stroke walk = new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
		Stroke jump = new BasicStroke(2, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 0, new float[]{6, 6}, 0);
		for (int i = 1; i < steps.size(); i++)
		{
			int from = steps.get(i - 1).getPackedPosition(), to = steps.get(i).getPackedPosition();
			Point a = geometry.mapWorldPointToGraphicsPoint(from);
			Point b = geometry.mapWorldPointToGraphicsPoint(to);
			if (a == null || b == null)
			{
				continue;
			}
			graphics.setStroke(WorldPointUtil.distanceBetween(from, to) > 1 ? jump : walk);
			graphics.drawLine(a.getX(), a.getY(), b.getX(), b.getY());
		}
		graphics.setStroke(stroke);
		graphics.setClip(clip);
	}

	private static List<String> wrap(String text)
	{
		List<String> lines = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" "))
		{
			if (line.length() > 0 && line.length() + 1 + word.length() > WRAP)
			{
				lines.add(line.toString());
				line.setLength(0);
			}
			if (line.length() > 0) line.append(' ');
			line.append(word);
		}
		if (line.length() > 0) lines.add(line.toString());
		return lines;
	}

	private List<String> pathRows(int nextPoint, int n, List<PathStep> path, int pathIndex)
	{
		List<String> rows = new ArrayList<>(Arrays.asList("Shortest path:",
			n < 0 ? "Unused target" : ("Step " + n + " of " + path.size())));
		if (nextPoint != WorldPointUtil.UNDEFINED)
		{
			PathStep currentStep = path.get(pathIndex);
			PathStep nextStep = annotator.nextPathStep(path, pathIndex);
			for (Transport transport : annotator.transportsForEdge(currentStep, nextStep))
			{
				String displayInfo = annotator.formatTransportDisplay(transport);
				if (displayInfo != null && !displayInfo.isEmpty())
				{
					// Check if this transport goes to POH - if so, look ahead to find the exit
					// transport
					String pohExitSuffix = OverlayDrawing.pohExitSuffix(annotator, nextPoint, path, pathIndex);
					if (pohExitSuffix != null)
					{
						displayInfo = displayInfo + pohExitSuffix;
					}
					rows.add(displayInfo);
					break;
				}
			}
		}

		return rows;
	}
}
