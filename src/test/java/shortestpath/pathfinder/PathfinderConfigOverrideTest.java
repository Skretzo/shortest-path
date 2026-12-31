package shortestpath.pathfinder;

import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import shortestpath.TestShortestPathConfig;
import shortestpath.requirement.model.Unlock;
import shortestpath.settings.Settings;
import shortestpath.settings.TeleportationItem;
import shortestpath.settings.TestSettings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.when;

/**
 * The injected {@link Settings} override map must reach every overridable read
 * in {@link PathfinderConfig#refresh()}, while the deliberately raw reads
 * (backend, cutoff, POH set copies) keep ignoring payloads.
 */
@RunWith(MockitoJUnitRunner.class)
public class PathfinderConfigOverrideTest
{
	@Mock
	private Client client;
		private TestShortestPathConfig config = new TestShortestPathConfig();

	private Settings settings;
	private PathfinderConfig pathfinderConfig;

	@Before
	public void setup()
	{
		when(client.getClientThread()).thenReturn(Thread.currentThread());
		// A configured mode without bank items, so only an override can turn the bank path on
		config.setUseTeleportationItemsValue(TeleportationItem.INVENTORY_NON_CONSUMABLE);
		settings = TestSettings.wrap(config);
		pathfinderConfig = new PathfinderConfig(client, settings);
	}

	@Test
	public void overridePayloadReachesRefreshFields()
	{
		settings.applyOverrides(Map.of(
			"unreachableTargetDistanceThreshold", 250,
			"aStarHeuristicWeight", 250,
			"costBankVisit", 9,
			"bankTeleportItems", "All",
			"unlockCanoeAxe", true));

		pathfinderConfig.refresh();

		assertEquals(250, pathfinderConfig.getUnreachableTargetDistance());
		assertEquals(2.5, pathfinderConfig.getAStarHeuristicWeight(), 0.0);
		assertEquals(9, pathfinderConfig.getBankVisitCost());
		assertTrue(pathfinderConfig.isBankPathEnabled());
		assertTrue(pathfinderConfig.getUnlocks().contains(Unlock.CANOE_AXE));
	}

	@Test
	public void theRemovedBankPathOverrideIsIgnored()
	{
		settings.applyOverrides(Map.of("includeBankPath", true));

		pathfinderConfig.refresh();

		assertFalse(pathfinderConfig.isBankPathEnabled());
	}

	@Test
	public void overridesReachEveryRoutingRead()
	{
		config.set("calculationCutoff", 5);
		settings.applyOverrides(Map.of(
			"calculationCutoff", 99));

		pathfinderConfig.refresh();

		assertEquals(99L * Constants.GAME_TICK_LENGTH, pathfinderConfig.getCalculationCutoffMillis());
	}

	@Test
	public void clearedOverridesReturnToConfiguredValues()
	{
		settings.applyOverrides(Map.of("unreachableTargetDistanceThreshold", 250));
		settings.clearOverrides();
		config.set("unreachableTargetDistanceThreshold", 42);

		pathfinderConfig.refresh();

		assertEquals(42, pathfinderConfig.getUnreachableTargetDistance());
		assertFalse(pathfinderConfig.isBankPathEnabled());
	}
}
