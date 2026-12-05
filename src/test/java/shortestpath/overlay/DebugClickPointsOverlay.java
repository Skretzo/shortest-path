package shortestpath.overlay;

import com.google.inject.Inject;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.client.ui.overlay.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.PathStep;
import shortestpath.poh.PohService;
import shortestpath.scheduler.PathScheduler;
import shortestpath.settings.ConfigKey;
import shortestpath.settings.Settings;

public class DebugClickPointsOverlay extends Overlay
{
	private static final Color COLOR_CLICK_POINT = new Color(255, 0, 255, 150);

	private final Client client;
	private final PathScheduler scheduler;
	private final Settings settings;

	@Inject
	DebugClickPointsOverlay(Client client, PathScheduler scheduler, Settings settings)
	{
		this.client = client;
		this.scheduler = scheduler;
		this.settings = settings;
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_LOW + 0.01f);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		ActiveSearch search = scheduler.getActiveSearch();
		// Click points without the path are floating marks, so they follow the same drawTiles
		// gate and POH skip as the path tiles.
		if (settings.bool(ConfigKey.DRAW_TILES) && settings.bool(ConfigKey.DRAW_CLICK_POINTS)
			&& search != null && search.isDone() && !search.isShowingProvisionalPath())
		{
			List<PathStep> path = search.getPath();
			for (int index : search.getClickPoints())
			{
				int point = path.get(index).getPackedPosition();
				if (!PohService.isInsidePoh(WorldPointUtil.unpackWorldX(point),
					WorldPointUtil.unpackWorldY(point)))
				{
					DebugSceneOverlay.fillTile(client, graphics, point, COLOR_CLICK_POINT);
				}
			}
		}

		return null;
	}
}
