package shortestpath.settings;

import lombok.RequiredArgsConstructor;

/** What a teleport item must pass to be used, within the kinds Inventory Items allows. */
@RequiredArgsConstructor
public enum TeleportItemCheck
{
	/** The player has it, and meets its requirements. */
	CARRIED("Carried"),
	/** The player meets its requirements, and need not have it. */
	UNLOCKED("Unlocked"),
	/** No item, skill, quest or game variable check, but a house teleport still lands only at the player's house. */
	EVERYTHING("Everything");

	private final String label;

	@Override
	public String toString()
	{
		return label;
	}
}
