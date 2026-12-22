package shortestpath.settings;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import shortestpath.Util;

/**
 * The old combined teleport item setting, kept so that stored profiles and plugin
 * messages naming one of its modes still mean the same three settings.
 */
public enum TeleportationItem
{
	NONE,
	INVENTORY,
	INVENTORY_NON_CONSUMABLE,
	INVENTORY_AND_BANK,
	INVENTORY_AND_BANK_NON_CONSUMABLE,
	INVENTORY_ALL_AND_BANK_NON_CONSUMABLE,
	UNLOCKED,
	UNLOCKED_NON_CONSUMABLE,
	ALL,
	ALL_NON_CONSUMABLE;

	/** The key the old setting was stored and sent under. */
	public static final String KEY = "useTeleportationItems";

	/** Each mode's label, inventory filter, bank filter and include unowned flag, by constant name. */
	private static final Map<String, String[]> ROWS = new HashMap<>();

	static
	{
		try
		{
			Util.each("/teleport-item-modes.tsv", (line, cols) -> ROWS.put(cols[0], cols));
		}
		catch (IOException e)
		{
			throw new IllegalStateException("failed to load teleport-item-modes.tsv", e);
		}
	}

	/** The values of the settings that replaced this mode, by key name. */
	public Map<String, Object> settings()
	{
		String[] row = ROWS.get(name());
		return Map.of("inventoryTeleportItems", TeleportItemFilter.valueOf(row[2]),
			"bankTeleportItems", TeleportItemFilter.valueOf(row[3]),
			"unownedTeleportItems", Boolean.valueOf(row[4]));
	}

	/**
	 * The {@link #settings} of the mode a constant, stored enum name or display label names;
	 * empty for anything else.
	 */
	static Map<String, Object> settingsOf(Object value)
	{
		for (TeleportationItem mode : values())
		{
			if (mode == value || mode.name().equals(value) || mode.toString().equals(value))
			{
				return mode.settings();
			}
		}
		return Map.of();
	}

	@Override
	public String toString()
	{
		return ROWS.get(name())[1];
	}
}
