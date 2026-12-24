package shortestpath.transport;

import java.util.HashSet;
import java.util.Set;
import shortestpath.requirement.model.SkillLevels;
import shortestpath.requirement.model.TransportItems;
import shortestpath.requirement.model.VarRequirement;
import shortestpath.transport.parser.Tsv;

/** Values for a {@link Transport.TransportBuilder} written as the cells of a transport TSV. */
public final class TransportCells
{
	private TransportCells()
	{
	}

	public static SkillLevels skills(String cell)
	{
		return Tsv.skills(cell);
	}

	public static TransportItems items(String cell)
	{
		return Tsv.items(cell);
	}

	public static Set<VarRequirement> vars(String varbits, String varPlayers)
	{
		Set<VarRequirement> vars = new HashSet<>(Tsv.vars(VarRequirement.VarType.VARBIT, varbits));
		vars.addAll(Tsv.vars(VarRequirement.VarType.VARPLAYER, varPlayers));
		return vars;
	}
}
