package shortestpath.api;

import shortestpath.settings.ConfigKey;
import java.util.*;
import java.util.stream.Collectors;
import javax.inject.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.PluginMessage;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.*;
import shortestpath.presentation.PathAnnotator;
import shortestpath.scheduler.*;
import shortestpath.settings.Settings;
import shortestpath.transport.Transport;

/**
 * Owns the plugin's external plugin-message surface: the dispatch of incoming
 * {@code path}/{@code query}/{@code clear}/{@code getTarget} messages and the
 * serialization of the outgoing {@code result}/{@code currentTarget}/
 * {@code transports} responses. Implements the scheduler's narrow
 * {@link QueryResponder} callback seam so query completions can be answered
 * without the scheduler knowing the wire contract.
 *
 * <p>The annotator/serializer seam is the documented injection point for any
 * future verdict channel — none is wired today; the payload shapes are the
 * live external contract and stay byte-identical.
 *
 * <p>Thread affinity is load-bearing: the serializers that answer scheduler
 * callbacks hop to the client thread via {@code clientThread.invokeLater},
 * while {@link #postPluginMessages()} posts directly because it already runs
 * on the pathfinder completion path, or on the client thread when the player
 * chooses another route.
 *
 * <p>This package is a leaf: nothing here may reference the plugin type.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PluginMessageHandler implements QueryResponder
{
	private final Client client;
	private final ClientThread clientThread;
	private final EventBus eventBus;
	private final PathScheduler scheduler;
	private final RefreshCoordinator coordinator;
	private final Settings settings;
	private final PathAnnotator annotator;

	public void onPluginMessage(PluginMessage event)
	{
		if (!Settings.CONFIG_GROUP.equals(event.getNamespace()))
		{
			return;
		}

		Map<String, Object> data = event.getData();
		switch (event.getName())
		{
			case "path":
				if (data != null)
				{
					onPathMessage(data);
				}
				break;
			case "query":
				if (data != null)
				{
					onQueryMessage(data);
				}
				break;
			case "getTarget":
				postCurrentTarget(data == null ? null : data.get("id"));
				break;
			case "clear":
				scheduler.withSchedulerLock(settings::clearOverrides);
				scheduler.setTarget(WorldPointUtil.UNDEFINED);
				break;
		}
	}

	private void onPathMessage(Map<String, Object> data)
	{
		if (data.get("config") instanceof Map<?, ?>)
		{
			@SuppressWarnings("unchecked")
			Map<String, Object> overrides = new HashMap<>((Map<String, Object>) data.get("config"));
			// respawnPoint replaced the respawnPrifddinas toggle
			if (Boolean.TRUE.equals(overrides.get("respawnPrifddinas")))
			{
				overrides.putIfAbsent("respawnPoint", "Prifddinas");
			}
			scheduler.withSchedulerLock(() -> settings.applyOverrides(overrides));
		}

		if (data.get("start") == null && data.get("target") == null)
		{
			return;
		}

		int start = parseStart(data.get("start"));
		Targets targets = decodeTargets(data.get("target"));
		if (start != WorldPointUtil.UNDEFINED && targets != null)
		{
			coordinator.targetRequest(start, targets);
		}
	}

	private void onQueryMessage(Map<String, Object> data)
	{
		Object id = data.get("id");
		int start = parseStart(data.get("start"));
		Targets targets = decodeTargets(data.get("target"));
		if (start == WorldPointUtil.UNDEFINED || targets == null || targets.isEmpty())
		{
			postQueryFailure(id, "INVALID");
			return;
		}
		scheduler.queryPath(id, start, targets);
	}

	/**
	 * The packed start of a plugin message path, defaulting to the player's location. Inside an
	 * instance this is the real map tile the instance copies, as for every other route start.
	 * {@link WorldPointUtil#UNDEFINED} when there is neither.
	 */
	private int parseStart(Object objStart)
	{
		int start = (objStart instanceof WorldPoint) ? WorldPointUtil.packWorldPoint((WorldPoint) objStart)
			: ((objStart instanceof Integer) ? ((int) objStart) : WorldPointUtil.UNDEFINED);
		if (start != WorldPointUtil.UNDEFINED)
		{
			return realTile(start);
		}
		return client.getLocalPlayer() == null ? start : WorldPointUtil.fromLocalInstance(client, client.getLocalPlayer());
	}

	/**
	 * {@code tile} moved off the instance's own copy of a tile, which is what
	 * {@code getWorldLocation} gives for the player, an NPC or an object inside one and what callers
	 * such as Quest Helper send, onto the real tile it copies. The copy has no collision data, so a
	 * route can never start or end on it. Any other tile is returned unchanged.
	 */
	private int realTile(int tile)
	{
		WorldView view = client.getTopLevelWorldView();
		if (view == null || !view.isInstance() || WorldPointUtil.unpackWorldPlane(tile) != view.getPlane())
		{
			return tile;
		}
		LocalPoint local = LocalPoint.fromWorld(view, WorldPointUtil.unpackWorldX(tile),
			WorldPointUtil.unpackWorldY(tile));
		if (local == null)
		{
			return tile;
		}
		int real = WorldPointUtil.fromLocalInstance(client, local);
		return real == WorldPointUtil.UNDEFINED ? tile : real;
	}

	/**
	 * The targets of a plugin message, with the items each needs on arrival and each on its real
	 * tile (see {@link #realTile}); see {@link PluginMessageTargets}. {@link Targets#NONE} when none
	 * were given, and {@code null} when the value is malformed.
	 */
	private Targets decodeTargets(Object objTarget)
	{
		try
		{
			List<Target> real = new ArrayList<>();
			for (Target target : PluginMessageTargets.decode(objTarget))
			{
				int point = realTile(target.getPoint());
				real.add(target.hasRequiredItems() ? Target.requiring(point, target.getRequiredItems()) : Target.at(point));
			}
			return Targets.of(real);
		}
		catch (IllegalArgumentException e)
		{
			log.warn("Ignoring plugin message with invalid target: {}", e.getMessage());
			return null;
		}
	}

	@Override
	public void postQueryResult(Object id, ActiveSearch query)
	{
		PathfinderResult result = query.getResult();
		if (result == null)
		{
			postQueryFailure(id, "ERROR");
			return;
		}

		List<PathStep> steps = result.getPathSteps();
		List<WorldPoint> path = new ArrayList<>(steps.size());
		for (PathStep step : steps)
		{
			path.add(WorldPointUtil.unpackWorldPoint(step.getPackedPosition()));
		}

		Map<String, Object> data = new HashMap<>();
		data.put("id", id);
		data.put("reached", result.isReached());
		data.put("start", WorldPointUtil.unpackWorldPoint(result.getStart()));
		data.put("target", WorldPointUtil.unpackWorldPoint(result.getTarget()));
		data.put("path", path);
		data.put("transports", transports(steps));
		data.put("closest", WorldPointUtil.unpackWorldPoint(result.getClosestReachedPoint()));
		data.put("cost", result.getPathCost());
		PathTerminationReason reason = result.getTerminationReason();
		data.put("reason", reason == null ? null : reason.name());
		putArrival(data, steps, result.getArrival());
		post("result", data);
	}

	/**
	 * Adds the item fields of a {@code result} message: whether the path visits a bank, and the
	 * reached target's item status and the item groups it is missing. A target that needs no items
	 * has no status.
	 */
	private static void putArrival(Map<String, Object> data, List<PathStep> steps, Arrival arrival)
	{
		boolean requiresItems = arrival != null && arrival.getTarget().hasRequiredItems();
		data.put("bankVisited", !steps.isEmpty() && steps.get(steps.size() - 1).getBankVisitState() == BankVisitState.BANKED);
		data.put("targetStatus", requiresItems ? arrival.getStatus().name() : null);
		data.put("missingItems",
			requiresItems ? PluginMessageTargets.itemIds(arrival.getMissingItems()) : List.of());
	}

	/**
	 * Answers a query that produced no result: a malformed message, a plugin shutdown, a
	 * cancelled search, or a failure while running.
	 */
	@Override
	public void postQueryFailure(Object id, String reason)
	{
		Map<String, Object> data = new HashMap<>();
		data.put("id", id);
		data.put("reached", false);
		data.put("path", List.of());
		data.put("transports", List.of());
		data.put("reason", reason);
		putArrival(data, List.of(), null);
		post("result", data);
	}

	/**
	 * Answers a {@code getTarget} plugin message with a {@code currentTarget} message carrying
	 * the caller's {@code id} and a snapshot of the displayed path's start and targets. This is
	 * a read-only request: it launches no pathfinding work and mutates no state.
	 *
	 * <p>The start/targets/overrides triple is read while holding the scheduler's lock so a
	 * request arriving mid-search sees one consistent snapshot rather than a torn pair; the
	 * lock is released before the response hops to the client thread. When no path is set the
	 * response carries {@code set=false} and no start or target fields.
	 */
	private void postCurrentTarget(Object id)
	{
		Map<String, Object> data = new HashMap<>();
		scheduler.withSchedulerLock(() ->
		{
			ActiveSearch pathfinder = scheduler.getActiveSearch();
			Targets targets = pathfinder == null ? Targets.NONE : pathfinder.getTargets();
			data.put("id", id);
			data.put("set", !targets.isEmpty());
			if (!targets.isEmpty())
			{
				int start = pathfinder.getStart();
				data.put("start", start == WorldPointUtil.UNDEFINED ? null : WorldPointUtil.unpackWorldPoint(start));
				List<Object> encodedTargets = new ArrayList<>();
				for (Target target : targets)
				{
					encodedTargets.add(PluginMessageTargets.encode(target));
				}
				data.put("target", encodedTargets);
			}
			if (!settings.getOverrides().isEmpty())
			{
				data.put("config", new HashMap<>(settings.getOverrides()));
			}
		});
		post("currentTarget", data);
	}

	@Override
	public void postPluginMessages()
	{
		ActiveSearch pathfinder = scheduler.getActiveSearch();
		if (pathfinder != null && settings.bool(ConfigKey.POST_TRANSPORTS))
		{
			List<Map<String, Object>> transports = transports(pathfinder.getPath());
			Map<String, Object> data = new HashMap<>();
			for (String key : List.of("origin", "destination", "objectInfo", "displayInfo"))
			{
				data.put(key, transports.stream().map(transport -> transport.get(key)).collect(Collectors.toList()));
			}
			eventBus.post(new PluginMessage(Settings.CONFIG_GROUP, "transports", data));
		}
	}

	/** Every transport the path takes, or could take on an edge, in path order. */
	private List<Map<String, Object>> transports(List<PathStep> steps)
	{
		List<Map<String, Object>> transports = new ArrayList<>();
		for (int i = 1; i < steps.size(); i++)
		{
			for (Transport transport : annotator.transportsForEdge(steps.get(i - 1), steps.get(i)))
			{
				Map<String, Object> edge = new HashMap<>();
				edge.put("origin", WorldPointUtil.unpackWorldPoint(steps.get(i - 1).getPackedPosition()));
				edge.put("destination", WorldPointUtil.unpackWorldPoint(steps.get(i).getPackedPosition()));
				edge.put("objectInfo", transport.getObjectInfo());
				edge.put("displayInfo", annotator.formatTransportDisplay(transport));
				transports.add(edge);
			}
		}
		return transports;
	}

	private void post(String name, Map<String, Object> data)
	{
		clientThread.invokeLater(() -> eventBus.post(new PluginMessage(Settings.CONFIG_GROUP, name, data)));
	}
}
