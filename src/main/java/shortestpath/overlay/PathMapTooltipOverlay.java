package shortestpath.overlay;

import shortestpath.settings.*;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.function.ToIntFunction;
import javax.inject.*;
import lombok.*;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.ui.*;
import net.runelite.client.ui.overlay.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.*;
import shortestpath.presentation.*;
import shortestpath.scheduler.PathScheduler;

@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PathMapTooltipOverlay extends Overlay
{
	private final Client client;
	private final PathScheduler scheduler;
	private final Settings settings;
	private final RoutePlanner planner;
	private final WorldMapCanvas canvas;
	/** Adds rows of its own and returns the tile they describe; the debug plugin replaces it. */
	@Setter
	private ToIntFunction<List<String>> extraMapTooltip = rows -> WorldPointUtil.UNDEFINED;

	{
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_HIGHEST);
		setLayer(OverlayLayer.MANUAL);
		drawAfterInterface(InterfaceID.WORLDMAP);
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
				if (canvas.isHovered(path.get(i).getPackedPosition(), cursorPos))
				{
					point = path.get(i).getPackedPosition();
					rows.add("Shortest path:");
					rows.add("Step " + (i + 1) + " of " + path.size());
					for (RoutePlan.Hint hint : planner.planFor(search).hints)
					{
						if (hint.index == i && !hint.labels.isEmpty())
						{
							rows.add(hint.labels.get(0));
						}
					}
				}
			}
			for (int target : search.getTargets().points())
			{
				if (point == WorldPointUtil.UNDEFINED && !path.isEmpty()
					&& target != path.get(path.size() - 1).getPackedPosition() && canvas.isHovered(target, cursorPos))
				{
					point = target;
					rows.add("Shortest path:");
					rows.add("Unused target");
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
}
