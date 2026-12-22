package shortestpath.poh;

import java.util.*;
import javax.inject.*;
import lombok.*;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.PluginMessage;
import shortestpath.Util;
import shortestpath.pathfinder.*;
import shortestpath.scheduler.*;
import shortestpath.settings.*;
import shortestpath.transport.Transport;

/**
 * Talks to the optional POH API plugin (https://github.com/Liinuswiberg/runelite-poh-api): reads what
 * is built in the player's own house into {@link Settings} as detected values, and while the player is
 * in the house, asks it to show the way to the teleport the route leaves by. Without that plugin
 * nothing answers, and the configured house settings apply.
 */
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PohApiClient
{
	private static final String NAMESPACE = "poh-api";
	private static final String ID = "shortest-path";
	/** What POH API calls the constants it names differently. */
	private static final Map<String, String> NAMES = Map.of("WATCHTOWER", "YANILLE", "GLORY", "AMULET_OF_GLORY");
	/** The request that shows each house teleport, by its display info. */
	private static final Map<String, Map<String, Object>> TARGETS = targets();

	private final EventBus eventBus;
	private final ClientThread clientThread;
	private final Settings settings;
	private final RefreshCoordinator coordinator;
	private final PathScheduler scheduler;
	private Map<String, Object> request = Map.of();
	/** Whether POH API is showing the teleport, which makes this plugin's own exit text redundant. */
	@Getter
	private volatile boolean guiding;

	@SneakyThrows
	private static Map<String, Map<String, Object>> targets()
	{
		Map<String, Map<String, Object>> targets = new HashMap<>();
		Util.each("/poh-api-targets.tsv", (line, cols) ->
		{
			Map<String, Object> data = new HashMap<>(Map.of("requestId", ID, "target", cols[1], "timeoutSeconds", 3600));
			if (!cols[2].isEmpty())
			{
				data.put("destination", cols[2]);
			}
			targets.put(cols[0], data);
		});
		return targets;
	}

	/** Forgets the house and asks for the current account's; the answer arrives before this returns. */
	public void refresh()
	{
		clientThread.invoke(() ->
		{
			show(Map.of());
			detected(Map.of());
			if (settings.bool(ConfigKey.USE_POH_API))
			{
				eventBus.post(new PluginMessage(NAMESPACE, "get-teleports"));
			}
		});
	}

	/** Follows the route: called every tick with where the player is. */
	public void update(int location)
	{
		ActiveSearch search = scheduler.getActiveSearch();
		boolean guide = search != null && PohService.isInsidePoh(location) && settings.bool(ConfigKey.USE_POH_API);
		// While the route is recalculated, the old way stays
		if (!guide || search.isDone())
		{
			show(guide ? exit(search.getPath()) : Map.of());
		}
	}

	public void onPluginMessage(PluginMessage event)
	{
		if (!NAMESPACE.equals(event.getNamespace()))
		{
			return;
		}
		Map<String, Object> data = event.getData();
		if ("guide-status".equals(event.getName()) && ID.equals(data.get("requestId")))
		{
			// Without a path, the teleport itself is still marked
			guiding = Set.of("shown", "no-path").contains(data.get("status"));
		}
		else if (data.get("teleports") instanceof Map && settings.bool(ConfigKey.USE_POH_API))
		{
			detected(parse((Map<?, ?>) data.get("teleports")));
		}
	}

	private void detected(Map<ConfigKey, Object> values)
	{
		if (settings.setDetected(values))
		{
			coordinator.houseChanged();
		}
	}

	/** Fields that are missing, or not what the setting takes, are left to the configured setting. */
	static Map<ConfigKey, Object> parse(Map<?, ?> teleports)
	{
		Map<ConfigKey, Object> values = new HashMap<>();
		values.put(ConfigKey.USE_POH_FAIRY_RING, teleports.get("fairyRing"));
		values.put(ConfigKey.USE_POH_SPIRIT_TREE, teleports.get("spiritTree"));
		values.put(ConfigKey.USE_POH_OBELISK, teleports.get("obelisk"));
		values.put(ConfigKey.POH_NEXUS_PORTALS,
			built(PohNexusPortal.class, teleports.get("portals"), teleports.get("portalNexusDestinations")));
		values.put(ConfigKey.POH_MOUNTED_ITEMS,
			built(PohMountedItem.class, teleports.get("mountedItems"), teleports.get("mountedCapes")));
		for (JewelleryBoxTier tier : JewelleryBoxTier.values())
		{
			if (String.valueOf(teleports.get("jewelleryBox")).startsWith(tier.name()))
			{
				values.put(ConfigKey.POH_JEWELLERY_BOX_TIER, tier);
			}
		}
		return values;
	}

	private static <E extends Enum<E>> Set<E> built(Class<E> type, Object... lists)
	{
		Set<Object> names = new HashSet<>();
		for (Object list : lists)
		{
			if (!(list instanceof Collection))
			{
				return null;
			}
			names.addAll((Collection<?>) list);
		}
		Set<E> built = EnumSet.allOf(type);
		built.removeIf(value -> !names.contains(NAMES.getOrDefault(value.name(), value.name())));
		return built;
	}

	private void show(Map<String, Object> target)
	{
		if (!request.equals(target))
		{
			request = target;
			guiding = false;
			eventBus.post(target.isEmpty() ? new PluginMessage(NAMESPACE, "clear", Map.of("requestId", ID))
				: new PluginMessage(NAMESPACE, "path", target));
		}
	}

	/** The first way out of the house on the route, or empty when it is not in the house, such as a spell. */
	private static Map<String, Object> exit(List<PathStep> path)
	{
		boolean inside = false;
		for (PathStep step : path)
		{
			boolean stepInside = PohService.isInsidePoh(step.getPackedPosition());
			if (inside && !stepInside)
			{
				Transport exit = step.getTransport();
				return exit == null || exit.getOrigin() == Transport.UNDEFINED_ORIGIN ? Map.of()
					: TARGETS.getOrDefault(exit.getDisplayInfo(), Map.of());
			}
			inside = stepInside;
		}
		return Map.of();
	}
}
