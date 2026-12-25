package shortestpath.api;

import java.awt.Shape;
import java.util.*;
import javax.inject.*;
import lombok.RequiredArgsConstructor;
import net.runelite.api.*;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.JagexColors;
import net.runelite.client.util.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.*;
import shortestpath.presentation.PathAnnotator;
import shortestpath.scheduler.PathScheduler;
import shortestpath.widgets.WidgetGeometry;

/**
 * Owns the plugin's menu-verb surface: the colour-tagged {@code Set Target}/
 * {@code Set Start}/{@code Clear Path}/{@code Find closest} entries offered on
 * shift-right-click and on the world map, and the click actions that turn a
 * chosen verb into scheduler target/start updates. Selected-tile and minimap reads flow through the
 * widget-geometry seam; destination lookups flow through the annotator's pathfinder config.
 *
 * <p>This package is a leaf: nothing here may reference the plugin type.
 */
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class MenuVerbs
{
	private static final String SET = "Set";
	private static final String PATH = tag("Path");
	private static final String START = tag("Start");
	private static final String TARGET = tag("Target");

	private final Client client;
	private final PathScheduler scheduler;
	private final PathAnnotator annotator;
	private final WidgetGeometry geometry;

	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		if (client.isKeyPressed(KeyCode.KC_SHIFT) && event.getType() == MenuAction.WALK.getId())
		{
			addSurfaceEntries(event, 1, true);
		}

		Point mouse = client.getMouseCanvasPosition();
		Widget map = client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER);
		if (map != null)
		{
			if (map.getBounds().contains(mouse.getX(), mouse.getY()))
			{
				addSurfaceEntries(event, 0, false);
			}
			if (event.getOption().equals("Flash icons"))
			{
				String destination = Text.removeTags(event.getTarget()).toLowerCase()
					.replaceAll("[^a-zA-Z ]", "").replace(" ", "_").replace("__", "_");
				if (annotator.getPathfinderConfig().hasDestination(destination))
				{
					addMenuEntry(event, "Find closest", event.getTarget(), 1,
						() -> scheduler.setTargets(annotator.getPathfinderConfig().getDestinations(destination), true));
				}
			}
		}

		Shape minimap = geometry.getMinimapClipArea();
		if (minimap != null && scheduler.getActiveSearch() != null)
		{
			if (minimap.contains(mouse.getX(), mouse.getY()))
			{
				addClearEntry(event, 0);
			}
			String option = Text.removeTags(event.getOption());
			if ("Floating World Map".equals(option) || "Close Floating panel".equals(option))
			{
				addClearEntry(event, 1);
			}
		}
	}

	private static String tag(String text)
	{
		return ColorUtil.wrapWithColorTag(text, JagexColors.MENU_TARGET);
	}

	/**
	 * The shared emission path for both verb surfaces: the two Set-target entries, then Start and
	 * Clear while the route has a target. When {@code clearOnSelectedTile} is set, Clear is offered
	 * only when the selected tile sits on the displayed path.
	 */
	private void addSurfaceEntries(MenuEntryAdded event, int position, boolean clearOnSelectedTile)
	{
		addMenuEntry(event, SET, TARGET, position, () -> scheduler.setTarget(geometry.getSelectedWorldPoint()));
		ActiveSearch pathfinder = scheduler.getActiveSearch();
		if (pathfinder == null || pathfinder.getTargets().isEmpty())
		{
			return;
		}
		int targets = pathfinder.getTargets().size();
		addMenuEntry(event, SET, TARGET + tag(" " + (targets + 1)), position, () ->
		{
			// The route can be cleared or changed while the menu is open
			ActiveSearch current = scheduler.getActiveSearch();
			if (current != null && current.getTargets().size() == targets)
			{
				scheduler.setTarget(geometry.getSelectedWorldPoint(), true);
			}
		});
		addMenuEntry(event, SET, START, position, () -> scheduler.setStart(geometry.getSelectedWorldPoint()));
		List<PathStep> path = pathfinder.getPath();
		int selectedTile = clearOnSelectedTile ? geometry.getSelectedWorldPoint() : WorldPointUtil.UNDEFINED;
		if (!clearOnSelectedTile
			|| path != null && path.stream().anyMatch(step -> step.getPackedPosition() == selectedTile))
		{
			addClearEntry(event, position);
		}
	}

	private void addClearEntry(MenuEntryAdded event, int position)
	{
		addMenuEntry(event, "Clear", PATH, position, () -> scheduler.setTarget(WorldPointUtil.UNDEFINED));
	}

	private void addMenuEntry(MenuEntryAdded event, String option, String target, int position, Runnable action)
	{
		if (Arrays.stream(client.getMenu().getMenuEntries())
			.anyMatch(e -> e.getOption().equals(option) && e.getTarget().equals(target)))
		{
			return;
		}

		client.getMenu().createMenuEntry(position)
			.setOption(option)
			.setTarget(target)
			.setParam0(event.getActionParam0())
			.setParam1(event.getActionParam1())
			.setIdentifier(event.getIdentifier())
			.setType(MenuAction.RUNELITE)
			.onClick(entry -> action.run());
	}
}
