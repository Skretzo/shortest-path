package shortestpath.api;

import shortestpath.settings.ConfigKey;
import java.util.*;
import java.util.function.Consumer;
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
import shortestpath.settings.RespawnPoint;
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
 * on the pathfinder completion path.
 *
 * <p>This package is a leaf: nothing here may reference the plugin type.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PluginMessageHandler implements QueryResponder
{
	private static final String PLUGIN_MESSAGE_PATH = "path";
	private static final String PLUGIN_MESSAGE_CLEAR = "clear";
	private static final String PLUGIN_MESSAGE_START = "start";
	private static final String PLUGIN_MESSAGE_TARGET = "target";
	private static final String PLUGIN_MESSAGE_CONFIG_OVERRIDE = "config";
	private static final String PLUGIN_MESSAGE_TRANSPORTS = "transports";
	private static final String PLUGIN_MESSAGE_QUERY = "query";
	private static final String PLUGIN_MESSAGE_RESULT = "result";
	private static final String PLUGIN_MESSAGE_GET_TARGET = "getTarget";
	private static final String PLUGIN_MESSAGE_CURRENT_TARGET = "currentTarget";
	private static final String PLUGIN_MESSAGE_ID = "id";
	private static final String PLUGIN_MESSAGE_BANK_VISITED = "bankVisited";
	private static final String PLUGIN_MESSAGE_TARGET_STATUS = "targetStatus";
	private static final String PLUGIN_MESSAGE_MISSING_ITEMS = "missingItems";

	private final Client client;
	private final ClientThread clientThread;
	private final EventBus eventBus;
	private final PathScheduler scheduler;
	private final RefreshCoordinator coordinator;
	private final Settings settings;
	private final PathAnnotator annotator;

	/**
	 * The inbound action dispatch: message name to its handler. Lookup — not
	 * iteration — dispatches, so an unmatched action falls through to silence
	 * exactly as the former chain's absent {@code else} did.
	 */
	private final Map<String, Consumer<PluginMessage>> actions = Map.of(
		PLUGIN_MESSAGE_PATH, this::onPathMessage,
		PLUGIN_MESSAGE_QUERY, this::onQueryMessage,
		PLUGIN_MESSAGE_GET_TARGET, this::onGetTargetMessage,
		PLUGIN_MESSAGE_CLEAR, this::onClearMessage);

	public void onPluginMessage(PluginMessage event)
	{
		if (!Settings.CONFIG_GROUP.equals(event.getNamespace()))
		{
			return;
		}

		Consumer<PluginMessage> handler = actions.get(event.getName());
		if (handler == null)
		{
			return;
		}
		handler.accept(event);
	}

	private void onPathMessage(PluginMessage event)
	{
		Map<String, Object> data = event.getData();
		if (data == null)
		{
			return;
		}
		Object objStart = data.getOrDefault(PLUGIN_MESSAGE_START, null);
		Object objTarget = data.getOrDefault(PLUGIN_MESSAGE_TARGET, null);
		Object objConfigOverride = data.getOrDefault(PLUGIN_MESSAGE_CONFIG_OVERRIDE, null);

		@SuppressWarnings("unchecked")
		Map<String, Object> payloadOverrides = (objConfigOverride instanceof Map<?, ?>) ? ((Map<String, Object>) objConfigOverride) : null;
		if (payloadOverrides != null && !payloadOverrides.isEmpty())
		{
			Map<String, Object> overrides = new HashMap<>(payloadOverrides);
			// respawnPoint replaced the respawnPrifddinas toggle
			if (Boolean.TRUE.equals(overrides.get("respawnPrifddinas")))
			{
				overrides.putIfAbsent("respawnPoint", RespawnPoint.PRIFDDINAS);
			}
			scheduler.withSchedulerLock(() -> settings.applyOverrides(overrides));
		}

		if (objStart == null && objTarget == null)
		{
			return;
		}

		int start = parseStart(objStart);
		Targets targets = decodeTargets(objTarget);
		if (start == WorldPointUtil.UNDEFINED || targets == null)
		{
			return;
		}

		coordinator.targetRequest(start, targets);
	}

	private void onQueryMessage(PluginMessage event)
	{
		Map<String, Object> data = event.getData();
		if (data == null)
		{
			return;
		}
		Object id = data.get(PLUGIN_MESSAGE_ID);
		int start = parseStart(data.get(PLUGIN_MESSAGE_START));
		Targets targets = decodeTargets(data.get(PLUGIN_MESSAGE_TARGET));
		if (start == WorldPointUtil.UNDEFINED || targets == null || targets.isEmpty())
		{
			postQueryFailure(id, "INVALID");
			return;
		}
		scheduler.queryPath(id, start, targets);
	}

	private void onGetTargetMessage(PluginMessage event)
	{
		Map<String, Object> data = event.getData();
		postCurrentTarget(data == null ? null : data.get(PLUGIN_MESSAGE_ID));
	}

	private void onClearMessage(PluginMessage event)
	{
		scheduler.withSchedulerLock(() -> settings.clearOverrides());
		scheduler.setTarget(WorldPointUtil.UNDEFINED);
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
		if (client.getLocalPlayer() != null)
		{
			start = WorldPointUtil.fromLocalInstance(client, client.getLocalPlayer());
		}
		return start;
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
		List<Map<String, Object>> transports = new ArrayList<>();
		for (int i = 0; i < steps.size(); i++)
		{
			path.add(WorldPointUtil.unpackWorldPoint(steps.get(i).getPackedPosition()));
			if (i > 0)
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
		}

		Map<String, Object> data = new HashMap<>();
		data.put(PLUGIN_MESSAGE_ID, id);
		data.put("reached", result.isReached());
		data.put(PLUGIN_MESSAGE_START, WorldPointUtil.unpackWorldPoint(result.getStart()));
		data.put(PLUGIN_MESSAGE_TARGET, WorldPointUtil.unpackWorldPoint(result.getTarget()));
		data.put("path", path);
		data.put(PLUGIN_MESSAGE_TRANSPORTS, transports);
		data.put("closest", WorldPointUtil.unpackWorldPoint(result.getClosestReachedPoint()));
		data.put("cost", result.getPathCost());
		PathTerminationReason reason = result.getTerminationReason();
		data.put("reason", reason == null ? null : reason.name());
		putArrival(data, steps, result.getArrival());
		clientThread.invokeLater(() -> eventBus.post(new PluginMessage(Settings.CONFIG_GROUP, PLUGIN_MESSAGE_RESULT, data)));
	}

	/**
	 * Adds the item fields of a {@code result} message: whether the path visits a bank, and the
	 * reached target's item status and the item groups it is missing. A target that needs no items
	 * has no status.
	 */
	private static void putArrival(Map<String, Object> data, List<PathStep> steps, Arrival arrival)
	{
		boolean requiresItems = arrival != null && arrival.getTarget().hasRequiredItems();
		data.put(PLUGIN_MESSAGE_BANK_VISITED, !steps.isEmpty() && steps.get(steps.size() - 1).getBankVisitState() == BankVisitState.BANKED);
		data.put(PLUGIN_MESSAGE_TARGET_STATUS, requiresItems ? arrival.getStatus().name() : null);
		data.put(PLUGIN_MESSAGE_MISSING_ITEMS,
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
		data.put(PLUGIN_MESSAGE_ID, id);
		data.put("reached", false);
		data.put("path", List.of());
		data.put(PLUGIN_MESSAGE_TRANSPORTS, List.of());
		data.put("reason", reason);
		putArrival(data, List.of(), null);
		clientThread.invokeLater(() -> eventBus.post(new PluginMessage(Settings.CONFIG_GROUP, PLUGIN_MESSAGE_RESULT, data)));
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
		Map<String, Object> data = scheduler.withSchedulerLock(() ->
		{
			ActiveSearch pathfinder = scheduler.getActiveSearch();
			int start = (pathfinder == null) ? WorldPointUtil.UNDEFINED : pathfinder.getStart();
			Targets targets = (pathfinder == null) ? Targets.NONE : pathfinder.getTargets();
			Map<String, Object> overrides =
				settings.getOverrides().isEmpty() ? null : new HashMap<>(settings.getOverrides());

			Map<String, Object> message = new HashMap<>();
			message.put(PLUGIN_MESSAGE_ID, id);
			message.put("set", !targets.isEmpty());
			if (!targets.isEmpty())
			{
				message.put(PLUGIN_MESSAGE_START,
					start == WorldPointUtil.UNDEFINED ? null : WorldPointUtil.unpackWorldPoint(start));
				List<Object> encodedTargets = new ArrayList<>(targets.size());
				for (Target target : targets)
				{
					encodedTargets.add(PluginMessageTargets.encode(target));
				}
				message.put(PLUGIN_MESSAGE_TARGET, encodedTargets);
			}
			if (overrides != null)
			{
				message.put(PLUGIN_MESSAGE_CONFIG_OVERRIDE, overrides);
			}
			return message;
		});
		clientThread.invokeLater(() -> eventBus.post(new PluginMessage(Settings.CONFIG_GROUP, PLUGIN_MESSAGE_CURRENT_TARGET, data)));
	}

	@Override
	public void postPluginMessages()
	{
		ActiveSearch pathfinder = scheduler.getActiveSearch();
		if (pathfinder == null)
		{
			return;
		}
		if (settings.bool(ConfigKey.POST_TRANSPORTS))
		{
			Map<String, Object> data = new HashMap<>();
			List<WorldPoint> transportOrigins = new ArrayList<>();
			List<WorldPoint> transportDestinations = new ArrayList<>();
			List<String> transportObjectInfos = new ArrayList<>();
			List<String> transportDisplayInfos = new ArrayList<>();
			List<PathStep> currentPath = pathfinder.getPath();
			for (int i = 1; i < currentPath.size(); i++)
			{
				PathStep currentStep = currentPath.get(i - 1);
				PathStep nextStep = currentPath.get(i);
				for (Transport transport : annotator.transportsForEdge(currentStep, nextStep))
				{
					transportOrigins.add(WorldPointUtil.unpackWorldPoint(currentStep.getPackedPosition()));
					transportDestinations.add(WorldPointUtil.unpackWorldPoint(nextStep.getPackedPosition()));
					transportObjectInfos.add(transport.getObjectInfo());
					transportDisplayInfos.add(annotator.formatTransportDisplay(transport));
				}
			}
			data.put("origin", transportOrigins);
			data.put("destination", transportDestinations);
			data.put("objectInfo", transportObjectInfos);
			data.put("displayInfo", transportDisplayInfos);
			eventBus.post(new PluginMessage(Settings.CONFIG_GROUP, PLUGIN_MESSAGE_TRANSPORTS, data));
		}
	}
}
