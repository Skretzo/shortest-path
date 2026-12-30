package shortestpath.requirement;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Builds eligibility snapshots from plain item maps. */
public final class TransportEligibilityFixture
{
	private TransportEligibilityFixture()
	{
	}

	/**
	 * Builds a snapshot whose bank-path pool is the carried pool merged with the bank
	 * contents, with no fairy-ring staff requirement, the {@link TeleportationItemPolicy#NONE}
	 * policy, no currency threshold and no declared unlocks.
	 */
	public static TransportEligibility forPlayerAndBank(
		Map<Integer, Integer> playerItems,
		Map<Integer, Integer> bankHas,
		int bankPouchId,
		Map<Integer, Integer> bankPouchRunes)
	{
		Map<Integer, Integer> bankPathItems = new HashMap<>(playerItems);
		bankHas.forEach((itemId, quantity) -> bankPathItems.merge(itemId, quantity, Integer::sum));
		return new TransportEligibility(playerItems, bankPathItems, bankHas, bankPouchId, bankPouchRunes,
			false, TeleportationItemPolicy.NONE, Integer.MAX_VALUE, Set.of(), true, Set.of());
	}
}
