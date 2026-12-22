package shortestpath.poh;

import java.util.*;
import javax.inject.*;
import lombok.RequiredArgsConstructor;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.PluginMessage;
import shortestpath.scheduler.RefreshCoordinator;
import shortestpath.settings.*;

/**
 * Reads what is built in the player's own house from the optional POH API plugin
 * (https://github.com/Liinuswiberg/runelite-poh-api) into {@link Settings} as detected values.
 * Without that plugin nothing answers, and the configured house settings apply.
 */
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PohApiClient
{
	private static final String NAMESPACE = "poh-api";
	/** What POH API calls the constants it names differently. */
	private static final Map<String, String> NAMES = Map.of("WATCHTOWER", "YANILLE", "GLORY", "AMULET_OF_GLORY");

	private final EventBus eventBus;
	private final ClientThread clientThread;
	private final Settings settings;
	private final RefreshCoordinator coordinator;

	/** Forgets the house and asks for the current account's; the answer arrives before this returns. */
	public void refresh()
	{
		clientThread.invoke(() ->
		{
			detected(Map.of());
			if (settings.bool(ConfigKey.USE_POH_API))
			{
				eventBus.post(new PluginMessage(NAMESPACE, "get-teleports"));
			}
		});
	}

	public void onPluginMessage(PluginMessage event)
	{
		// Other plugins' messages may carry no data at all
		if (!NAMESPACE.equals(event.getNamespace()) || !settings.bool(ConfigKey.USE_POH_API))
		{
			return;
		}
		Object teleports = event.getData().get("teleports");
		if (teleports instanceof Map)
		{
			detected(parse((Map<?, ?>) teleports));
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
}
