package shortestpath.api;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.AllArgsConstructor;
import lombok.Getter;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.PathfinderConfig;
import shortestpath.pathfinder.ViaRoute;
import shortestpath.presentation.PathAnnotator;
import shortestpath.presentation.RouteExplanations;
import shortestpath.presentation.WhyNotCandidates;
import shortestpath.scheduler.PathScheduler;
import shortestpath.transport.Transport;
import shortestpath.widgets.WidgetGeometry;

/**
 * The world map's "why not?" answers for the active route, shared by hovering and the right-click
 * menu. Hovering asks for a preview: the answer and the route through the transport, not shown.
 * Choosing "Why not" in the menu shows that route, without searching again when the hover already
 * found it. Answers are kept until the route changes. Client thread only.
 */
@Singleton
public class WhyNotQueries
{
	/** An answer, with the route through the transport when there is one. */
	@AllArgsConstructor
	@Getter
	public static final class Answer
	{
		private final String text;
		/** The route found but not shown, or null. */
		private final ViaRoute preview;
	}

	/** How many choices one spot offers, nearest first. */
	private static final int MAX_CHOICES = 6;
	/**
	 * How far from the mouse, in pixels of the map, a transport may be to be offered. Generous, so
	 * pointing at the game's own map icon reaches a transport a few tiles from it.
	 */
	private static final int PIXELS = 24;
	/** The smallest search radius in tiles, for when the map is zoomed right in. */
	private static final int MIN_RADIUS = 2;

	private final Client client;
	private final PathScheduler scheduler;
	private final PathAnnotator annotator;
	private final WidgetGeometry geometry;
	// The choices under the mouse, kept while it stays on one map tile at one zoom.
	private int choicesAt = WorldPointUtil.UNDEFINED;
	private float choicesZoom;
	private ActiveSearch choicesFor;
	private List<WhyNotCandidates.Choice> choices = List.of();
	private final Map<String, Answer> answers = new HashMap<>();
	private ActiveSearch answersFor;
	/** The choice a hover is waiting on, so an older hover's search can stop. */
	private volatile String wanted;
	private String pending;

	@Inject
	WhyNotQueries(Client client, PathScheduler scheduler, PathAnnotator annotator, WidgetGeometry geometry)
	{
		this.client = client;
		this.scheduler = scheduler;
		this.annotator = annotator;
		this.geometry = geometry;
	}

	/**
	 * The choices for the open world map's spot under the mouse, nearest first, once the route is
	 * found: the journeys landing or leaving there, less those for other worlds or leaving the target.
	 */
	public List<WhyNotCandidates.Choice> underMouse()
	{
		ActiveSearch search = routedSearch();
		if (search == null || client.getWorldMap() == null)
		{
			return List.of();
		}
		int spot = geometry.calculateMapPoint(client.getMouseCanvasPosition().getX(),
			client.getMouseCanvasPosition().getY());
		float zoom = client.getWorldMap().getWorldMapZoom();
		if (spot == choicesAt && zoom == choicesZoom && search == choicesFor)
		{
			return choices;
		}
		choicesAt = spot;
		choicesZoom = zoom;
		choicesFor = search;
		choices = new ArrayList<>();
		PathfinderConfig config = annotator.getPathfinderConfig();
		if (spot == WorldPointUtil.UNDEFINED || config == null)
		{
			return choices;
		}
		int radius = Math.max(MIN_RADIUS, Math.round(PIXELS / Math.max(zoom, 0.1f)));
		for (WhyNotCandidates.Choice choice : WhyNotCandidates.near(WorldPointUtil.unpackWorldX(spot),
			WorldPointUtil.unpackWorldY(spot), radius, annotator.getAllDisplayTransports(),
			annotator.getAllTeleports(), transport -> RouteExplanations.offered(config, transport), MAX_CHOICES))
		{
			if (RouteExplanations.worthAsking(search, choice)) choices.add(choice);
		}
		return choices;
	}

	/** The search whose route the answers are about, once it has one; null otherwise. */
	public ActiveSearch routedSearch()
	{
		ActiveSearch search = scheduler.getActiveSearch();
		boolean routed = search != null && search.isDone() && search.getResult() != null
			&& search.getResult().isReached();
		if (search != answersFor)
		{
			answers.clear();
			answersFor = search;
			pending = null;
		}
		return routed ? search : null;
	}

	/** The answer for {@code choice}, if known. */
	public Answer answer(WhyNotCandidates.Choice choice)
	{
		return routedSearch() == null ? null : answers.get(key(choice));
	}

	/** Whether {@code choice}'s preview search is running. */
	public boolean isPending(WhyNotCandidates.Choice choice)
	{
		return key(choice).equals(pending);
	}

	/**
	 * Answers {@code choice} for a hover: at once when it is on the route or can't be used, else
	 * by a preview search, which stops if the hover moves to another choice first.
	 */
	public void preview(WhyNotCandidates.Choice choice)
	{
		ActiveSearch search = routedSearch();
		PathfinderConfig config = annotator.getPathfinderConfig();
		String key = key(choice);
		wanted = key;
		if (search == null || config == null || answers.containsKey(key) || key.equals(pending))
		{
			return;
		}
		List<Transport> usable = new ArrayList<>();
		String immediate = RouteExplanations.immediate(search, config, choice, usable);
		if (immediate != null)
		{
			answers.put(key, new Answer(immediate, null));
			return;
		}
		pending = key;
		scheduler.previewVia(usable, () -> !key.equals(wanted), (searched, via) ->
		{
			if (key.equals(pending)) pending = null;
			if (searched != answersFor || via.getOutcome() == ViaRoute.Outcome.CANCELLED) return;
			answers.put(key, new Answer(RouteExplanations.answer(searched, config, choice.getName(), usable, via),
				via.getRoute() == null ? null : via));
		});
	}

	/** The hover has left every choice: a running preview may stop. */
	public void hoverCleared()
	{
		wanted = null;
	}

	/** Answers {@code choice} in chat, showing the route through it: the menu's "Why not". */
	public void ask(WhyNotCandidates.Choice choice)
	{
		ActiveSearch search = routedSearch();
		PathfinderConfig config = annotator.getPathfinderConfig();
		if (search == null || config == null)
		{
			return;
		}
		String name = choice.getName();
		Answer known = answers.get(key(choice));
		if (known != null && known.getPreview() == null)
		{
			say(known.getText());
			return;
		}
		if (known != null)
		{
			scheduler.showVia(known.getPreview(), (searched, via) -> say(known.getText() + RouteExplanations.shownAs(via)));
			return;
		}
		List<Transport> usable = new ArrayList<>();
		String immediate = RouteExplanations.immediate(search, config, choice, usable);
		if (immediate != null)
		{
			say(immediate);
			return;
		}
		scheduler.findVia(usable, (searched, via) -> say(RouteExplanations.answer(searched, config, name, usable, via)));
	}

	private void say(String message)
	{
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", message, null);
	}

	/** Choices are named per spot, so the name and the first transport identify one. */
	public static String key(WhyNotCandidates.Choice choice)
	{
		Transport first = choice.getTransports().get(0);
		return choice.getName() + "|" + first.getOrigin() + "|" + first.getDestination() + "|" + choice.isLeaving();
	}
}
