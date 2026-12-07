package shortestpath.requirement;

import java.util.*;
import javax.inject.*;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.util.Text;
import shortestpath.Util;
import shortestpath.settings.*;

/**
 * Keeps the respawn point setting in step with the game, which gates every
 * respawn transport. Falador, Camelot, Edgeville, Kourend Castle and Civitas
 * illa Fortis each have a varbit that reads 1 while it is the respawn point,
 * so the setting follows those varbits every tick. Lumbridge, Prifddinas and
 * Ferox Enclave have none: their NPC's confirmation line sets them, and a
 * varbit point that is no longer set means Lumbridge.
 *
 * <p>The setting is RuneLite-profile config, which every account on the
 * profile shares, so the point is also kept per account and restored when the
 * account logs in.
 *
 * <p>Varbit and dialogue calls run on the client thread.
 */
@Singleton
public class RespawnService
{
	private static final String KEY = "respawnPoint";
	// A varbit can arrive a tick or two after a login or hop, so a varbit
	// point reads as left only once its varbit has stayed 0 this long
	private static final int SETTLE_TICKS = 3;
	private static final Map<Integer, RespawnPoint> VARBITS = new HashMap<>();
	// confirmation line -> {respawn point, the end of the line that must precede it}
	private static final Map<String, String[]> LINES = new HashMap<>();

	static
	{
		try
		{
			Util.each("/respawn-signals.tsv", (line, cols) ->
			{
				if (cols[2].contains("|"))
				{
					LINES.put(cols[2], new String[]{cols[0], cols[1]});
				}
				else
				{
					VARBITS.put(Integer.parseInt(cols[2]), RespawnPoint.valueOf(cols[0]));
				}
			});
		}
		catch (Exception e)
		{
			throw new IllegalStateException("failed to load respawn-signals.tsv", e);
		}
	}

	private final ConfigManager configManager;
	private final Settings settings;
	private int unsetTicks;
	private String lastLine = "";

	@Inject
	RespawnService(ConfigManager configManager, Settings settings)
	{
		this.configManager = configManager;
		this.settings = settings;
		// A detected or chosen point becomes the account's
		settings.listen(KEY, this::save);
	}

	/**
	 * Carries the old Prifddinas toggle over, then restores the logged-in
	 * account's point, or keeps the current one for an account seen first.
	 */
	public void loadFromProfile()
	{
		if (Boolean.parseBoolean(configManager.getConfiguration(Settings.CONFIG_GROUP, "respawnPrifddinas")))
		{
			settings.write(KEY, RespawnPoint.PRIFDDINAS);
		}
		configManager.unsetConfiguration(Settings.CONFIG_GROUP, "respawnPrifddinas");
		RespawnPoint saved = configManager.getRSProfileConfiguration(Settings.CONFIG_GROUP, KEY, RespawnPoint.class);
		if (saved == null)
		{
			save();
		}
		else
		{
			set(saved);
		}
	}

	public void onGameTick(PlayerStateSource source)
	{
		RespawnPoint live = null;
		for (int varbit : VARBITS.keySet())
		{
			if (source.varbit(varbit) == 1)
			{
				live = VARBITS.get(varbit);
			}
		}
		if (live == null && VARBITS.containsValue(current()))
		{
			live = ++unsetTicks < SETTLE_TICKS ? null : RespawnPoint.LUMBRIDGE;
		}
		else
		{
			unsetTicks = 0;
		}
		if (live != null)
		{
			set(live);
		}
	}

	/** A dialogue chat message: an NPC's respawn confirmation sets the point. */
	public void onDialogue(String message)
	{
		String line = Text.removeTags(message);
		String[] signal = LINES.get(line);
		if (signal != null && lastLine.endsWith(signal[1]))
		{
			set(RespawnPoint.valueOf(signal[0]));
		}
		lastLine = line;
	}

	private RespawnPoint current()
	{
		return settings.configured(KEY);
	}

	// Without an account profile the write would try to create one
	private void save()
	{
		if (configManager.getRSProfileKey() != null)
		{
			configManager.setRSProfileConfiguration(Settings.CONFIG_GROUP, KEY, current());
		}
	}

	private void set(RespawnPoint point)
	{
		if (point != current())
		{
			settings.write(KEY, point);
		}
	}
}
