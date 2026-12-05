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
import shortestpath.presentation.WhyNotCandidates;
import shortestpath.scheduler.PathScheduler;
import shortestpath.widgets.WidgetGeometry;

/**
 * Owns the plugin's menu-verb surface: the colour-tagged {@code Set Target}/
 * {@code Set Start}/{@code Clear Path}/{@code Find closest} entries offered on
 * shift-right-click and on the world map, and the click handler that turns a
 * chosen verb into scheduler target/start updates. The verb constants live on
 * this one type so the builder and the click matcher compare the same
 * instances. Selected-tile and minimap reads flow through the widget-geometry
 * seam; destination lookups flow through the annotator's config facade.
 *
 * <p>This package is a leaf: nothing here may reference the plugin type.
 */
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class MenuVerbs
{
	private static final String CLEAR = "Clear";
	private static final String PATH = ColorUtil.wrapWithColorTag("Path", JagexColors.MENU_TARGET);
	private static final String SET = "Set";
	private static final String FIND_CLOSEST = "Find closest";
	private static final String FLASH_ICONS = "Flash icons";
	private static final String START = ColorUtil.wrapWithColorTag("Start", JagexColors.MENU_TARGET);
	private static final String TARGET = ColorUtil.wrapWithColorTag("Target", JagexColors.MENU_TARGET);
	private static final String WHY_NOT = "Why not";

	private final Client client;
	private final PathScheduler scheduler;
	private final PathAnnotator annotator;
	private final WidgetGeometry geometry;
	private final WhyNotQueries queries;

	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		if (client.isKeyPressed(KeyCode.KC_SHIFT)
			&& event.getType() == MenuAction.WALK.getId())
		{
			addSurfaceEntries(event, 1, true);
		}

		final Widget map = client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER);

		if (map != null)
		{
			if (map.getBounds().contains(
				client.getMouseCanvasPosition().getX(),
				client.getMouseCanvasPosition().getY()))
			{
				addSurfaceEntries(event, 0, false);
				addWhyNotEntries(event);
			}
			if (event.getOption().equals(FLASH_ICONS) && annotator.hasDestination(simplify(event.getTarget())))
			{
				addMenuEntry(event, FIND_CLOSEST, event.getTarget(), 1);
			}
		}

		final Shape minimap = geometry.getMinimapClipArea();

		if (minimap != null && scheduler.getActiveSearch() != null
			&& minimap.contains(
			client.getMouseCanvasPosition().getX(),
			client.getMouseCanvasPosition().getY()))
		{
			addMenuEntry(event, CLEAR, PATH, 0);
		}

		if (minimap != null && scheduler.getActiveSearch() != null
			&& ("Floating World Map".equals(Text.removeTags(event.getOption()))
			|| "Close Floating panel".equals(Text.removeTags(event.getOption()))))
		{
			addMenuEntry(event, CLEAR, PATH, 1);
		}
	}

	/**
	 * Offers "Why not" for the journeys landing on or leaving the clicked spot, once the route is
	 * found. Each is answered in chat and, when there is a route, shown as one of the routes.
	 */
	private void addWhyNotEntries(MenuEntryAdded event)
	{
		for (WhyNotCandidates.Choice choice : queries.underMouse())
		{
			String target = ColorUtil.wrapWithColorTag(choice.getName(), JagexColors.MENU_TARGET);
			if (Arrays.stream(client.getMenu().getMenuEntries())
				.anyMatch(e -> e.getOption().equals(WHY_NOT) && e.getTarget().equals(target)))
			{
				continue;
			}
			client.getMenu().createMenuEntry(0)
				.setOption(WHY_NOT)
				.setTarget(target)
				.setType(MenuAction.RUNELITE)
				.onClick(entry -> queries.ask(choice));
		}
	}

	private String simplify(String text)
	{
		return Text.removeTags(text).toLowerCase()
			.replaceAll("[^a-zA-Z ]", "")
			.replace(" ", "_")
			.replace("__", "_");
	}

	private void onMenuOptionClicked(MenuEntry entry)
	{
		ActiveSearch pathfinder = scheduler.getActiveSearch();
		if (entry.getOption().equals(SET) && entry.getTarget().equals(TARGET))
		{
			scheduler.setTarget(geometry.getSelectedWorldPoint());
		}
		else if (entry.getOption().equals(SET) && pathfinder != null && entry.getTarget().equals(TARGET +
			ColorUtil.wrapWithColorTag(" " + (pathfinder.getTargets().size() + 1), JagexColors.MENU_TARGET)))
		{
			scheduler.setTarget(geometry.getSelectedWorldPoint(), true);
		}
		else if (entry.getOption().equals(SET) && entry.getTarget().equals(START))
		{
			scheduler.setStart(geometry.getSelectedWorldPoint());
		}
		else if (entry.getOption().equals(CLEAR) && entry.getTarget().equals(PATH))
		{
			scheduler.setTarget(WorldPointUtil.UNDEFINED);
		}
		else if (entry.getOption().equals(FIND_CLOSEST))
		{
			scheduler.setTargets(annotator.getDestinations(simplify(entry.getTarget())), true);
		}
	}

	/**
	 * The shared emission path for both verb surfaces: the two Set-target
	 * entries, then SET/START on the first defined target (shift-right-click)
	 * or SET/START + CLEAR/PATH on every defined target (world map —
	 * addMenuEntry dedup makes the repeats idempotent). When
	 * {@code clearOnSelectedTile} is set, CLEAR/PATH is instead offered only
	 * when the selected tile sits on the displayed path.
	 */
	private void addSurfaceEntries(MenuEntryAdded event, int position, boolean clearOnSelectedTile)
	{
		ActiveSearch pathfinder = addSetTargetEntries(event, position);
		if (pathfinder == null)
		{
			return;
		}
		for (int target : pathfinder.getTargets().points())
		{
			if (target == WorldPointUtil.UNDEFINED)
			{
				continue;
			}
			addMenuEntry(event, SET, START, position);
			if (clearOnSelectedTile)
			{
				break;
			}
			addMenuEntry(event, CLEAR, PATH, position);
		}
		if (!clearOnSelectedTile)
		{
			return;
		}
		int selectedTile = geometry.getSelectedWorldPoint();
		List<PathStep> path;
		if ((path = pathfinder.getPath()) != null)
		{
			for (PathStep pathStep : path)
			{
				if (pathStep.getPackedPosition() == selectedTile)
				{
					addMenuEntry(event, CLEAR, PATH, position);
					break;
				}
			}
		}
	}

	/**
	 * Offers the two Set-target entries every verb surface shares and hands
	 * back the active search (or null) so the caller can emit its own
	 * Start/Clear verbs.
	 */
	private ActiveSearch addSetTargetEntries(MenuEntryAdded event, int position)
	{
		addMenuEntry(event, SET, TARGET, position);
		ActiveSearch pathfinder = scheduler.getActiveSearch();
		if (pathfinder != null && !pathfinder.getTargets().isEmpty())
		{
			addMenuEntry(event, SET, TARGET + ColorUtil.wrapWithColorTag(" " +
				(pathfinder.getTargets().size() + 1), JagexColors.MENU_TARGET), position);
		}
		return pathfinder;
	}

	private void addMenuEntry(MenuEntryAdded event, String option, String target, int position)
	{
		List<MenuEntry> entries = new LinkedList<>(Arrays.asList(client.getMenu().getMenuEntries()));

		if (entries.stream().anyMatch(e -> e.getOption().equals(option) && e.getTarget().equals(target)))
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
			.onClick(this::onMenuOptionClicked);
	}
}
