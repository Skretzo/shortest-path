package shortestpath.requirement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Type;
import java.util.HashMap;
import java.util.Map;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.config.ConfigManager;
import org.junit.Before;
import org.junit.Test;
import shortestpath.TestShortestPathConfig;
import shortestpath.settings.RespawnPoint;
import shortestpath.settings.Settings;

/**
 * The respawn point follows the respawn varbits and the NPC confirmation
 * lines, and is kept per account.
 */
public class RespawnServiceTest
{
	private static final String PLAYER = "Player|";

	private final Map<Integer, Integer> varbits = new HashMap<>();
	private final Map<String, Object> config = new HashMap<>();
	/** Account profile key to that account's stored respawn point. */
	private final Map<String, Object> accounts = new HashMap<>();
	private String account = "main";
	private RespawnService respawn;
	private PlayerStateSource source;

	@Before
	public void setUp() throws Exception
	{
		source = mock(PlayerStateSource.class);
		when(source.varbit(anyInt())).thenAnswer(i -> varbits.getOrDefault(i.<Integer>getArgument(0), 0));

		ConfigManager configManager = mock(ConfigManager.class);
		when(configManager.getConfiguration(anyString(), anyString()))
			.thenAnswer(i -> (String) config.get(i.<String>getArgument(1)));
		when(configManager.getConfiguration(anyString(), anyString(), any(Type.class)))
			.thenAnswer(i -> config.get(i.<String>getArgument(1)));
		doAnswer(i -> config.put(i.getArgument(1), i.getArgument(2)))
			.when(configManager).setConfiguration(anyString(), anyString(), (Object) any());
		doAnswer(i -> config.remove(i.<String>getArgument(1)))
			.when(configManager).unsetConfiguration(anyString(), anyString());
		when(configManager.getRSProfileKey()).thenAnswer(i -> account);
		when(configManager.getRSProfileConfiguration(anyString(), anyString(), any(Type.class)))
			.thenAnswer(i -> account == null ? null : accounts.get(account));
		doAnswer(i -> accounts.put(account, i.getArgument(2)))
			.when(configManager).setRSProfileConfiguration(anyString(), anyString(), (Object) any());

		respawn = new RespawnService(configManager, new Settings(configManager, new TestShortestPathConfig()));
	}

	private RespawnPoint point()
	{
		return (RespawnPoint) config.get("respawnPoint");
	}

	private void ticks(int count)
	{
		for (int i = 0; i < count; i++)
		{
			respawn.onGameTick(source);
		}
	}

	@Test
	public void aRespawnVarbitSetsItsPoint()
	{
		varbits.put(VarbitID.FALADOR_SPAWN, 1);
		ticks(1);
		assertEquals(RespawnPoint.FALADOR, point());
		assertEquals(RespawnPoint.FALADOR, accounts.get("main"));
	}

	@Test
	public void aVarbitPointWhoseVarbitStaysOffBecomesLumbridge()
	{
		config.put("respawnPoint", RespawnPoint.CAMELOT);
		ticks(2);
		assertEquals("a varbit may lag a login or hop", RespawnPoint.CAMELOT, point());
		ticks(1);
		assertEquals(RespawnPoint.LUMBRIDGE, point());
	}

	@Test
	public void aVarbitBackWithinTheSettleTicksKeepsThePoint()
	{
		config.put("respawnPoint", RespawnPoint.EDGEVILLE);
		ticks(2);
		varbits.put(VarbitID.EDGEVILLE_SPAWN, 1);
		ticks(5);
		assertEquals(RespawnPoint.EDGEVILLE, point());
	}

	@Test
	public void pointsWithoutAVarbitSurviveTheVarbitsReadingOff()
	{
		config.put("respawnPoint", RespawnPoint.PRIFDDINAS);
		ticks(10);
		assertEquals(RespawnPoint.PRIFDDINAS, point());
	}

	@Test
	public void npcConfirmationsSetThePointsWithoutAVarbit()
	{
		respawn.onDialogue("Crefydd|Then it shall be so. From now on, you will respawn in Prifddinas.");
		assertEquals(RespawnPoint.PRIFDDINAS, point());
		respawn.onDialogue("Ferox|Fair enough, it has been done.");
		assertEquals(RespawnPoint.FEROX_ENCLAVE, point());
		respawn.onDialogue(PLAYER + "Yes, switch my respawn to Lumbridge.");
		respawn.onDialogue("Ferox|Done.");
		assertEquals(RespawnPoint.LUMBRIDGE, point());
	}

	@Test
	public void feroxDoneWithoutTheLumbridgeChoiceIsIgnored()
	{
		config.put("respawnPoint", RespawnPoint.FEROX_ENCLAVE);
		respawn.onDialogue(PLAYER + "Something else.");
		respawn.onDialogue("Ferox|Done.");
		assertEquals(RespawnPoint.FEROX_ENCLAVE, point());
	}

	@Test
	public void tagsAreStrippedBeforeMatching()
	{
		respawn.onDialogue("Crefydd|Then it shall be so. From now on, you will respawn in <col=0000ff>Prifddinas</col>.");
		assertEquals(RespawnPoint.PRIFDDINAS, point());
	}

	@Test
	public void switchingToPrifddinasFromAVarbitPointIsNotOverriddenByLumbridge()
	{
		config.put("respawnPoint", RespawnPoint.FALADOR);
		ticks(1);
		respawn.onDialogue("Crefydd|Then it shall be so. From now on, you will respawn in Prifddinas.");
		ticks(5);
		assertEquals(RespawnPoint.PRIFDDINAS, point());
	}

	@Test
	public void eachAccountKeepsItsOwnPoint()
	{
		respawn.onDialogue("Crefydd|Then it shall be so. From now on, you will respawn in Prifddinas.");
		account = "alt";
		accounts.put("alt", RespawnPoint.LUMBRIDGE);
		respawn.loadFromProfile();
		assertEquals(RespawnPoint.LUMBRIDGE, point());
		account = "main";
		respawn.loadFromProfile();
		assertEquals(RespawnPoint.PRIFDDINAS, point());
	}

	@Test
	public void anAccountSeenFirstKeepsTheCurrentPoint()
	{
		config.put("respawnPoint", RespawnPoint.FEROX_ENCLAVE);
		account = "new";
		respawn.loadFromProfile();
		assertEquals(RespawnPoint.FEROX_ENCLAVE, point());
		assertEquals(RespawnPoint.FEROX_ENCLAVE, accounts.get("new"));
	}

	@Test
	public void nothingIsStoredPerAccountWithoutAnAccount()
	{
		account = null;
		respawn.loadFromProfile();
		respawn.onDialogue("Crefydd|Then it shall be so. From now on, you will respawn in Prifddinas.");
		assertEquals(RespawnPoint.PRIFDDINAS, point());
		assertEquals(0, accounts.size());
	}

	@Test
	public void thePrifddinasToggleCarriesOverOnce()
	{
		config.put("respawnPrifddinas", "true");
		respawn.loadFromProfile();
		assertEquals(RespawnPoint.PRIFDDINAS, point());
		assertNull(config.get("respawnPrifddinas"));
		assertEquals(RespawnPoint.PRIFDDINAS, accounts.get("main"));
	}

	@Test
	public void aFalsePrifddinasToggleIsDroppedWithoutAWrite()
	{
		config.put("respawnPrifddinas", "false");
		respawn.loadFromProfile();
		assertNull(point());
		assertNull(config.get("respawnPrifddinas"));
	}
}
