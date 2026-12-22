package shortestpath.settings;

import lombok.RequiredArgsConstructor;

/** Which teleport items one source, the inventory or the bank, may supply. */
@RequiredArgsConstructor
public enum TeleportItemFilter
{
	NONE("None"),
	PERMANENT("Permanent"),
	ALL("All"),
	;

	private final String label;

	public boolean allows(boolean consumable)
	{
		return this == ALL || this == PERMANENT && !consumable;
	}

	@Override
	public String toString()
	{
		return label;
	}
}
