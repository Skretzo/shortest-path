package shortestpath.overlay;

import shortestpath.settings.ConfigKey;
import com.google.inject.Inject;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.function.ToIntFunction;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.ui.*;
import net.runelite.client.ui.overlay.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.*;
import shortestpath.presentation.RoutePlan;
import shortestpath.presentation.RoutePlanner;

@Singleton
public class PathMapTooltipOverlay extends Overlay
{
	private final Client client;
	private final shortestpath.scheduler.PathScheduler scheduler;
	private final shortestpath.settings.Settings settings;
	private final RoutePlanner planner;
	private final WorldMapCanvas canvas;
	private ToIntFunction<List<String>> extraMapTooltip = rows -> WorldPointUtil.UNDEFINED;

	@Inject
	private PathMapTooltipOverlay(Client client, shortestpath.scheduler.PathScheduler scheduler, shortestpath.settings.Settings settings, RoutePlanner planner, WorldMapCanvas canvas)
	{
		this.client = client;
		this.scheduler = scheduler;
		this.settings = settings;
		this.planner = planner;
		this.canvas = canvas;
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_HIGHEST);
		setLayer(OverlayLayer.MANUAL);
		drawAfterInterface(InterfaceID.WORLDMAP);
	}

	public void setExtraMapTooltip(ToIntFunction<List<String>> extraMapTooltip)
	{
		this.extraMapTooltip = extraMapTooltip;
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		Rectangle bounds = canvas.bounds();
		if (bounds == null)
		{
			return null;
		}

		Point cursorPos = client.getMouseCanvasPosition();
		int point = WorldPointUtil.UNDEFINED;
		List<String> rows = new ArrayList<>();
		ActiveSearch search = scheduler.getActiveSearch();
		if (settings.bool(ConfigKey.DRAW_MAP) && search != null)
		{
			List<PathStep> path = search.getPath();
			for (int i = 0; i < path.size() && point == WorldPointUtil.UNDEFINED; i++)
			{
				int nextPoint = WorldPointUtil.UNDEFINED;
				if (path.size() > i + 1)
				{
					nextPoint = path.get(i + 1).getPackedPosition();
				}
				if (canvas.isHovered(path.get(i).getPackedPosition(), cursorPos))
				{
					point = path.get(i).getPackedPosition();
					rows.addAll(pathRows(nextPoint, i + 1, path, i, planner.planFor(search)));
				}
			}
			for (int target : search.getTargets().points())
			{
				if (point == WorldPointUtil.UNDEFINED && !path.isEmpty()
					&& target != path.get(path.size() - 1).getPackedPosition() && canvas.isHovered(target, cursorPos))
				{
					point = target;
					rows.addAll(pathRows(WorldPointUtil.UNDEFINED, -1, path, -1, null));
				}
			}
		}

		int extraPoint = extraMapTooltip.applyAsInt(rows);
		if (point == WorldPointUtil.UNDEFINED)
		{
			point = extraPoint;
		}

		if (!rows.isEmpty())
		{
			canvas.drawTooltip(graphics, bounds, canvas.x(point), canvas.y(point), rows);
		}

		return null;
	}

	private List<String> pathRows(int nextPoint, int n, List<PathStep> path, int pathIndex, RoutePlan plan)
	{
		List<String> rows = new ArrayList<>(Arrays.asList("Shortest path:",
			n < 0 ? "Unused target" : ("Step " + n + " of " + path.size())));
		if (nextPoint != WorldPointUtil.UNDEFINED && plan != null)
		{
			for (RoutePlan.Hint hint : plan.hints)
			{
				if (hint.index == pathIndex && !hint.labels.isEmpty())
				{
					rows.add(hint.labels.get(0));
					break;
				}
			}
		}

		return rows;
	}
}
