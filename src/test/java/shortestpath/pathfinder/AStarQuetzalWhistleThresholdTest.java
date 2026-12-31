package shortestpath.pathfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import org.junit.Test;
import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.sailing.PreparedSailingCapability;
import shortestpath.settings.TeleportationItem;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

/**
 * The Quetzal Whistle Threshold setting: how many extra tiles the whistle must save to be preferred
 * over a landing site.
 *
 * <p>From one tile beside the Aldarin landing site to the Hunter Guild, walking there and flying costs
 * 1 + 6 ticks and the whistle costs 4, so the whistle saves 3.
 */
public class AStarQuetzalWhistleThresholdTest
{
	private static final int BESIDE_ALDARIN_LANDING_SITE = WorldPointUtil.packWorldPoint(1390, 2901, 0);
	private static final int HUNTER_GUILD = WorldPointUtil.packWorldPoint(1585, 3053, 0);

	@Test
	public void whistleIsUsedWhenItSavesMoreThanTheThreshold()
	{
		assertEquals(List.of(TransportType.QUETZAL_WHISTLE), transportsUsed(ItemID.HG_QUETZALWHISTLE_BASIC, 2));
	}

	@Test
	public void landingSiteIsUsedWhenTheWhistleSavesLessThanTheThreshold()
	{
		assertEquals(List.of(TransportType.QUETZAL), transportsUsed(ItemID.HG_QUETZALWHISTLE_BASIC, 4));
	}

	@Test
	public void thresholdAppliesToTheWhistleThatIsNotConsumed()
	{
		int whistle = ItemID.HG_QUETZALWHISTLE_PERFECTED_INFINITE;
		assertEquals(List.of(TransportType.QUETZAL_WHISTLE), transportsUsed(whistle, 2));
		assertEquals(List.of(TransportType.QUETZAL), transportsUsed(whistle, 4));
	}

	private static List<TransportType> transportsUsed(int whistle, int threshold)
	{
		AStarPathfinder search = new AStarPathfinder(config(whistle, threshold), TestWorldData::routingStatic, null,
			BESIDE_ALDARIN_LANDING_SITE, Targets.at(Set.of(HUNTER_GUILD)), null, 1, PreparedSailingCapability.NONE);
		search.run();
		assertTrue(search.getResult().isReached());
		return search.getPath().stream().map(PathStep::getTransport).filter(Objects::nonNull)
			.map(Transport::getType).collect(Collectors.toList());
	}

	private static PathfinderConfig config(int whistle, int threshold)
	{
		Client client = mock(Client.class);
		ItemContainer inventory = mock(ItemContainer.class);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getClientThread()).thenReturn(Thread.currentThread());
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(99);
		doReturn(new Item[]{new Item(whistle, 1)}).when(inventory).getItems();
		doReturn(inventory).when(client).getItemContainer(InventoryID.INV);

		TestShortestPathConfig settings = new TestShortestPathConfig();
		settings.set("calculationCutoff", 500);
		settings.set("useTeleportationItems", TeleportationItem.INVENTORY);
		settings.set("useQuetzals", true);
		settings.set("costQuetzals", 0);
		settings.set("costConsumableTeleportationItems", 0);
		settings.set("costQuetzalWhistle", threshold);

		PathfinderConfig config = new TestPathfinderConfig(client, settings, QuestState.FINISHED, true, true);
		config.refresh();
		return config;
	}
}
