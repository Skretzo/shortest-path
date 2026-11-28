package shortestpath.requirement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Set;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.settings.PreferredBank;

public class PreferredBanksTest
{
	/** Each setting names a bank in bank.tsv, so a rename there can't silently drop a preference. */
	@Test
	public void everyPreferredBankNamesABank()
	{
		for (PreferredBank bank : PreferredBank.values())
		{
			if (bank != PreferredBank.NONE)
			{
				assertFalse(bank + " has no bank.tsv tiles", PreferredBanks.tiles(bank).isEmpty());
			}
		}
		assertTrue(PreferredBanks.tiles(PreferredBank.NONE).isEmpty());
	}

	@Test
	public void aBankIsEveryTileSharingItsName()
	{
		Set<Integer> seers = PreferredBanks.tiles(PreferredBank.SEERS_VILLAGE);
		assertEquals(6, seers.size());
		assertTrue(seers.contains(WorldPointUtil.packWorldPoint(2724, 3493, 0)));
	}

	@Test
	public void nearTakesTheWholeBankOnTheSameFloor()
	{
		assertEquals(PreferredBanks.tiles(PreferredBank.SEERS_VILLAGE),
			PreferredBanks.near(WorldPointUtil.packWorldPoint(2721, 3488, 0), 5));
		assertTrue(PreferredBanks.near(WorldPointUtil.packWorldPoint(2721, 3488, 1), 5).isEmpty());
	}
}
