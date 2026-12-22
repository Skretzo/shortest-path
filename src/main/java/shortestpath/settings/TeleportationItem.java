package shortestpath.settings;

import static shortestpath.settings.TeleportItemFilter.PERMANENT;

import java.util.Map;
import lombok.RequiredArgsConstructor;

/**
 * The old combined teleport item setting, kept so that stored profiles and plugin
 * messages naming one of its modes still mean the same three settings.
 */
@RequiredArgsConstructor
public enum TeleportationItem
{
	NONE("None", TeleportItemFilter.NONE, TeleportItemFilter.NONE, false),
	INVENTORY("Inventory", TeleportItemFilter.ALL, TeleportItemFilter.NONE, false),
	INVENTORY_NON_CONSUMABLE("Inventory (perm)", PERMANENT, TeleportItemFilter.NONE, false),
	INVENTORY_AND_BANK("Inventory and Bank", TeleportItemFilter.ALL, TeleportItemFilter.ALL, false),
	INVENTORY_AND_BANK_NON_CONSUMABLE("Inventory and Bank (perm)", PERMANENT, PERMANENT, false),
	INVENTORY_ALL_AND_BANK_NON_CONSUMABLE("Inventory (all) and Bank (perm)", TeleportItemFilter.ALL, PERMANENT, false),
	UNLOCKED("Unlocked", TeleportItemFilter.ALL, TeleportItemFilter.NONE, true),
	UNLOCKED_NON_CONSUMABLE("Unlocked (perm)", PERMANENT, TeleportItemFilter.NONE, true),
	ALL("All", TeleportItemFilter.ALL, TeleportItemFilter.NONE, true),
	ALL_NON_CONSUMABLE("All (perm)", PERMANENT, TeleportItemFilter.NONE, true);

	/** The key the old setting was stored and sent under. */
	public static final String KEY = "useTeleportationItems";

	private final String type;
	private final TeleportItemFilter inventory, bank;
	private final boolean unowned;

	/** The values of the settings that replaced this mode, by key name. */
	public Map<String, Object> settings()
	{
		return Map.of("inventoryTeleportItems", inventory, "bankTeleportItems", bank, "unownedTeleportItems", unowned);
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
		return type;
	}
}
