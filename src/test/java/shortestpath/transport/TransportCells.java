package shortestpath.transport;

import java.util.HashMap;
import java.util.Map;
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
		Map<String, String> row = new HashMap<>();
		row.put("Varbits", varbits);
		row.put("VarPlayers", varPlayers);
		return Tsv.vars(row);
	}
}
