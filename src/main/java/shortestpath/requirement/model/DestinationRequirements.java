package shortestpath.requirement.model;

import java.util.Set;
import lombok.Value;
import net.runelite.api.Quest;

/**
 * Optional access requirements for a destination tile (e.g. bank booths). Empty requirements mean
 * the destination is always usable when reached.
 */
@Value
public class DestinationRequirements
{
	/** No requirements. */
	public static final DestinationRequirements EMPTY = new DestinationRequirements(SkillLevels.NONE, Set.of(), Set.of());

	SkillLevels skillLevels;
	Set<Quest> quests;
	Set<VarRequirement> varRequirements;
}
