package shortestpath.transport;

import java.util.HashSet;
import java.util.Set;
import shortestpath.requirement.model.SkillLevels;
import shortestpath.requirement.model.TransportItems;
import shortestpath.requirement.model.VarRequirement;
import shortestpath.transport.parser.ItemRequirementParser;
import shortestpath.transport.parser.SkillRequirementParser;
import shortestpath.transport.parser.VarRequirementParser;

/** Values for a {@link Transport.TransportBuilder} written as the cells of a transport TSV. */
public final class TransportCells
{
	private TransportCells()
	{
	}

	public static SkillLevels skills(String cell)
	{
		return new SkillRequirementParser().parse(cell);
	}

	public static TransportItems items(String cell)
	{
		return new ItemRequirementParser().parse(cell);
	}

	public static Set<VarRequirement> vars(String varbits, String varPlayers)
	{
		Set<VarRequirement> vars = new HashSet<>(VarRequirementParser.forVarbits().parse(varbits));
		vars.addAll(VarRequirementParser.forVarPlayers().parse(varPlayers));
		return vars;
	}
}
