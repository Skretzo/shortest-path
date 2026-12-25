package shortestpath.poh;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.PluginMessage;
import shortestpath.TestShortestPathConfig;
import shortestpath.scheduler.PathScheduler;
import shortestpath.scheduler.RefreshCoordinator;
import shortestpath.settings.ConfigKey;
import shortestpath.settings.Settings;

public class PohApiClientTest
{
	private static final Map<String, Object> HOUSE = Map.of(
		"portals", List.of("YANILLE", "BARROWS"),
		"portalNexusDestinations", List.of("VARROCK", "BARROWS", "SOMEWHERE_NEW"),
		"jewelleryBox", "FANCY_JEWELLERY_BOX",
		"mountedItems", List.of("AMULET_OF_GLORY", "XERICS_TALISMAN", "DIGSITE_PENDANT"),
		"mountedCapes", List.of("MYTHICAL_CAPE", "MAX_CAPE"),
		"fairyRing", true,
		"spiritTree", false,
		"obelisk", true);

	private final TestShortestPathConfig config = new TestShortestPathConfig();
	private final Settings settings = Settings.wrap(config);
	private final EventBus eventBus = mock(EventBus.class);
	private final RefreshCoordinator coordinator = mock(RefreshCoordinator.class);
	private PohApiClient client;
	/** What POH API answers with, or null when it is not running. */
	private Map<String, Object> answer;

	@Before
	public void setUp()
	{
		ClientThread clientThread = mock(ClientThread.class);
		doAnswer(i ->
		{
			((Runnable) i.getArgument(0)).run();
			return null;
		}).when(clientThread).invoke(any(Runnable.class));
		client = new PohApiClient(eventBus, clientThread, settings, coordinator, mock(PathScheduler.class));
		doAnswer(i ->
		{
			PluginMessage request = i.getArgument(0);
			assertEquals("poh-api", request.getNamespace());
			assertEquals("get-teleports", request.getName());
			if (answer != null)
			{
				client.onPluginMessage(new PluginMessage("poh-api", "teleports", answer));
			}
			return null;
		}).when(eventBus).post(any());
	}

	@Test
	public void theWholeHouseIsConverted()
	{
		assertEquals(Map.of(
			ConfigKey.POH_NEXUS_PORTALS, Set.of(PohNexusPortal.WATCHTOWER, PohNexusPortal.BARROWS, PohNexusPortal.VARROCK),
			ConfigKey.POH_JEWELLERY_BOX_TIER, JewelleryBoxTier.FANCY,
			ConfigKey.POH_MOUNTED_ITEMS, Set.of(PohMountedItem.values()),
			ConfigKey.USE_POH_FAIRY_RING, true,
			ConfigKey.USE_POH_SPIRIT_TREE, false,
			ConfigKey.USE_POH_OBELISK, true), PohApiClient.parse(HOUSE));
	}

	@Test
	public void anEmptyHouseHasNoTeleports()
	{
		Map<ConfigKey, Object> values = PohApiClient.parse(Map.of("portals", List.of(),
			"portalNexusDestinations", List.of(), "jewelleryBox", "NONE"));
		assertEquals(Set.of(), values.get(ConfigKey.POH_NEXUS_PORTALS));
		assertEquals(JewelleryBoxTier.NONE, values.get(ConfigKey.POH_JEWELLERY_BOX_TIER));
	}

	@Test
	public void missingOrMalformedFieldsAreLeftToTheSettings()
	{
		config.set("usePohFairyRing", true);
		config.set("pohNexusPortals", Set.of(PohNexusPortal.WEISS));
		config.set("pohJewelleryBoxTier", JewelleryBoxTier.BASIC);
		for (Map<String, Object> teleports : List.<Map<String, Object>>of(Map.of(), Map.of("portals", List.of("VARROCK"),
			"jewelleryBox", "GOLDEN_JEWELLERY_BOX", "fairyRing", "no", "mountedItems", 3)))
		{
			settings.setDetected(PohApiClient.parse(teleports));
			assertTrue(settings.bool(ConfigKey.USE_POH_FAIRY_RING));
			assertEquals(Set.of(PohNexusPortal.WEISS), settings.get(ConfigKey.POH_NEXUS_PORTALS));
			assertEquals(JewelleryBoxTier.BASIC, settings.get(ConfigKey.POH_JEWELLERY_BOX_TIER));
			assertEquals(Set.of(PohMountedItem.values()), settings.get(ConfigKey.POH_MOUNTED_ITEMS));
		}
	}

	@Test
	public void switchingToAnAccountWithoutDataForgetsTheHouse()
	{
		answer = Map.of("available", true, "teleports", HOUSE);
		client.refresh();
		assertTrue(settings.bool(ConfigKey.USE_POH_FAIRY_RING));

		answer = Map.of("available", false);
		client.refresh();
		assertFalse(settings.bool(ConfigKey.USE_POH_FAIRY_RING));
	}

	@Test
	public void nothingAnsweringForgetsTheHouse()
	{
		answer = Map.of("teleports", HOUSE);
		client.refresh();
		answer = null;
		client.refresh();
		assertFalse(settings.bool(ConfigKey.USE_POH_FAIRY_RING));
	}

	@Test
	public void withoutPohApiNothingChanges()
	{
		client.refresh();
		verify(coordinator, never()).houseChanged();
	}

	@Test
	public void updatesApplyAndIdenticalOnesDoNotReplan()
	{
		PluginMessage update = new PluginMessage("poh-api", "poh-data-updated", Map.of("teleports", HOUSE));
		client.onPluginMessage(update);
		client.onPluginMessage(update);
		assertEquals(JewelleryBoxTier.FANCY, settings.get(ConfigKey.POH_JEWELLERY_BOX_TIER));
		verify(coordinator, times(1)).houseChanged();
	}

	@Test
	public void turnedOffItForgetsTheHouseAndIgnoresMessages()
	{
		answer = Map.of("teleports", HOUSE);
		client.refresh();
		config.set("usePohApi", false);
		client.refresh();
		client.onPluginMessage(new PluginMessage("poh-api", "poh-data-updated", Map.of("teleports", HOUSE)));
		assertFalse(settings.bool(ConfigKey.USE_POH_FAIRY_RING));
		verify(eventBus, times(1)).post(any());
	}

	@Test
	public void otherMessagesAreIgnored()
	{
		client.onPluginMessage(new PluginMessage("other", "teleports", Map.of("teleports", HOUSE)));
		client.onPluginMessage(new PluginMessage("poh-api", "house-location", Map.of("houseLocation", "RIMMINGTON")));
		verify(coordinator, never()).houseChanged();
	}
}
