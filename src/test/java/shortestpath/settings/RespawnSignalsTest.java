package shortestpath.settings;

import static org.junit.Assert.assertEquals;

import java.io.IOException;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.runelite.api.gameval.VarbitID;
import org.junit.Test;
import shortestpath.Util;

/**
 * respawn-signals.tsv maps each respawn varbit and each dialogue line that
 * confirms a respawn switch to its respawn point. Ferox's "Done." also ends
 * other conversations, so it only counts after the player chose Lumbridge.
 */
public class RespawnSignalsTest
{
	private static Map<String, RespawnPoint> respawnSignals() throws IOException
	{
		Map<String, RespawnPoint> respawnSignals = new HashMap<>();
		Util.each("/respawn-signals.tsv", (line, cols) ->
			assertEquals(line, null, respawnSignals.put(cols[2], RespawnPoint.valueOf(cols[0]))));
		return respawnSignals;
	}

	@Test
	public void varbitSignalsAreTheRespawnGamevals() throws IOException
	{
		Map<String, RespawnPoint> varbits = new HashMap<>();
		respawnSignals().forEach((signal, point) ->
		{
			if (signal.matches("\\d+"))
			{
				varbits.put(signal, point);
			}
		});
		assertEquals(Map.of(
			String.valueOf(VarbitID.FALADOR_SPAWN), RespawnPoint.FALADOR,
			String.valueOf(VarbitID.CAMELOT_SPAWN), RespawnPoint.CAMELOT,
			String.valueOf(VarbitID.EDGEVILLE_SPAWN), RespawnPoint.EDGEVILLE,
			String.valueOf(VarbitID.KOUREND_SPAWN), RespawnPoint.KOUREND_CASTLE,
			String.valueOf(VarbitID.CIVITAS_SPAWN), RespawnPoint.CIVITAS_ILLA_FORTIS), varbits);
	}

	@Test
	public void dialogueSignalsCoverTheRespawnsWithoutAVarbit() throws IOException
	{
		Map<String, RespawnPoint> lines = new HashMap<>();
		respawnSignals().forEach((signal, point) ->
		{
			if (!signal.matches("\\d+"))
			{
				lines.put(signal, point);
			}
		});
		assertEquals(Map.of(
			"Crefydd|Then it shall be so. From now on, you will respawn in Prifddinas.", RespawnPoint.PRIFDDINAS,
			"Ferox|Thank you, you'll respawn in the Enclave from here on out.", RespawnPoint.FEROX_ENCLAVE,
			"Ferox|Fair enough, it has been done.", RespawnPoint.FEROX_ENCLAVE,
			"Crefydd|Then it shall be so. From now on, you will respawn in Lumbridge.", RespawnPoint.LUMBRIDGE,
			"Ferox|Done.", RespawnPoint.LUMBRIDGE), lines);
	}

	@Test
	public void onlyFeroxDoneNeedsAPrecedingLine() throws IOException
	{
		Map<String, String> after = new HashMap<>();
		Util.each("/respawn-signals.tsv", (line, cols) ->
		{
			if (!cols[1].isEmpty())
			{
				after.put(cols[2], cols[1]);
			}
		});
		assertEquals(Map.of("Ferox|Done.", "|Yes, switch my respawn to Lumbridge."), after);
	}

	@Test
	public void everyRespawnPointHasASignal() throws IOException
	{
		assertEquals(EnumSet.allOf(RespawnPoint.class), EnumSet.copyOf(Set.copyOf(respawnSignals().values())));
	}
}
