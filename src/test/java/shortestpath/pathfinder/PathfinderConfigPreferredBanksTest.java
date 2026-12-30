package shortestpath.pathfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.when;

import net.runelite.api.Client;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.astar.PreparedRoutingAccount;
import shortestpath.settings.PreferredBank;
import shortestpath.settings.TestSettings;

/** The preferredBank and costOtherBanks settings reach the account the search runs on. */
@RunWith(MockitoJUnitRunner.class)
public class PathfinderConfigPreferredBanksTest
{
	private static final int CASTLE_WARS = WorldPointUtil.packWorldPoint(2443, 3083, 0);
	private static final int SEERS_VILLAGE = WorldPointUtil.packWorldPoint(2724, 3493, 0);

	@Mock
	private Client client;
	private final TestShortestPathConfig config = new TestShortestPathConfig();
	private PathfinderConfig pathfinderConfig;

	@Before
	public void setup()
	{
		when(client.getClientThread()).thenReturn(Thread.currentThread());
		config.set("costBankVisit", 2);
		config.set("costOtherBanks", 15);
		pathfinderConfig = new PathfinderConfig(client, TestSettings.wrap(config));
	}

	@Test
	public void otherBanksCostTheThresholdMore()
	{
		config.set("preferredBank", PreferredBank.CASTLE_WARS);
		PreparedRoutingAccount account = account();
		assertEquals(2, account.bankVisitCost(CASTLE_WARS));
		assertEquals(17, account.bankVisitCost(SEERS_VILLAGE));
	}

	@Test
	public void noPreferredBankChargesEveryBankTheSame()
	{
		PreparedRoutingAccount account = account();
		assertEquals(2, account.bankVisitCost(CASTLE_WARS));
		assertEquals(2, account.bankVisitCost(SEERS_VILLAGE));
	}

	/** Standing beside a bank never sends the route to a preferred one further away. */
	@Test
	public void aBankNearTheStartCountsAsPreferred()
	{
		config.set("preferredBank", PreferredBank.CASTLE_WARS);
		pathfinderConfig.refresh();
		int besideSeers = WorldPointUtil.packWorldPoint(2724, 3488, 0);
		assertEquals(2, pathfinderConfig.prepareAStarRoutingAccount(false, besideSeers).bankVisitCost(SEERS_VILLAGE));
		int pastTheThreshold = WorldPointUtil.packWorldPoint(2724, 3475, 0);
		assertEquals(17, pathfinderConfig.prepareAStarRoutingAccount(false, pastTheThreshold).bankVisitCost(SEERS_VILLAGE));
		assertEquals("another floor is not near", 17,
			pathfinderConfig.prepareAStarRoutingAccount(false, WorldPointUtil.packWorldPoint(2724, 3488, 1))
				.bankVisitCost(SEERS_VILLAGE));
	}

	/** Plugin queries sent together share one account; it is prepared again for other needs and after a refresh. */
	@Test
	public void theAccountIsKeptUntilTheNextRefresh()
	{
		PreparedRoutingAccount account = account();
		assertSame(account, pathfinderConfig.prepareAStarRoutingAccount(false, WorldPointUtil.UNDEFINED));
		assertNotSame("for targets that need a bank", account,
			pathfinderConfig.prepareAStarRoutingAccount(true, WorldPointUtil.UNDEFINED));
		assertNotSame("refreshed since", account, account());
	}

	private PreparedRoutingAccount account()
	{
		pathfinderConfig.refresh();
		return pathfinderConfig.prepareAStarRoutingAccount(false, WorldPointUtil.UNDEFINED);
	}
}
